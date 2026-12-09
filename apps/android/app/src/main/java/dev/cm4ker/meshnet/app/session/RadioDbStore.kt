package dev.cm4ker.meshnet.app.session

import dev.cm4ker.meshnet.core.Session
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Per-radio SQLite database layout under `<filesDir>/radios/<radioKey>.db`.
 *
 * Keeps each MeshCore radio's contacts, channels, messages, unread watermarks, and
 * routing link book isolated in its own SQLite database so switching between multiple
 * radios never merges or overwrites another radio's history.
 */
object RadioDbStore {
    const val RADIOS_DIR_NAME = "radios"
    const val LEGACY_DB_NAME = "ommesh_session.db"
    const val DEFAULT_KEY = "default"
    const val DEMO_KEY = "demo"

    private const val RESP_SELF_INFO_CODE = 0x05
    private const val SELF_INFO_PUBKEY_OFFSET = 4
    private const val PUB_KEY_BYTES = 32
    private val HEX_64_REGEX = Regex("^[0-9a-f]{64}$")
    private val UNSAFE_KEY_CHARS = Regex("[^a-z0-9_-]")
    private val HEX_DIGITS = "0123456789abcdef".toCharArray()

    /**
     * Normalizes a radio identifier into a safe filename stem:
     * - 64-char hex public keys -> lowercase 64-char hex
     * - `"demo"` -> `"demo"`
     * - other non-empty identifiers -> sanitized lowercase ASCII `[a-z0-9_-]`
     * - blank/null -> `"default"`
     */
    fun normalizeRadioKey(raw: String?): String {
        val trimmed = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (trimmed.isEmpty()) return DEFAULT_KEY
        if (trimmed == DEMO_KEY) return DEMO_KEY
        if (HEX_64_REGEX.matches(trimmed)) return trimmed
        val sanitized = UNSAFE_KEY_CHARS.replace(trimmed, "_").trim('_').take(80)
        return sanitized.ifEmpty { DEFAULT_KEY }
    }

    /** Returns `true` when [raw] is a 64-char hex radio public key. */
    fun isRealRadioKey(raw: String?): Boolean {
        val trimmed = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return HEX_64_REGEX.matches(trimmed)
    }

    /** Cached self info alone cannot authorize an identity-scoped restore. */
    internal fun matchesRestoreTarget(
        expectedKey: String,
        liveKey: String?,
        sessionKey: String?,
        dbKey: String,
        demo: Boolean
    ): Boolean = isRealRadioKey(expectedKey) &&
        expectedKey.equals(liveKey, ignoreCase = true) &&
        expectedKey.equals(sessionKey, ignoreCase = true) &&
        (if (demo) dbKey == DEMO_KEY else dbKey == normalizeRadioKey(expectedKey))

    fun radiosDir(filesDir: File): File {
        return File(filesDir, RADIOS_DIR_NAME).apply { mkdirs() }
    }

    fun dbFile(filesDir: File, radioKey: String?): File {
        return File(radiosDir(filesDir), "${normalizeRadioKey(radioKey)}.db")
    }

    fun dbPath(filesDir: File, radioKey: String?): String {
        return dbFile(filesDir, radioKey).absolutePath
    }

    /**
     * Extracts the 32-byte lowercase hex public key from a raw `RESP_SELF_INFO` (`0x05`) wire frame:
     * byte 0 = 0x05, byte 1 = adv_type, byte 2 = tx_power, byte 3 = max_tx_power, bytes 4..35 = public_key.
     */
    fun extractSelfInfoPublicKeyHex(frame: ByteArray): String? {
        if (frame.size < SELF_INFO_PUBKEY_OFFSET + PUB_KEY_BYTES) return null
        if ((frame[0].toInt() and 0xFF) != RESP_SELF_INFO_CODE) return null
        val out = CharArray(PUB_KEY_BYTES * 2)
        for (i in 0 until PUB_KEY_BYTES) {
            val v = frame[SELF_INFO_PUBKEY_OFFSET + i].toInt() and 0xFF
            out[i * 2] = HEX_DIGITS[v ushr 4]
            out[i * 2 + 1] = HEX_DIGITS[v and 0x0F]
        }
        return String(out)
    }

    /**
     * Parses `publicKey` from either a `SelfInfoRecord` JSON (`{"publicKey":"..."}`) or a
     * `Session.metaSnapshotJson()` payload (`{"selfInfo":{"publicKey":"..."}}`).
     */
    fun parseSelfPublicKeyFromJson(rawJson: String?): String? {
        if (rawJson.isNullOrBlank()) return null
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val direct = obj.optString("publicKey", "").trim().lowercase(Locale.ROOT)
        if (direct.isNotEmpty()) return direct
        val nested = obj.optJSONObject("selfInfo")
            ?.optString("publicKey", "")
            ?.trim()
            ?.lowercase(Locale.ROOT)
        return nested?.takeIf { it.isNotEmpty() }
    }

    /**
     * Moves a SQLite database together with its optional `-wal` and `-shm` sidecar files.
     * Must only be called when no connection holds the source database open.
     */
    fun moveSqliteBundle(srcDb: File, dstDb: File): Boolean {
        if (!srcDb.exists()) return false
        dstDb.parentFile?.mkdirs()
        val suffixes = arrayOf("", "-wal", "-shm")
        var movedMain = false
        for (suffix in suffixes) {
            val src = File(srcDb.parentFile, srcDb.name + suffix)
            val dst = File(dstDb.parentFile, dstDb.name + suffix)
            if (!src.exists()) continue
            val ok = src.renameTo(dst) || runCatching {
                src.copyTo(dst, overwrite = true)
                src.delete()
                true
            }.getOrDefault(false)
            if (suffix.isEmpty()) movedMain = ok
        }
        return movedMain
    }

    /** Deletes a SQLite database together with its `-wal` and `-shm` sidecar files. */
    fun deleteSqliteBundle(dbFile: File) {
        val suffixes = arrayOf("", "-wal", "-shm")
        for (suffix in suffixes) {
            runCatching { File(dbFile.parentFile, dbFile.name + suffix).delete() }
        }
    }

    /**
     * One-shot backward-compatible migration of the legacy single-file `<filesDir>/ommesh_session.db`
     * into `<filesDir>/radios/<radioKey>.db`.
     *
     * Returns the normalized radio key if the legacy database was found (whether freshly moved or
     * already superseded by an existing per-radio file), or `null` if no legacy file exists.
     */
    fun migrateLegacySingleDbIfNeeded(
        filesDir: File,
        fallbackKey: String? = null,
        selfKeyProbe: (File) -> String? = ::probeSelfKeyFromDb
    ): String? {
        val legacy = File(filesDir, LEGACY_DB_NAME)
        if (!legacy.exists() || !legacy.isFile) return null

        val probed = runCatching { selfKeyProbe(legacy) }.getOrNull()?.takeIf { it.isNotBlank() }
        val ownerKey = normalizeRadioKey(probed ?: fallbackKey)
        val target = dbFile(filesDir, ownerKey)
        if (target.exists() && target.length() > 0L) {
            // Do not clobber an already-populated per-radio DB.
            return ownerKey
        }
        moveSqliteBundle(legacy, target)
        return ownerKey
    }

    private fun probeSelfKeyFromDb(dbFile: File): String? {
        return Session(dbFile.absolutePath, "Ommesh Android").use { session ->
            parseSelfPublicKeyFromJson(session.metaSnapshotJson())
        }
    }
}
