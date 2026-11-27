package dev.cm4ker.meshnet.app.radio

import android.os.Handler
import android.os.Looper
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayDeque

/**
 * In-process MeshCore companion simulator speaking real binary MeshCore v1.18
 * protocol frames into the Rust [dev.cm4ker.meshnet.core.Session].
 */
class DemoTransport : RadioTransport {
    override val label: String = "MeshCore-demo"

    private val handler = Handler(Looper.getMainLooper())
    private var onFrameCb: ((ByteArray) -> Unit)? = null
    private var closed = false
    private val queue = ArrayDeque<ByteArray>()
    private var ackCounter = 0x4200_0001L

    private val selfKey = ByteArray(32) { 0x11 }
    private val aliceKey = ByteArray(32) { 0xAA.toByte() }
    private val bobKey = ByteArray(32) { 0xBB.toByte() }
    private val roomKey = ByteArray(32) { 0xCC.toByte() }
    private val marksaKey = ByteArray(32) { 0xDD.toByte() }
    private val rmkKey = ByteArray(32) { 0xEE.toByte() }
    private val sensorKey = ByteArray(32) { 0x77 }

    override fun start(
        onConnected: () -> Unit,
        onFrame: (ByteArray) -> Unit,
        onClosed: (String?) -> Unit
    ) {
        onFrameCb = onFrame
        val nowSec = (System.currentTimeMillis() / 1000L).toInt()
        queue.add(buildChannelMsg(0, 1, 28, nowSec - 900, "Bob (bike): Got the sensor node reporting again"))
        queue.add(buildChannelMsg(0, 1, 24, nowSec - 720, "Bob (bike): Raised the antenna on the mast, now it reaches town"))
        queue.add(buildChannelMsg(0, 0, 34, nowSec - 480, "Alice: Who hears the Tower today?"))
        queue.add(buildChannelMsg(0, 1, 26, nowSec - 180, "Alice: What LoRa is, for the newcomers: https://en.wikipedia.org/wiki/LoRa"))
        queue.add(buildContactMsg(aliceKey.copyOf(6), 0, 32, nowSec - 120, "Привет! Как слышно на 869.525?"))
        queue.add(buildContactMsg(bobKey.copyOf(6), 1, 22, nowSec - 60, "SNR to the tower is great from here"))
        handler.postDelayed({
            if (!closed) onConnected()
        }, 120)
    }

    override fun writeFrame(frame: ByteArray, onResult: (ok: Boolean, error: String?) -> Unit) {
        if (closed || frame.isEmpty()) {
            onResult(false, "Demo transport closed")
            return
        }
        onResult(true, null)
        val cmd = frame[0].toInt() and 0xFF
        handler.postDelayed({
            if (closed) return@postDelayed
            handleCommand(cmd, frame)
        }, 45)
    }

    override fun close() {
        closed = true
        handler.removeCallbacksAndMessages(null)
    }

    private fun emit(frame: ByteArray) {
        if (!closed) onFrameCb?.invoke(frame)
    }

    private fun handleCommand(cmd: Int, frame: ByteArray) {
        val nowSec = (System.currentTimeMillis() / 1000L).toInt()
        when (cmd) {
            0x01 -> emit(buildSelfInfo("Demo radio", selfKey)) // CMD_APP_START
            0x16 -> emit(buildDeviceInfo(maxChannels = 8))      // CMD_DEVICE_QUERY
            0x06 -> emit(byteArrayOf(0x00))                     // CMD_SET_DEVICE_TIME -> RESP_OK
            0x04 -> {                                           // CMD_GET_CONTACTS
                emit(u8AndU32(0x02, 6)) // RESP_CONTACTS_START
                emit(buildContact(0x03, "Alice", aliceKey, type = 1, flags = 1, outPathLen = 0, lastAdvert = nowSec - 30, latE6 = 55_011_000, lonE6 = 73_382_000))
                emit(buildContact(0x03, "Bob (bike)", bobKey, type = 1, flags = 0, outPathLen = 1, lastAdvert = nowSec - 180, latE6 = 54_988_000, lonE6 = 73_351_000))
                emit(buildContact(0x03, "Town Room", roomKey, type = 3, flags = 0, outPathLen = 2, lastAdvert = nowSec - 45, latE6 = 55_024_000, lonE6 = 73_312_000))
                emit(buildContact(0x03, "Marksa", marksaKey, type = 2, flags = 0, outPathLen = 0, lastAdvert = nowSec - 60, latE6 = 54_935_000, lonE6 = 73_389_000))
                emit(buildContact(0x03, "PMK-3", rmkKey, type = 2, flags = 0, outPathLen = 0, lastAdvert = nowSec - 15, latE6 = 54_972_000, lonE6 = 73_415_000))
                emit(buildContact(0x03, "Weather-1", sensorKey, type = 4, flags = 0, outPathLen = 1, lastAdvert = nowSec - 90, latE6 = 55_045_000, lonE6 = 73_295_000))
                emit(u8AndU32(0x04, nowSec)) // RESP_END_OF_CONTACTS
            }
            0x14 -> emit(buildBatt(3980, 28, 512))              // CMD_GET_BATT_AND_STORAGE
            0x1F -> {                                           // CMD_GET_CHANNEL
                val idx = frame.getOrNull(1)?.toInt()?.and(0xFF) ?: 0
                when (idx) {
                    0 -> emit(buildChannelInfo(0, "Public", ByteArray(16) { 0x8B.toByte() }))
                    1 -> emit(buildChannelInfo(1, "Friends", ByteArray(16) { 0x42 }))
                    else -> emit(buildChannelInfo(idx, "", ByteArray(16)))
                }
            }
            0x0A -> {                                           // CMD_SYNC_NEXT_MESSAGE
                val next = queue.poll()
                emit(next ?: byteArrayOf(0x0A))                 // RESP_NO_MORE_MESSAGES
            }
            0x02 -> {                                           // CMD_SEND_TXT_MSG
                val tag = ackCounter++
                emit(buildSent(flood = false, ackTag = tag, estMs = 1200))
                handler.postDelayed({
                    if (!closed) emit(buildSendConfirmed(tag, 340))
                }, 420)
                if (frame.size > 13) {
                    val prefix = frame.copyOfRange(7, 13)
                    val sentText = String(frame, 13, frame.size - 13, Charsets.UTF_8)
                    handler.postDelayed({
                        if (closed) return@postDelayed
                        val ts = (System.currentTimeMillis() / 1000L).toInt()
                        queue.add(buildContactMsg(prefix, 0, 30, ts, "Принято по LoRa: «$sentText»"))
                        emit(byteArrayOf(0x83.toByte())) // PUSH_MSG_WAITING
                    }, 1100)
                }
            }
            0x03 -> emit(byteArrayOf(0x00))                     // CMD_SEND_CHANNEL_TXT_MSG -> RESP_OK
            0x07 -> emit(byteArrayOf(0x00))                     // CMD_SEND_SELF_ADVERT -> RESP_OK
            else -> emit(byteArrayOf(0x00))
        }
    }

