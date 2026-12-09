package dev.cm4ker.meshnet.app.session

import dev.cm4ker.meshnet.core.Session
import dev.cm4ker.meshnet.core.SessionAction
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/** Compare the *merged* data: a pre-existing native record takes precedence over
 * a legacy record of the same identity. Ephemeral fields are not persisted. */
private fun legacyContentDigest(session: Session): ByteArray {
    val snapshot = JSONObject(session.snapshotJson())
    val digest = MessageDigest.getInstance("SHA-256")
    for (field in listOf("contacts", "channels", "messages", "logins", "channelRegions")) {
        // The same Rust serializer orders maps and sorts contacts before and after reopening.
        digest.update(snapshot.get(field).toString().toByteArray(Charsets.UTF_8))
        digest.update(0.toByte())
    }
    return digest.digest()
}

/** Called on the session worker, with the live handle already closed. Never alter the WebView databases. */
internal fun importVerifiedLegacyRadio(path: String, snapshot: String): Boolean {
    val expected = Session(path, "Ommesh Android").use { session ->
        val actions = session.restoreBackupJson(snapshot)
        if (actions.none { it is SessionAction.MessagesReloaded } || actions.any { it is SessionAction.Log } ||
            session.flushDb().any { it is SessionAction.Log }) return false
        legacyContentDigest(session)
    }
    // Session may fall back to RAM when SQLite cannot open. Refuse even a successful
    // in-memory merge unless an independent read of the target reproduces its content.
    if (!File(path).isFile) return false
    return Session(path, "Ommesh Android").use { expected.contentEquals(legacyContentDigest(it)) }
}
