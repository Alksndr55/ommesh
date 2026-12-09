package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.ui.screens.writeBackupDocument
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupDocumentWriterTest {
    @Test fun writesUtf8AndClosesBeforeReportingSuccess() {
        var closed = false
        val stream = object : ByteArrayOutputStream() {
            override fun close() { closed = true }
        }
        val payload = """{"name":"Копия"}"""
        assertTrue(writeBackupDocument(payload) { stream })
        assertTrue(closed)
        assertEquals(payload, stream.toString("UTF-8"))
    }

    @Test fun noStreamDoesNotCountAsWritten() {
        assertFalse(writeBackupDocument("{}") { null })
    }

    @Test fun errorWhileFinalizingDocumentDoesNotCountAsWritten() {
        val stream = object : ByteArrayOutputStream() {
            override fun close() { throw IOException("document could not be finalized") }
        }
        assertFalse(writeBackupDocument("{}") { stream })
    }

    @Test fun providerWriteFailureDoesNotCountAsWritten() {
        val stream = object : OutputStream() {
            override fun write(b: Int) { throw IOException("local disk full") }
        }
        assertFalse(writeBackupDocument("{}") { stream })
    }
}
