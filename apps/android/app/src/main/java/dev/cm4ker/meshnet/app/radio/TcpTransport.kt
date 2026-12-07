package dev.cm4ker.meshnet.app.radio

import android.os.Handler
import android.os.Looper
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.core.domainFrameForStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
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
    private val normalizedHost: String = normalizeHost(host)

    override val label: String = formatLabel(normalizedHost, port)

    @Volatile
    override var lastError: Throwable? = null
        private set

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
        lastError = null
        if (normalizedHost.isBlank()) {
            closed = true
            val err = TransportException(OmmeshI18n.t("connect.error.typeAddress"))
            lastError = err
            main.post { onClosed(err.message) }
            return
        }
        if (port !in 1..65535) {
            closed = true
            val err = TransportException(OmmeshI18n.t("connect.error.notAddress", "address" to "$host:$port"))
            lastError = err
            main.post { onClosed(err.message) }
            return
        }
        reader.execute {
            try {
                val sock = Socket()
                sock.tcpNoDelay = true
                sock.keepAlive = true
                sock.connect(InetSocketAddress(normalizedHost, port), CONNECT_TIMEOUT_MS)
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
                    val msg = OmmeshI18n.t("connect.error.connectionClosed")
                    lastError = TransportException(msg)
                    main.post { onClosed(msg) }
                }
            } catch (e: SocketTimeoutException) {
                if (!closed) {
                    closed = true
                    val err = TransportTimeoutException(
                        OmmeshI18n.t(
                            "connect.error.noAnswer",
                            "what" to label,
                            "seconds" to (CONNECT_TIMEOUT_MS / 1000)
                        )
                    )
                    lastError = err
                    main.post { onClosed(err.message) }
                }
            } catch (e: Exception) {
                if (!closed) {
                    closed = true
                    val msg = e.message?.takeIf { it.isNotBlank() }
                        ?: OmmeshI18n.t("connect.error.linkDropped")
                    lastError = TransportException(msg, e)
                    main.post { onClosed(msg) }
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
            main.post { onResult(false, OmmeshI18n.t("connect.error.connectionClosed")) }
            return
        }
        try {
            writer.execute {
                try {
                    val out = output ?: throw IllegalStateException(OmmeshI18n.t("common.error.notConnected"))
                    val packet = domainFrameForStream(frame)
                        ?: throw IllegalArgumentException(
                            OmmeshI18n.t("common.error.tooLong", "bytes" to frame.size, "max" to 512)
                        )
                    out.write(packet)
                    out.flush()
                    main.post { onResult(true, null) }
                } catch (e: Exception) {
                    val msg = e.message?.takeIf { it.isNotBlank() }
                        ?: OmmeshI18n.t("connect.error.linkDropped")
                    main.post { onResult(false, msg) }
                }
            }
        } catch (_: RejectedExecutionException) {
            main.post { onResult(false, OmmeshI18n.t("connect.error.connectionClosed")) }
        }
    }

    override fun close() {
        closed = true
        runCatching { socket?.close() }
        reader.shutdownNow()
        writer.shutdownNow()
    }

    companion object {
        const val DEFAULT_TCP_PORT = 5000
        const val CONNECT_TIMEOUT_MS = 10_000

        /**
         * Strips surrounding brackets from IPv6 literals like `[::1]` or `[fe80::1]`
         * so [InetSocketAddress] resolves both bracketed and bare IPv6 hosts cleanly.
         */
        fun normalizeHost(rawHost: String): String {
            val trimmed = rawHost.trim()
            return if (trimmed.length > 2 && trimmed.startsWith("[") && trimmed.endsWith("]")) {
                trimmed.substring(1, trimmed.length - 1).trim()
            } else {
                trimmed
            }
        }

        /** Formats a human-readable TCP label, bracketing IPv6 literals. */
        fun formatLabel(host: String, port: Int): String {
            val clean = normalizeHost(host)
            val shown = if (clean.contains(':')) "[$clean]" else clean
            return "TCP $shown:$port"
        }

        /**
         * Parses `host`, `host:port`, `fe80::1`, `[fe80::1]`, or `[fe80::1]:5001` into `(host, port)`,
         * matching `apps/web/src/transports/tcp.ts::parseAddress`.
         */
        fun parseAddress(text: String, defaultPort: Int = DEFAULT_TCP_PORT): Pair<String, Int>? {
            val value = text.trim()
            if (value.isEmpty()) return null
            val bracketed = Regex("""^\[([^\]]+)](?::(\d+))?$""").matchEntire(value)
            if (bracketed != null) {
                val h = bracketed.groupValues[1].trim()
                if (h.isEmpty()) return null
                val p = bracketed.groupValues[2].ifEmpty { null }?.toIntOrNull() ?: defaultPort
                return if (p in 1..65535) h to p else null
            }
            val colonCount = value.count { it == ':' }
            if (colonCount == 1) {
                val idx = value.indexOf(':')
                val h = value.substring(0, idx).trim()
                val portStr = value.substring(idx + 1).trim()
                if (h.isEmpty() || portStr.isEmpty() || !portStr.all { it.isDigit() }) return null
                val p = portStr.toIntOrNull() ?: return null
                return if (p in 1..65535) h to p else null
            }
            // No colon = bare IPv4/hostname; multiple colons = bare IPv6 without port.
            return if (defaultPort in 1..65535) value to defaultPort else null
        }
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
