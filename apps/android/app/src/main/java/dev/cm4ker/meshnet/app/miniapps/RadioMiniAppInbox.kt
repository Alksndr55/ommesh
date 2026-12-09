package dev.cm4ker.meshnet.app.miniapps

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.UUID

/** An inbox belongs to a full radio public key, not its 6-byte on-air prefix or the current UI. */
internal fun miniAppRadioKey(raw: String?): String? =
    raw?.trim()?.lowercase(Locale.ROOT)?.takeIf { k -> k.length == 64 && k.all { it in "0123456789abcdef" } }

/** Sync the replacement before renaming it over the previous, still-valid private file. */
internal fun atomicMiniAppWrite(dest: File, data: ByteArray) {
    dest.parentFile!!.mkdirs()
    val tmp = File.createTempFile("mini-", ".tmp", dest.parentFile)
    try {
        FileOutputStream(tmp).use { it.write(data); it.fd.sync() }
        if (!tmp.renameTo(dest)) {
            val isWindowsHost = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
            if (!isWindowsHost || !dest.delete() || !tmp.renameTo(dest)) {
                throw IOException("Could not save mini-app state")
            }
        }
    } finally { tmp.delete() }
}

internal class RadioMiniAppInbox(private val root: File) {
    private val replayLock = Mutex()

    private fun directory(key: String) = File(File(root, "pending"), requireNotNull(miniAppRadioKey(key)))
    private fun file(key: String, appId: Int): File {
        require(appId in 1..65535)
        return File(directory(key), "$appId.json")
    }

    @Synchronized fun list(key: String, appId: Int): List<PendingMiniAppPacket> {
        val file = file(key, appId)
        if (!file.exists()) return emptyList()
        val rows = JSONArray(file.readText())
        return (0 until rows.length()).map { i ->
            val p = rows.getJSONObject(i)
            val bytes = p.getJSONArray("payload")
            PendingMiniAppPacket(appId, p.getString("peer"), p.getString("name"),
                ByteArray(bytes.length()) { bytes.getInt(it).toByte() }, p.getLong("ts"), p.getDouble("snr"),
                if (p.isNull("hops")) null else p.getInt("hops"), p.getLong("at"), key, p.getString("id"))
        }
    }

    @Synchronized fun listAll(key: String): Map<Int, List<PendingMiniAppPacket>> {
        val dir = directory(key)
        if (!dir.exists()) return emptyMap()
        return (dir.listFiles() ?: throw IOException("Could not read mini-app inbox"))
            .filter { it.extension == "json" }.mapNotNull { it.nameWithoutExtension.toIntOrNull() }
            .associateWith { list(key, it) }.filterValues { it.isNotEmpty() }
    }

    // Write, sync, then replace in the same private directory. A failed operation leaves the
    // previous inbox authoritative. This uses only APIs available from minSdk 24.
    private fun write(key: String, appId: Int, packets: List<PendingMiniAppPacket>) {
        val dest = file(key, appId)
        if (packets.isEmpty()) {
            if (dest.exists() && !dest.delete()) throw IOException("Could not remove mini-app inbox")
            return
        }
        dest.parentFile!!.mkdirs()
        val rows = JSONArray()
        for (p in packets) {
            val bytes = JSONArray()
            p.payload.forEach { bytes.put(it.toInt() and 255) }
            rows.put(JSONObject().put("id", p.recordId).put("peer", p.peerPrefix).put("name", p.peerName)
                .put("ts", p.timestamp).put("snr", p.snr).put("at", p.receivedAt)
                .put("hops", p.hops ?: JSONObject.NULL).put("payload", bytes))
        }
        atomicMiniAppWrite(dest, rows.toString().toByteArray(Charsets.UTF_8))
    }

    /** Returns true if the existing 32-per-app retention limit displaced the oldest record. */
    @Synchronized fun enqueue(packet: PendingMiniAppPacket): Boolean {
        val old = list(packet.radioKey, packet.appId)
        val next = packet.copy(recordId = UUID.randomUUID().toString())
        write(next.radioKey, next.appId, (old + next).takeLast(MiniAppsStore.MAX_PENDING_PER_APP))
        return old.size >= MiniAppsStore.MAX_PENDING_PER_APP
    }

    @Synchronized private fun acknowledge(packet: PendingMiniAppPacket) {
        val remaining = list(packet.radioKey, packet.appId).filterNot { it.recordId == packet.recordId }
        write(packet.radioKey, packet.appId, remaining)
    }

    /** Serialize replay, not enqueue. Re-read on ACK so arrivals during the worker are preserved. */
    suspend fun replay(key: String, appId: Int, current: () -> String?,
                       apply: suspend (PendingMiniAppPacket) -> Boolean): List<PendingMiniAppPacket> =
        replayLock.withLock {
            val processed = mutableListOf<PendingMiniAppPacket>()
            for (p in list(key, appId)) {
                if (current() != key || !apply(p)) break
                acknowledge(p)
                processed += p
            }
            processed
        }
}