    private fun u8AndU32(code: Int, value: Int): ByteArray {
        val bb = ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(code.toByte()).putInt(value)
        return bb.array()
    }

    private fun buildSelfInfo(name: String, pubKey: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x05) // RESP_SELF_INFO
        out.write(1)    // ADV_TYPE_CHAT
        out.write(22)   // tx_power
        out.write(22)   // max_tx_power
        out.write(pubKey)
        out.write(leInt(55_000_000))
        out.write(leInt(73_368_000))
        out.write(0)
        out.write(0)
        out.write(0)
        out.write(0)
        out.write(leInt(869_525))
        out.write(leInt(250_000))
        out.write(11)
        out.write(5)
        out.write(name.toByteArray(Charsets.UTF_8))
        return out.toByteArray()
    }

    private fun buildDeviceInfo(maxChannels: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x0D) // RESP_DEVICE_INFO
        out.write(8)
        out.write(100)
        out.write(maxChannels)
        out.write(leInt(123456))
        out.write(fixedString("2026-11-27", 12))
        out.write(fixedString("Heltec V4 (Demo)", 40))
        out.write(fixedString("v1.18.0-rust", 20))
        return out.toByteArray()
    }

    private fun buildContact(
        code: Int,
        name: String,
        key: ByteArray,
        type: Int,
        flags: Int,
        outPathLen: Int,
        lastAdvert: Int,
        latE6: Int,
        lonE6: Int
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(code)
        out.write(key)
        out.write(type)
        out.write(flags)
        out.write(outPathLen)
        out.write(ByteArray(64))
        out.write(fixedString(name, 32))
        out.write(leInt(lastAdvert))
        out.write(leInt(latE6))
        out.write(leInt(lonE6))
        out.write(leInt(lastAdvert))
        return out.toByteArray()
    }

    private fun buildChannelInfo(index: Int, name: String, secret: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x12) // RESP_CHANNEL_INFO
        out.write(index)
        out.write(fixedString(name, 32))
        out.write(secret)
        return out.toByteArray()
    }

    private fun buildBatt(mv: Int, usedKb: Int, totalKb: Int): ByteArray {
        val bb = ByteBuffer.allocate(11).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(0x0C.toByte()).putShort(mv.toShort()).putInt(usedKb).putInt(totalKb)
        return bb.array()
    }

    private fun buildContactMsg(prefix: ByteArray, hops: Int, snrQuarter: Int, ts: Int, text: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x10) // RESP_CONTACT_MSG_RECV_V3
        out.write(snrQuarter)
        out.write(0)
        out.write(0)
        out.write(prefix)
        out.write(hops)
        out.write(0) // TXT_TYPE_PLAIN
        out.write(leInt(ts))
        out.write(text.toByteArray(Charsets.UTF_8))
        return out.toByteArray()
    }

    private fun buildChannelMsg(channelIdx: Int, hops: Int, snrQuarter: Int, ts: Int, text: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x11) // RESP_CHANNEL_MSG_RECV_V3
        out.write(snrQuarter)
        out.write(0)
        out.write(0)
        out.write(channelIdx)
        out.write(hops)
        out.write(0) // TXT_TYPE_PLAIN
        out.write(leInt(ts))
        out.write(text.toByteArray(Charsets.UTF_8))
        return out.toByteArray()
    }

    private fun buildSent(flood: Boolean, ackTag: Long, estMs: Int): ByteArray {
        val bb = ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(0x06.toByte()) // RESP_SENT
            .put(if (flood) 1 else 0)
            .putInt(ackTag.toInt())
            .putInt(estMs)
        return bb.array()
    }

    private fun buildSendConfirmed(ackTag: Long, rttMs: Int): ByteArray {
        val bb = ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(0x82.toByte()) // PUSH_SEND_CONFIRMED
            .putInt(ackTag.toInt())
            .putInt(rttMs)
        return bb.array()
    }

    private fun leInt(v: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()

    private fun fixedString(s: String, len: Int): ByteArray {
        val out = ByteArray(len)
        val raw = s.toByteArray(Charsets.UTF_8)
        raw.copyInto(out, 0, 0, minOf(raw.size, len - 1))
        return out
    }
}
