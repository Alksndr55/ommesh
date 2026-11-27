package dev.cm4ker.meshnet.app.radio

import android.os.Handler
import android.os.Looper
import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors

/**
 * MeshCore TCP companion transport (`<` + u16 LE length outbound, `>` + u16 LE length inbound).
 */
class TcpTransport(
    private val host: String,
    private val port: Int
) : RadioTransport {
    override val label: String = "TCP $host:$port"

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newFixedThreadPool(2)
    @Volatile private var socket: Socket? = null
    @Volatile private var output: OutputStream? = null
    @Volatile private var closed = false

    override fun start(
        onConnected: () -> Unit,
        onFrame: (ByteArray) -> Unit,
        onClosed: (String?) -> Unit
    ) {
        io.execute {
            try {
                val sock = Socket()
                sock.connect(InetSocketAddress(host, port), 5000)
                sock.tcpNoDelay = true
                socket = sock
                output = sock.getOutputStream()
                main.post { if (!closed) onConnected() }

                val input = BufferedInputStream(sock.getInputStream())
                while (!closed) {
                    val marker = input.read()
                    if (marker < 0) break
                    if (marker != '>'.code) continue
                    val lo = input.read()
                    val hi = input.read()
                    if (lo < 0 || hi < 0) break
                    val len = lo or (hi shl 8)
                    if (len <= 0 || len > 4096) continue
                    val buf = ByteArray(len)
                    var read = 0
                    while (read < len) {
                        val n = input.read(buf, read, len - read)
                        if (n < 0) break
                        read += n
                    }
                    if (read == len) {
                        main.post { if (!closed) onFrame(buf) }
                    }
                }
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

    override fun writeFrame(frame: ByteArray, onResult: (ok: Boolean, error: String?) -> Unit) {
        io.execute {
            try {
                val out = output ?: throw IllegalStateException("Not connected")
                val packet = ByteArray(frame.size + 3)
                packet[0] = '<'.code.toByte()
                packet[1] = (frame.size and 0xFF).toByte()
                packet[2] = ((frame.size ushr 8) and 0xFF).toByte()
                frame.copyInto(packet, 3)
                synchronized(out) {
                    out.write(packet)
                    out.flush()
                }
                main.post { onResult(true, null) }
            } catch (e: Exception) {
                main.post { onResult(false, e.message ?: "TCP write failed") }
            }
        }
    }

    override fun close() {
        closed = true
        runCatching { socket?.close() }
        io.shutdownNow()
    }
}
