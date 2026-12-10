package dev.cm4ker.meshnet.app.ui.screens

import java.io.OutputStream

/** Success means the provider accepted every byte and closed the document without error. */
internal fun writeBackupDocument(payload: String, open: () -> OutputStream?): Boolean {
    if (payload.isBlank()) return false
    return runCatching {
        val stream = open() ?: return false
        stream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
    }.isSuccess
}
