package dev.cm4ker.meshnet.app.radio

import android.os.Handler
import android.os.Looper
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.ArrayDeque

/**
 * In-process MeshCore companion simulator speaking real binary MeshCore v1.18 (protocol 14)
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

    private data class DemoNodeSpec(
        val name: String,
        val key: ByteArray,
        val type: Int,
        val flags: Int,
        val outPathLen: Int,
        val agoSec: Int,
        val latE6: Int,
        val lonE6: Int,
        val outPath: ByteArray = ByteArray(0)
    )

    private fun demoKey(seed: Int): ByteArray = ByteArray(32) { idx ->
        if (idx == 0) (0x20 + seed).toByte()
        else (((seed * 37 + idx * 17) xor (seed shl 3)) and 0xFF).toByte()
    }

    private fun hopsOf(vararg keys: ByteArray): ByteArray =
        ByteArray(keys.size) { keys[it][0] }

    private fun buildDemoRoster(): List<DemoNodeSpec> {
        val teleKey = demoKey(10)
        val arenaKey = demoKey(13)
        val neftKey = demoKey(14)
        val amurKey = demoKey(15)
        val chkalovKey = demoKey(16)
        val kirovKey = demoKey(18)
        return listOf(
        // Original 6 core nodes (keys preserved for existing demo chats)
        DemoNodeSpec("Alice", aliceKey, type = 1, flags = 1, outPathLen = 0, agoSec = 30, latE6 = 55_011_000, lonE6 = 73_382_000),
        DemoNodeSpec("Bob (bike)", bobKey, type = 1, flags = 0, outPathLen = 1, agoSec = 180, latE6 = 54_988_000, lonE6 = 73_351_000, outPath = hopsOf(teleKey)),
        DemoNodeSpec("Town Room", roomKey, type = 3, flags = 1, outPathLen = 2, agoSec = 45, latE6 = 55_024_000, lonE6 = 73_312_000, outPath = hopsOf(teleKey, arenaKey)),
        DemoNodeSpec("Marksa", marksaKey, type = 2, flags = 1, outPathLen = 0, agoSec = 60, latE6 = 54_935_000, lonE6 = 73_389_000),
        DemoNodeSpec("PMK-3", rmkKey, type = 2, flags = 0, outPathLen = 0, agoSec = 15, latE6 = 54_972_000, lonE6 = 73_415_000),
        DemoNodeSpec("Weather-1", sensorKey, type = 4, flags = 0, outPathLen = 1, agoSec = 90, latE6 = 55_045_000, lonE6 = 73_295_000, outPath = hopsOf(teleKey)),

        // Same-spot cluster on TV tower (< 15m apart -> opens "В одном месте" sheet!)
        DemoNodeSpec("Телецентр", teleKey, type = 2, flags = 1, outPathLen = 0, agoSec = 20, latE6 = 55_025_800, lonE6 = 73_338_500),
        DemoNodeSpec("Башня-Сенсор", demoKey(11), type = 4, flags = 0, outPathLen = 0, agoSec = 75, latE6 = 55_025_840, lonE6 = 73_338_560),
        DemoNodeSpec("Омск-Центр Комната", demoKey(12), type = 3, flags = 0, outPathLen = 0, agoSec = 110, latE6 = 55_025_770, lonE6 = 73_338_460),

        // Repeaters across districts & suburbs (great for clustering, zooming & LOS terrain checks)
        DemoNodeSpec("Арена-Омск", arenaKey, type = 2, flags = 0, outPathLen = 0, agoSec = 40, latE6 = 54_995_400, lonE6 = 73_299_200),
        DemoNodeSpec("Нефтяники-Вышка", neftKey, type = 2, flags = 1, outPathLen = 1, agoSec = 55, latE6 = 55_034_600, lonE6 = 73_274_800, outPath = hopsOf(teleKey)),
        DemoNodeSpec("Амур-Север", amurKey, type = 2, flags = 0, outPathLen = 1, agoSec = 130, latE6 = 55_029_100, lonE6 = 73_432_500, outPath = hopsOf(rmkKey)),
        DemoNodeSpec("Чкаловский-Ретр", chkalovKey, type = 2, flags = 0, outPathLen = 1, agoSec = 240, latE6 = 54_952_300, lonE6 = 73_448_900, outPath = hopsOf(rmkKey)),
        DemoNodeSpec("Московка-2", demoKey(17), type = 2, flags = 0, outPathLen = 2, agoSec = 310, latE6 = 54_912_400, lonE6 = 73_458_200, outPath = hopsOf(rmkKey, chkalovKey)),
        DemoNodeSpec("Старый Кировск", kirovKey, type = 2, flags = 0, outPathLen = 1, agoSec = 190, latE6 = 54_958_800, lonE6 = 73_304_600, outPath = hopsOf(arenaKey)),
        DemoNodeSpec("Порт-Артур", demoKey(19), type = 2, flags = 0, outPathLen = 2, agoSec = 420, latE6 = 54_918_700, lonE6 = 73_368_100, outPath = hopsOf(marksaKey, kirovKey)),
        DemoNodeSpec("Лузино-Мачта", demoKey(20), type = 2, flags = 0, outPathLen = 2, agoSec = 680, latE6 = 54_946_200, lonE6 = 73_038_400, outPath = hopsOf(arenaKey, kirovKey)),
        DemoNodeSpec("Пушкино-Холм", demoKey(21), type = 2, flags = 0, outPathLen = 2, agoSec = 510, latE6 = 55_142_600, lonE6 = 73_512_000, outPath = hopsOf(rmkKey, amurKey)),
        DemoNodeSpec("Ростовка", demoKey(22), type = 2, flags = 0, outPathLen = 3, agoSec = 940, latE6 = 55_014_500, lonE6 = 73_598_300, outPath = hopsOf(rmkKey, chkalovKey, amurKey)),
        DemoNodeSpec("Чернолучье-Лес", demoKey(23), type = 2, flags = 0, outPathLen = 3, agoSec = 1_800, latE6 = 55_288_400, lonE6 = 73_021_500, outPath = hopsOf(teleKey, neftKey, arenaKey)),
        DemoNodeSpec("Дружино-Запад", demoKey(24), type = 2, flags = 0, outPathLen = 2, agoSec = 1_120, latE6 = 55_048_700, lonE6 = 73_178_900, outPath = hopsOf(teleKey, neftKey)),
        DemoNodeSpec("Азово-Башня", demoKey(25), type = 2, flags = 0, outPathLen = 3, agoSec = 3_600, latE6 = 54_704_200, lonE6 = 73_028_700, outPath = hopsOf(marksaKey, kirovKey, arenaKey)),

        // People around the city (dense center + suburbs + silent + unplaced)
        DemoNodeSpec("Elena", demoKey(26), type = 1, flags = 1, outPathLen = 0, agoSec = 50, latE6 = 54_984_200, lonE6 = 73_369_400),
        DemoNodeSpec("Дмитрий (авто)", demoKey(27), type = 1, flags = 0, outPathLen = 0, agoSec = 95, latE6 = 54_992_100, lonE6 = 73_374_800),
        DemoNodeSpec("Иван 55", demoKey(28), type = 1, flags = 0, outPathLen = 1, agoSec = 210, latE6 = 55_008_400, lonE6 = 73_359_200, outPath = hopsOf(teleKey)),
        DemoNodeSpec("Ксения", demoKey(29), type = 1, flags = 0, outPathLen = 0, agoSec = 145, latE6 = 54_978_500, lonE6 = 73_386_300),
        DemoNodeSpec("Макс (Левый)", demoKey(30), type = 1, flags = 0, outPathLen = 1, agoSec = 320, latE6 = 54_991_800, lonE6 = 73_319_600, outPath = hopsOf(arenaKey)),
        DemoNodeSpec("Сергей N0DE", demoKey(31), type = 1, flags = 0, outPathLen = 1, agoSec = 480, latE6 = 55_022_700, lonE6 = 73_287_400, outPath = hopsOf(neftKey)),
        DemoNodeSpec("Олег-Радио", demoKey(32), type = 1, flags = 0, outPathLen = 2, agoSec = 610, latE6 = 54_961_200, lonE6 = 73_429_100, outPath = hopsOf(rmkKey, chkalovKey)),
        DemoNodeSpec("Настя (пешком)", demoKey(33), type = 1, flags = 0, outPathLen = 0, agoSec = 125, latE6 = 54_981_400, lonE6 = 73_372_900),
        DemoNodeSpec("Артём-Вело", demoKey(34), type = 1, flags = 0, outPathLen = 1, agoSec = 790, latE6 = 54_974_100, lonE6 = 73_348_200, outPath = hopsOf(marksaKey)),
        DemoNodeSpec("Виктор (Амур)", demoKey(35), type = 1, flags = 0, outPathLen = 2, agoSec = 1_450, latE6 = 55_019_500, lonE6 = 73_421_800, outPath = hopsOf(rmkKey, amurKey)),
        DemoNodeSpec("Павел (Дача)", demoKey(36), type = 1, flags = 0, outPathLen = 3, agoSec = 5_400, latE6 = 55_098_200, lonE6 = 73_395_100, outPath = hopsOf(teleKey, rmkKey, amurKey)),
        DemoNodeSpec("Андрей (Кр.Яр)", demoKey(37), type = 1, flags = 0, outPathLen = 0xFF, agoSec = 10 * 86_400, latE6 = 55_241_000, lonE6 = 73_112_500),
        DemoNodeSpec("Михаил (тихий)", demoKey(38), type = 1, flags = 0, outPathLen = 0xFF, agoSec = 22 * 86_400, latE6 = 54_938_000, lonE6 = 73_328_000),
        DemoNodeSpec("Скрытый-GPS", demoKey(39), type = 1, flags = 0, outPathLen = 1, agoSec = 260, latE6 = 0, lonE6 = 0, outPath = hopsOf(teleKey)),

        // Rooms
        DemoNodeSpec("Левый Берег", demoKey(40), type = 3, flags = 0, outPathLen = 1, agoSec = 390, latE6 = 54_985_500, lonE6 = 73_308_400, outPath = hopsOf(arenaKey)),
        DemoNodeSpec("Оффроуд 55", demoKey(41), type = 3, flags = 0, outPathLen = 2, agoSec = 1_250, latE6 = 55_068_200, lonE6 = 73_442_100, outPath = hopsOf(rmkKey, amurKey)),
        DemoNodeSpec("Омск-Восток", demoKey(42), type = 3, flags = 0, outPathLen = 1, agoSec = 820, latE6 = 54_968_400, lonE6 = 73_474_600, outPath = hopsOf(rmkKey)),

        // Environmental / telemetry sensors
        DemoNodeSpec("Метео-Иртыш", demoKey(43), type = 4, flags = 0, outPathLen = 0, agoSec = 160, latE6 = 54_976_300, lonE6 = 73_361_800),
        DemoNodeSpec("Птичья-Гавань", demoKey(44), type = 4, flags = 0, outPathLen = 1, agoSec = 290, latE6 = 54_968_900, lonE6 = 73_344_200, outPath = hopsOf(arenaKey)),
        DemoNodeSpec("Аэропорт-Метео", demoKey(45), type = 4, flags = 0, outPathLen = 1, agoSec = 410, latE6 = 54_966_800, lonE6 = 73_311_500, outPath = hopsOf(arenaKey)),
        DemoNodeSpec("Солнечный-Вольт", demoKey(46), type = 4, flags = 0, outPathLen = 2, agoSec = 530, latE6 = 54_998_600, lonE6 = 73_258_900, outPath = hopsOf(teleKey, arenaKey)),
        DemoNodeSpec("Датчик-БезКоорд", demoKey(47), type = 4, flags = 0, outPathLen = 0xFF, agoSec = 9 * 86_400, latE6 = 0, lonE6 = 0)
        )
    }

    override fun start(
        onConnected: () -> Unit,
        onFrame: (ByteArray) -> Unit,
        onClosed: (String?) -> Unit
    ) {
        onFrameCb = onFrame
        dev.cm4ker.meshnet.app.text.LinkPreviewStore.seedStressRichPreviews()
        val nowSec = (System.currentTimeMillis() / 1000L).toInt()
        queue.add(buildChannelMsg(0, 1, 28, nowSec - 900, "Bob (bike): Got the sensor node reporting again"))
        val antennaBody = "Raised the antenna on the mast, now it reaches town"
        val antennaTs = nowSec - 720
        queue.add(buildChannelMsg(0, 1, 24, antennaTs, "Bob (bike): $antennaBody"))
        queue.add(buildChannelReaction(0, 0, 32, antennaBody, antennaTs, "📡", "Alice", antennaTs + 25))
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
        }, 30)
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
                val roster = buildDemoRoster()
                emit(u8AndU32(0x02, roster.size)) // RESP_CONTACTS_START
                for (n in roster) {
                    emit(
                        buildContact(
                            code = 0x03,
                            name = n.name,
                            key = n.key,
                            type = n.type,
                            flags = n.flags,
                            outPathLen = n.outPathLen,
                            outPath = n.outPath,
                            lastAdvert = nowSec - n.agoSec,
                            latE6 = n.latE6,
                            lonE6 = n.lonE6
                        )
                    )
                }
                emit(u8AndU32(0x04, nowSec)) // RESP_END_OF_CONTACTS
            }
            0x14 -> emit(buildBatt(3980, 28, 512))              // CMD_GET_BATT_AND_STORAGE
            0x40 -> emit(byteArrayOf(0x1C, 0x00))               // CMD_GET_DEFAULT_FLOOD_SCOPE -> none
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
                val txtType = frame.getOrNull(1)?.toInt()?.and(0xFF) ?: 0
                val tag = ackCounter++
                emit(buildSent(flood = false, ackTag = tag, estMs = 1200))
                if (txtType == 1 && frame.size > 13) {
                    // TXT_TYPE_CLI_DATA -> direct reaction (emoji\n<8-char hash>) or remote node CLI command
                    val prefix = frame.copyOfRange(7, 13)
                    val rawCmd = String(frame, 13, frame.size - 13, Charsets.UTF_8)
                    val nl = rawCmd.indexOf('\n')
                    val looksLikeDirectReaction = nl >= 0 && rawCmd.length - nl - 1 == 8 &&
                        rawCmd.substring(nl + 1).all { it.isLetterOrDigit() }
                    if (!looksLikeDirectReaction) {
                        val reply = simulateCliReply(rawCmd, isOwnRadio = false)
                        handler.postDelayed({
                            if (closed) return@postDelayed
                            val ts = (System.currentTimeMillis() / 1000L).toInt()
                            queue.add(buildContactMsg(prefix, 0, 28, ts, reply, txtType = 1))
                            emit(byteArrayOf(0x83.toByte())) // PUSH_MSG_WAITING
                        }, 180)
                    }
                } else {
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
            }
            0x1A -> {                                           // CMD_SEND_LOGIN
                val tag = ackCounter++
                emit(buildSent(flood = false, ackTag = tag, estMs = 800))
                if (frame.size >= 33) {
                    val prefix = frame.copyOfRange(1, 7)
                    handler.postDelayed({
                        if (!closed) {
                            val out = ByteArrayOutputStream()
                            out.write(0x85) // PUSH_LOGIN_SUCCESS
                            out.write(3)    // admin
                            out.write(prefix)
                            out.write(3)    // permissions
                            emit(out.toByteArray())
                        }
                    }, 220)
                }
            }
            0x42 -> {                                           // CMD_RUN_CLI_COMMAND (v14 own radio console)
                val rawCmd = if (frame.size > 1) String(frame, 1, frame.size - 1, Charsets.UTF_8) else ""
                val reply = simulateCliReply(rawCmd, isOwnRadio = true)
                val out = ByteArrayOutputStream()
                out.write(0x1D) // RESP_CLI_REPLY
                out.write(reply.toByteArray(Charsets.UTF_8))
                emit(out.toByteArray())
            }
            0x03 -> emit(byteArrayOf(0x00))                     // CMD_SEND_CHANNEL_TXT_MSG -> RESP_OK
            0x3E -> emit(byteArrayOf(0x00))                     // CMD_SEND_CHANNEL_DATA (reaction) -> RESP_OK
            0x70 -> {                                           // CMD_MCRS
                val sub = frame.getOrNull(1)?.toInt()?.and(0xFF) ?: 0
                when (sub) {
                    0x00 -> { // MCRS_SUB_INFO
                        val ver = "1.0.0".toByteArray(Charsets.UTF_8)
                        val out = ByteArrayOutputStream()
                        out.write(0x70) // RESP_MCRS
                        out.write(0x00) // SUB_INFO
                        out.write(3)    // version
                        out.write(1)    // board = heltec-v4
                        out.write(2)    // role = companion
                        out.write(leInt(1)) // counter
                        out.write(leInt(1 shl 16)) // CAP_PEER_DATA
                        out.write(ver.size)
                        out.write(ver)
                        emit(out.toByteArray())
                    }
                    0x01 -> { // MCRS_SUB_SEND_PEER_DATA
                        val tag = ackCounter++
                        val out = ByteArrayOutputStream()
                        out.write(0x70) // RESP_MCRS
                        out.write(0x01) // SUB_SEND_PEER_DATA
                        out.write(0)    // direct (flood = 0)
                        out.write(leInt(tag.toInt()))
                        out.write(leInt(1500))
                        emit(out.toByteArray())
                        handler.postDelayed({
                            if (!closed) emit(buildSendConfirmed(tag, 260))
                        }, 300)
                    }
                    0x02 -> { // MCRS_SUB_SYNC_PEER_DATA -> empty
                        emit(byteArrayOf(0x70, 0x02))
                    }
                    else -> emit(byteArrayOf(0x01, 0x01))
                }
            }
            0x07 -> emit(byteArrayOf(0x00))                     // CMD_SEND_SELF_ADVERT -> RESP_OK
            0x38 -> {                                           // CMD_GET_STATS (56)
                val sub = frame.getOrNull(1)?.toInt()?.and(0xFF) ?: 0
                emit(buildStats(sub))
            }
            0x24 -> {                                           // CMD_SEND_TRACE_PATH (36)
                // Layout: [0x24][tag:u32][auth:u32][flags:u8][path...]
                if (frame.size >= 10) {
                    val bb = ByteBuffer.wrap(frame, 1, 9).order(ByteOrder.LITTLE_ENDIAN)
                    val tag = bb.int
                    val auth = bb.int
                    val flags = bb.get().toInt() and 0xFF
                    val hashSize = 1 shl (flags and 0x03)
                    val path = frame.copyOfRange(10, frame.size)
                    val hopCount = if (hashSize > 0) path.size / hashSize else 0
                    val estMs = 1200 + hopCount * 450
                    emit(buildSent(flood = false, ackTag = tag.toLong() and 0xFFFF_FFFFL, estMs = estMs))
                    val delayMs = (220L + hopCount * 110L).coerceAtMost(1200L)
                    handler.postDelayed({
                        if (closed) return@postDelayed
                        val out = ByteArrayOutputStream()
                        out.write(0x89) // PUSH_TRACE_DATA
                        out.write(0)    // reserved
                        out.write(path.size)
                        out.write(flags)
                        out.write(leInt(tag))
                        out.write(leInt(auth))
                        out.write(path)
                        // SNRs: one per hop + final receive SNR at our radio (quarter-dB signed bytes)
                        for (i in 0..hopCount) {
                            val seed = ((tag xor (i * 31) xor (path.getOrNull(i * hashSize)?.toInt() ?: 0)) and 0xFF)
                            val qDb = when {
                                seed % 9 == 0 -> -12 // -3.0 dB (fair)
                                seed % 13 == 0 -> -24 // -6.0 dB (weak)
                                else -> 16 + (seed % 24) // +4.0 .. +9.75 dB (good)
                            }
                            out.write(qDb.toByte().toInt())
                        }
                        emit(out.toByteArray())
                    }, delayMs)
                } else {
                    emit(byteArrayOf(0x01, 0x01))
                }
            }
            0x34 -> {                                           // CMD_SEND_PATH_DISCOVERY_REQ (52)
                // Layout: [0x34][0][pubkey:32]
                val tag = ackCounter++
                emit(buildSent(flood = true, ackTag = tag, estMs = 4200))
                if (frame.size >= 34) {
                    val pk = frame.copyOfRange(2, 34)
                    val prefix = pk.copyOf(6)
                    val teleByte = demoKey(10)[0]
                    val arenaByte = demoKey(13)[0]
                    val outPath = if (pk[0] == teleByte || pk[0] == marksaKey[0] || pk[0] == rmkKey[0]) {
                        byteArrayOf()
                    } else {
                        byteArrayOf(teleByte, arenaByte)
                    }
                    val inPath = if (outPath.isEmpty()) byteArrayOf() else byteArrayOf(teleByte)
                    handler.postDelayed({
                        if (closed) return@postDelayed
                        val out = ByteArrayOutputStream()
                        out.write(0x8D) // PUSH_PATH_DISCOVERY_RESPONSE
                        out.write(0)    // reserved
                        out.write(prefix)
                        out.write(outPath.size)
                        out.write(outPath)
                        out.write(inPath.size)
                        out.write(inPath)
                        emit(out.toByteArray())
                    }, 520)
                }
            }
            0x2A -> {                                           // CMD_GET_ADVERT_PATH (42)
                // Layout: [0x2A][0][pubkey:32] -> RESP_ADVERT_PATH (0x16)
                val teleByte = demoKey(10)[0]
                val out = ByteArrayOutputStream()
                out.write(0x16) // RESP_ADVERT_PATH
                out.write(leInt(nowSec - 45))
                out.write(1)
                out.write(teleByte.toInt())
                emit(out.toByteArray())
            }
            0x32 -> {                                           // CMD_SEND_BINARY_REQ (50)
                // Layout: [0x32][pubkey:32][req...]
                val tag = ackCounter++
                emit(buildSent(flood = false, ackTag = tag, estMs = 1600))
                if (frame.size >= 40 && (frame[33].toInt() and 0xFF) == 0x06) { // REQ_GET_NEIGHBOURS
                    val hubKey = frame.copyOfRange(1, 33)
                    val countReq = (frame[35].toInt() and 0xFF).coerceAtLeast(1)
                    val offsetReq = ByteBuffer.wrap(frame, 36, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF
                    val prefixLen = (frame[39].toInt() and 0xFF).coerceIn(1, 8)
                    val roster = buildDemoRoster().filter { it.type == 2 && !it.key.contentEquals(hubKey) }
                    val slice = roster.drop(offsetReq).take(countReq)
                    handler.postDelayed({
                        if (closed) return@postDelayed
                        val data = ByteArrayOutputStream()
                        data.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(roster.size.toShort()).array())
                        data.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(slice.size.toShort()).array())
                        slice.forEachIndexed { idx, n ->
                            data.write(n.key, 0, prefixLen)
                            val heardAgo = when {
                                idx == slice.lastIndex && slice.size > 4 -> 92_000 // stale (>24h) demo entry
                                else -> 30 + (offsetReq + idx) * 190
                            }
                            data.write(leInt(heardAgo))
                            val snrQ = (36 - (offsetReq + idx) * 7).coerceIn(-36, 44)
                            data.write(snrQ.toByte().toInt())
                        }
                        val out = ByteArrayOutputStream()
                        out.write(0x8C) // PUSH_BINARY_RESPONSE
                        out.write(0)    // reserved
                        out.write(leInt(tag.toInt()))
                        out.write(data.toByteArray())
                        emit(out.toByteArray())
                    }, 340)
                }
            }
            0x27 -> {                                           // CMD_SEND_TELEMETRY_REQ (39)
                // Self telemetry request (4 bytes) -> PUSH_TELEMETRY_RESPONSE
                val lpp = ByteArrayOutputStream().apply {
                    // ch 1: voltage 3.98 V (0x74, u16 BE = 398)
                    write(1); write(0x74); write(0x01); write(0x8E)
                    // ch 1: board temperature 31.4 C (0x67, i16 BE = 314)
                    write(1); write(0x67); write(0x01); write(0x3A)
                    // ch 2: humidity 48.5% (0x68, u8 = 97)
                    write(2); write(0x68); write(97)
                    // ch 2: barometer 1013.2 hPa (0x73, u16 BE = 10132)
                    write(2); write(0x73); write(0x27); write(0x94)
                }.toByteArray()
                val out = ByteArrayOutputStream().apply {
                    write(0x8B) // PUSH_TELEMETRY_RESPONSE
                    write(0)
                    write(selfKey, 0, 6)
                    write(lpp)
                }.toByteArray()
                handler.postDelayed({ emit(out) }, 90)
            }
            else -> emit(byteArrayOf(0x00))
        }
    }

    private fun simulateCliReply(rawCmd: String, isOwnRadio: Boolean): String {
        val tagPrefix = if (rawCmd.length >= 3 && rawCmd[2] == '|') rawCmd.substring(0, 3) else ""
        val cmd = if (tagPrefix.isNotEmpty()) rawCmd.substring(3).trim() else rawCmd.trim()
        val body = when (cmd.lowercase()) {
            "ver" -> if (isOwnRadio) "v1.18.0-rust (Build: 2026-11-27)" else "v1.18.0 (Repeater)"
            "board" -> "Heltec WiFi LoRa 32 V4 (Demo)"
            "clock" -> "15:10:00 - 29/11/2026 UTC"
            "get radio" -> "869.525,250.0,11,5"
            "get tx" -> "22"
            "get name" -> if (isOwnRadio) "Demo radio" else "Marksa"
            "get dutycycle" -> "25"
            "neighbors" -> "aa1122334455:12s:+8.5dB\nbb2233445566:45s:+5.0dB"
            "stats" -> "uptime=14d 3h, rx=4821, tx=1209, noise=-118dBm"
            "advert", "advert.zerohop" -> "OK - Advert sent"
            else -> if (cmd.startsWith("set ", ignoreCase = true)) "OK" else "Unknown command: $cmd"
        }
        return tagPrefix + body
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
        out.write(14)   // protocol v14 (enables own radio console)
        out.write(100)
        out.write(maxChannels)
        out.write(leInt(123456))
        out.write(fixedString("2026-11-27", 12))
        out.write(fixedString("Heltec V4 (Demo)", 40))
        out.write(fixedString("v1.18.0-rs", 20))
        out.write(0)    // repeat_enabled = false
        out.write(0)    // path_hash_mode = 0 (1 byte)
        return out.toByteArray()
    }

    private fun buildStats(sub: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x18) // RESP_STATS
        out.write(sub)
        when (sub) {
            0 -> { // STATS_TYPE_CORE: battery_mv(u16), uptime_secs(u32), err_flags(u16), queue_len(u8)
                out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(3980.toShort()).array())
                out.write(leInt(3 * 86_400 + 5 * 3600 + 22 * 60))
                out.write(byteArrayOf(0, 0, 0))
            }
            1 -> { // STATS_TYPE_RADIO: noise_floor(i16), last_rssi(i8), last_snr(i8), tx_air_secs(u32), rx_air_secs(u32)
                out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort((-118).toShort()).array())
                out.write((-82).toByte().toInt())
                out.write(28) // +7.0 dB
                out.write(leInt(412))
                out.write(leInt(3_840))
            }
            else -> { // STATS_TYPE_PACKETS: recv, sent, flood_tx, direct_tx, flood_rx, direct_rx, recv_errors
                out.write(leInt(4821))
                out.write(leInt(1209))
                out.write(leInt(800))
                out.write(leInt(409))
                out.write(leInt(3100))
                out.write(leInt(1721))
                out.write(leInt(14))
            }
        }
        return out.toByteArray()
    }

    private fun buildContact(
        code: Int,
        name: String,
        key: ByteArray,
        type: Int,
        flags: Int,
        outPathLen: Int,
        outPath: ByteArray = ByteArray(0),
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
        val paddedPath = ByteArray(64)
        outPath.copyInto(paddedPath, 0, 0, minOf(outPath.size, 64))
        out.write(paddedPath)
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

    private fun buildContactMsg(
        prefix: ByteArray,
        hops: Int,
        snrQuarter: Int,
        ts: Int,
        text: String,
        txtType: Int = 0
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0x10) // RESP_CONTACT_MSG_RECV_V3
        out.write(snrQuarter)
        out.write(0)
        out.write(0)
        out.write(prefix)
        out.write(hops)
        out.write(txtType)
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

    private fun buildChannelReaction(
        channelIdx: Int,
        hops: Int,
        snrQuarter: Int,
        targetText: String,
        targetTs: Int,
        emoji: String,
        by: String,
        stamp: Int
    ): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256").apply {
            update(targetText.toByteArray(Charsets.UTF_8))
            update(leInt(targetTs))
        }.digest()
        val emojiBytes = emoji.toByteArray(Charsets.UTF_8)
        val byBytes = by.toByteArray(Charsets.UTF_8)
        val payload = ByteArrayOutputStream().apply {
            write(2) // KIND_REACTION
            write(digest, 0, 5)
            write(leInt(stamp))
            write(emojiBytes.size)
            write(emojiBytes)
            write(byBytes)
        }.toByteArray()
        val out = ByteArrayOutputStream()
        out.write(0x1B) // RESP_CHANNEL_DATA_RECV
        out.write(snrQuarter)
        out.write(0)
        out.write(0)
        out.write(channelIdx)
        out.write(hops)
        out.write(0x0E) // REACTION_DATA_TYPE = 0xFF0E (LE)
        out.write(0xFF)
        out.write(payload.size)
        out.write(payload)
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
