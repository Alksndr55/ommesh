package dev.cm4ker.meshnet.app.radio

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TcpEofOrderTest {
    private fun afterPeerEof(cancel: Boolean): List<String> {
        val events = mutableListOf<String>()
        val main = ConcurrentLinkedQueue<() -> Unit>()
        val input = byteArrayOf(0x3e, 1, 0, 7, 0x3e, 1, 0, 42)
        val socket = object : Socket() {
            override fun setTcpNoDelay(on: Boolean) {}
            override fun setKeepAlive(on: Boolean) {}
            override fun connect(endpoint: SocketAddress?, timeout: Int) {}
            override fun getOutputStream() = ByteArrayOutputStream()
            override fun getInputStream() = ByteArrayInputStream(input)
            override fun close() {}
        }
        val link = TcpTransport("127.0.0.1", 5000, 100, { socket }, { main.add(it) })
        link.start({ events.add("connected") }, { events.add("frame ${it.single()}") }, { events.add("closed") })
        assertTrue(link.awaitExecutorsTerminated(3000))
        if (cancel) link.close()
        while (true) (main.poll() ?: break)()
        return events
    }

    @Test fun drainFramesBeforeRemoteEof() {
        assertEquals(listOf("connected", "frame 7", "frame 42", "closed"), afterPeerEof(false))
    }

    @Test fun explicitTeardownDiscardsQueuedCallbacks() {
        assertEquals(emptyList<String>(), afterPeerEof(true))
    }
}
