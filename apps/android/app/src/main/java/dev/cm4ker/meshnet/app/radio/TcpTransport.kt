package dev.cm4ker.meshnet.app.radio

import android.os.Handler
import android.os.Looper
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * MeshCore TCP companion transport (`<` + u16 LE length outbound, `>` + u16 LE length inbound).
 * Uses the same resynchronizing byte-stream decoder as `crates/meshcore-protocol/src/framing.rs`.
 */
class TcpTransport(
    private val host: String,
    private val port: Int
) : RadioTransport {
    override val label: String = "TCP $host:$port"

    private val main = Handler(Looper.getMainLooper())
    private val reader = Executors.newSingleThreadExecutor()
    private val writer = Executors.newSingleThreadExecutor()
    @Volatile private var socket: Socket? = null
    @Volatile private var output: OutputStream? = null
    @Volatile private var closed = false

    override fun start(
        onConnected: () -> Unit,
        onFrame: (ByteArray) -> Unit,
        onClosed: (String?) -> Unit
    ) {
        if (host.isBlank()) {
            closed = true
            main.post { onClosed("TCP host is empty") }
            return
        }
        if (port !in 1..65535) {
            closed = true
            main.post { onClosed("Invalid TCP port: $port") }
            return
        }
        reader.execute {
            try {
                val sock = Socket()
                sock.tcpNoDelay = true
                sock.keepAlive = true
                sock.connect(InetSocketAddress(host, port), 5000)
                if (closed) {
                    runCatching { sock.close() }
                    return@execute
                }
                socket = sock
                output = sock.getOutputStream()
                main.post { if (!closed) onConnected() }

                readLoop(sock.getInputStream(), onFrame)
                if (!closed) {
                    closed = true
                    main.post { onClosed("TCP connection closed") }
                }
            } catch (e: Exception) {
                if (!closed) {
                    closed = true
                    main.post { onClosed(e.message ?: "TCP error") }
                }
            }
        }
    }

    private fun readLoop(input: InputStream, onFrame: (ByteArray) -> Unit) {
        val buf = ByteArray(4096)
        val decoder = StreamFrameDecoder()
        while (!closed) {
            val n = input.read(buf)
            if (n < 0) break
            if (n == 0) continue
            val frames = decoder.push(buf, n)
            for (frame in frames) {
                main.post { if (!closed) onFrame(frame) }
            }
        }
    }

    override fun writeFrame(frame: ByteArray, onResult: (ok: Boolean, error: String?) -> Unit) {
        if (closed || writer.isShutdown) {
            main.post { onResult(false, "TCP transport closed") }
            return
        }
        try {
            writer.execute {
                try {
                    val out = output ?: throw IllegalStateException("Not connected")
                    val packet = ByteArray(frame.size + 3)
                    packet[0] = '<'.code.toByte()
                    packet[1] = (frame.size and 0xFF).toByte()
                    packet[2] = ((frame.size ushr 8) and 0xFF).toByte()
                    frame.copyInto(packet, 3)
                    out.write(packet)
                    out.flush()
                    main.post { onResult(true, null) }
                } catch (e: Exception) {
                    main.post { onResult(false, e.message ?: "TCP write failed") }
                }
            }
        } catch (_: RejectedExecutionException) {
            main.post { onResult(false, "TCP transport closed") }
        }
    }

    override fun close() {
        closed = true
        runCatching { socket?.close() }
        reader.shutdownNow()
        writer.shutdownNow()
    }
}

/**
 * Pure Kotlin mirror of `crates/meshcore-protocol/src/framing.rs::StreamFrameDecoder`
 * so stray `>` bytes before or inside invalid lengths resynchronize cleanly.
 */
internal class StreamFrameDecoder(private val maxFrameSize: Int = 512) {
    private enum class State { IDLE, LEN1, LEN2, BODY }

    private var state = State.IDLE
    private var length = 0
    private var body = ByteArray(0)
    private var pos = 0

    fun push(chunk: ByteArray, count: Int = chunk.size): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        for (i in 0 until count) {
            val b = chunk[i].toInt() and 0xFF
            when (state) {
                State.IDLE -> {
                    if (b == RADIO_TO_APP) state = State.LEN1
                }
                State.LEN1 -> {
                    length = b
                    state = State.LEN2
                }
                State.LEN2 -> {
                    val lo = length
                    length = lo or (b shl 8)
                    if (length == 0 || length > maxFrameSize) {
                        if (lo == RADIO_TO_APP) {
                            length = b
                            state = State.LEN2
                        } else {
                            state = if (b == RADIO_TO_APP) State.LEN1 else State.IDLE
                        }
                    } else {
                        body = ByteArray(length)
                        pos = 0
                        state = State.BODY
                    }
                }
                State.BODY -> {
                    body[pos++] = b.toByte()
                    if (pos >= length) {
                        out.add(body)
                        body = ByteArray(0)
                        pos = 0
                        state = State.IDLE
                    }
                }
            }
        }
        return out
    }

    companion object {
        private const val RADIO_TO_APP = 0x3E // '>'
    }
}
