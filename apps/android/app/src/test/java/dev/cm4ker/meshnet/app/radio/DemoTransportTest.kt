package dev.cm4ker.meshnet.app.radio

import dev.cm4ker.meshnet.app.service.MeshRelayService
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.core.Client
import dev.cm4ker.meshnet.core.Effect
import dev.cm4ker.meshnet.core.Radio
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.PriorityQueue

/** Deterministic virtual-clock scheduler for testing [DemoTransport] without real sleeps. */
private class VirtualDemoScheduler : DemoScheduler {
    private data class Task(
        val runAtMs: Long,
        val seq: Long,
        val action: () -> Unit,
        var cancelled: Boolean = false
    ) : Comparable<Task> {
        override fun compareTo(other: Task): Int {
            val t = runAtMs.compareTo(other.runAtMs)
            return if (t != 0) t else seq.compareTo(other.seq)
        }
    }

    var nowMs: Long = 0L
        private set
    private var seq = 0L
    private val queue = PriorityQueue<Task>()

    override fun schedule(delayMs: Long, action: () -> Unit): () -> Unit {
        val task = Task(nowMs + delayMs.coerceAtLeast(0L), seq++, action)
        queue.add(task)
        return { task.cancelled = true }
    }

    override fun cancelAll() {
        for (t in queue) t.cancelled = true
        queue.clear()
    }

    fun advanceBy(deltaMs: Long) {
        val target = nowMs + deltaMs
        while (true) {
            val next = queue.peek() ?: break
            if (next.cancelled) {
                queue.poll()
                continue
            }
            if (next.runAtMs > target) break
            queue.poll()
            nowMs = next.runAtMs
            next.action()
        }
        nowMs = target
    }
}

class DemoTransportTest {
    private lateinit var scheduler: VirtualDemoScheduler

    @Before
    fun setUp() {
        DemoTransport.resetDemoState()
        scheduler = VirtualDemoScheduler()
    }

    @After
    fun tearDown() {
        DemoTransport.resetDemoState()
    }

    private fun startDemo(throughPhone: Boolean = false): Triple<DemoTransport, MutableList<ByteArray>, MutableList<String?>> {
        val transport = DemoTransport(throughPhone = throughPhone, scheduler = scheduler)
        val frames = mutableListOf<ByteArray>()
        val closed = mutableListOf<String?>()
        var connected = false
        transport.start(
            onConnected = { connected = true },
            onFrame = { frames.add(it) },
            onClosed = { closed.add(it) }
        )
        scheduler.advanceBy(200L)
        assertTrue("DemoTransport should connect", connected)
        return Triple(transport, frames, closed)
    }

    private fun sendAndAdvance(transport: DemoTransport, frame: ByteArray, advanceMs: Long = 100L) {
        var ok = false
        transport.writeFrame(frame) { result, _ -> ok = result }
        assertTrue("writeFrame should succeed", ok)
        scheduler.advanceBy(advanceMs)
    }

    private fun leInt(v: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()

    private fun leShort(v: Int): ByteArray =
        ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(v.toShort()).array()

    @Test
    fun exportAndImportPrivateKeyRoundTripAndValidation() {
        val (demo, frames, _) = startDemo()

        sendAndAdvance(demo, byteArrayOf(0x17)) // CMD_EXPORT_PRIVATE_KEY
        val exported = frames.last()
        assertEquals(0x0E, exported[0].toInt() and 0xFF) // RESP_PRIVATE_KEY
        assertEquals(65, exported.size)

        // Reject unclamped key
        val badKey = ByteArray(64) { 0xFF.toByte() }
        sendAndAdvance(demo, byteArrayOf(0x18) + badKey)
        assertArrayEquals(byteArrayOf(0x01, 0x06), frames.last()) // RESP_ERR, ERR_ILLEGAL_ARG

        // Accept valid clamped Ed25519 key and persist across reconnect
        val validKey = ByteArray(64) { idx -> (idx * 3 + 0x10).toByte() }
        validKey[0] = (validKey[0].toInt() and 0xF8).toByte()
        validKey[31] = ((validKey[31].toInt() and 0x3F) or 0x40).toByte()
        sendAndAdvance(demo, byteArrayOf(0x18) + validKey)
        assertArrayEquals(byteArrayOf(0x00), frames.last()) // RESP_OK
        demo.close()

        val (demo2, frames2, _) = startDemo()
        sendAndAdvance(demo2, byteArrayOf(0x17))
        val exported2 = frames2.last()
        assertEquals(0x0E, exported2[0].toInt() and 0xFF)
        assertArrayEquals(validKey, exported2.copyOfRange(1, 65))
        demo2.close()
    }

    @Test
    fun setDevicePinValidatesAndPersistsAcrossReboot() {
        val (demo, frames, closed) = startDemo()

        // Invalid PIN (5 digits)
        sendAndAdvance(demo, byteArrayOf(0x25) + leInt(12345))
        assertArrayEquals(byteArrayOf(0x01, 0x06), frames.last())

        // Valid 6-digit PIN
        sendAndAdvance(demo, byteArrayOf(0x25) + leInt(654321))
        assertArrayEquals(byteArrayOf(0x00), frames.last())

        // Reboot drops link while preserving DemoRadioMemory
        sendAndAdvance(demo, byteArrayOf(0x13) + "reboot".toByteArray(), advanceMs = 300L)
        assertEquals(1, closed.size)

        // Reconnect and verify PIN in CMD_DEVICE_QUERY
        val (demo2, frames2, _) = startDemo()
        sendAndAdvance(demo2, byteArrayOf(0x16, 3)) // CMD_DEVICE_QUERY
        val devInfo = frames2.last()
        assertEquals(0x0D, devInfo[0].toInt() and 0xFF) // RESP_DEVICE_INFO
        val pin = ByteBuffer.wrap(devInfo, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
        assertEquals(654321, pin)

        // PIN = 0 (random PIN) is also accepted
        sendAndAdvance(demo2, byteArrayOf(0x25) + leInt(0))
        assertArrayEquals(byteArrayOf(0x00), frames2.last())
        assertEquals(0, DemoTransport.DemoRadioMemory.blePin)
        demo2.close()
    }

    @Test
    fun allowedRepeatFreqAndAutoAddAndTuningAndOtherParamsAndCustomVars() {
        val (demo, frames, _) = startDemo()

        // CMD_GET_ALLOWED_REPEAT_FREQ
        sendAndAdvance(demo, byteArrayOf(0x3C))
        val arf = frames.last()
        assertEquals(0x1A, arf[0].toInt() and 0xFF) // RESP_ALLOWED_REPEAT_FREQ
        assertEquals(1 + DemoTransport.ALLOWED_REPEAT_RANGES_KHZ.size * 8, arf.size)
        val bb = ByteBuffer.wrap(arf, 1, arf.size - 1).order(ByteOrder.LITTLE_ENDIAN)
        val lo0 = bb.int
        val hi0 = bb.int
        val lo1 = bb.int
        val hi1 = bb.int
        assertEquals(433_000, lo0)
        assertEquals(434_790, hi0)
        assertEquals(868_000, lo1)
        assertEquals(869_650, hi1)

        // CMD_SET_AUTO_ADD_CONFIG & CMD_GET_AUTO_ADD_CONFIG
        sendAndAdvance(demo, byteArrayOf(0x3A, 0x07, 3))
        assertArrayEquals(byteArrayOf(0x00), frames.last())
        sendAndAdvance(demo, byteArrayOf(0x3B))
        assertArrayEquals(byteArrayOf(0x19, 0x07, 3), frames.last())

        // CMD_SET_TUNING_PARAMS & CMD_GET_TUNING_PARAMS
        sendAndAdvance(demo, byteArrayOf(0x15) + leInt(250) + leInt(1500))
        assertArrayEquals(byteArrayOf(0x00), frames.last())
        sendAndAdvance(demo, byteArrayOf(0x2B))
        val tuning = frames.last()
        assertEquals(0x17, tuning[0].toInt() and 0xFF) // RESP_TUNING_PARAMS
        assertEquals(250, ByteBuffer.wrap(tuning, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int)
        assertEquals(1500, ByteBuffer.wrap(tuning, 5, 4).order(ByteOrder.LITTLE_ENDIAN).int)

        // CMD_SET_OTHER_PARAMS reflected in CMD_APP_START
        // manualAdd=1, modes=(env=2<<4)|(loc=1<<2)|base=2 = 0x26, locPolicy=1, multiAcks=2
        sendAndAdvance(demo, byteArrayOf(0x26, 1, 0x26, 1, 2))
        assertArrayEquals(byteArrayOf(0x00), frames.last())
        sendAndAdvance(demo, byteArrayOf(0x01, 0, 0, 0, 0, 0, 0, 0))
        val selfInfo = frames.last()
        assertEquals(0x05, selfInfo[0].toInt() and 0xFF)
        assertEquals(2, selfInfo[44].toInt() and 0xFF) // multi_acks
        assertEquals(1, selfInfo[45].toInt() and 0xFF) // advert_loc_policy
        assertEquals(0x26, selfInfo[46].toInt() and 0xFF) // telemetry modes
        assertEquals(1, selfInfo[47].toInt() and 0xFF) // manual_add_contacts

        // CMD_GET_CUSTOM_VARS & CMD_SET_CUSTOM_VAR
        sendAndAdvance(demo, byteArrayOf(0x28))
        val cvInitial = String(frames.last(), 1, frames.last().size - 1, Charsets.UTF_8)
        assertTrue(cvInitial.contains("gps:0"))
        assertTrue(cvInitial.contains("smartui_cli:1"))

        sendAndAdvance(demo, byteArrayOf(0x29) + "gps:1".toByteArray(Charsets.UTF_8))
        assertArrayEquals(byteArrayOf(0x00), frames.last())
        sendAndAdvance(demo, byteArrayOf(0x28))
        val cvUpdated = String(frames.last(), 1, frames.last().size - 1, Charsets.UTF_8)
        assertTrue(cvUpdated.contains("gps:1"))
        demo.close()
    }

    @Test
    fun throughPhoneEmitsPeerHelloAndUsesOmmeshDemoLabel() {
        val (demo, frames, _) = startDemo(throughPhone = true)
        assertEquals("Ommesh demo", demo.label)

        sendAndAdvance(demo, byteArrayOf(0x01, 0, 0, 0, 0, 0, 0, 0))
        assertTrue("Should emit SelfInfo + PEER_HELLO", frames.size >= 2)
        assertEquals(0x05, frames[0][0].toInt() and 0xFF)
        assertArrayEquals(byteArrayOf(0xF1.toByte(), 0x00, 0x02, 0x01), frames[1])

        // PEER frame sent to DemoTransport is absorbed silently (no RESP_OK)
        val countBefore = frames.size
        sendAndAdvance(demo, byteArrayOf(0xF1.toByte(), 0x01, 6) + "r:ch:0".toByteArray() + ByteArray(8))
        assertEquals(countBefore, frames.size)
        demo.close()
    }

    @Test
    fun factoryResetWipesContactsAndChannels() {
        val (demo, frames, closed) = startDemo()
        sendAndAdvance(demo, byteArrayOf(0x33) + "reset".toByteArray(), advanceMs = 300L)
        assertEquals(0x00, frames.last()[0].toInt() and 0xFF)
        assertEquals(1, closed.size)
        assertTrue(DemoTransport.DemoRadioMemory.wiped)

        val (demo2, frames2, _) = startDemo()
        // Contacts should be empty after factory reset
        sendAndAdvance(demo2, byteArrayOf(0x04)) // CMD_GET_CONTACTS
        assertEquals(0x02, frames2[0][0].toInt() and 0xFF) // RESP_CONTACTS_START
        assertEquals(0, ByteBuffer.wrap(frames2[0], 1, 4).order(ByteOrder.LITTLE_ENDIAN).int)
        assertEquals(0x04, frames2[1][0].toInt() and 0xFF) // RESP_END_OF_CONTACTS

        // Channel 0 (Public) stays, Channel 1 (Friends) is wiped
        frames2.clear()
        sendAndAdvance(demo2, byteArrayOf(0x1F, 0))
        assertEquals("Public", String(frames2.last(), 2, 32, Charsets.UTF_8).trimEnd('\u0000'))
        sendAndAdvance(demo2, byteArrayOf(0x1F, 1))
        assertEquals("", String(frames2.last(), 2, 32, Charsets.UTF_8).trimEnd('\u0000'))
        demo2.close()
    }

    @Test
    fun ownCliHandlesWifiTzAndPoweroff() {
        val (demo, frames, closed) = startDemo()

        fun cli(cmd: String): String {
            frames.clear()
            sendAndAdvance(demo, byteArrayOf(0x42) + cmd.toByteArray(Charsets.UTF_8))
            assertTrue("Expected CLI reply for $cmd", frames.isNotEmpty())
            assertEquals(0x1D, frames.last()[0].toInt() and 0xFF) // RESP_CLI_REPLY
            return String(frames.last(), 1, frames.last().size - 1, Charsets.UTF_8)
        }

        assertEquals("> on", cli("get wifi"))
        assertEquals("> 1", cli("get wifi.enabled"))
        assertEquals("> HomeNet", cli("get wifi.ssid"))
        assertEquals("> radio-pass-2026", cli("get wifi.pwd"))
        assertEquals("> 192.168.1.42", cli("get wifi.ip"))
        assertEquals("a1|> HomeNet", cli("a1|get wifi.ssid"))

        assertTrue(cli("set wifi.ssid MeshLab").contains("MeshLab"))
        assertTrue(cli("set wifi.pwd secret99").contains("updated"))
        assertTrue(cli("set wifi off").contains("off"))
        assertEquals("> off", cli("get wifi"))
        assertEquals("> MeshLab", cli("get wifi.ssid"))
        assertEquals("> secret99", cli("get wifi.pwd"))

        assertEquals("OK", cli("tz 6"))
        assertEquals("> 6", cli("get tz.offset"))
        assertEquals("OK", cli("set tz.offset -5"))
        assertEquals("> -5", cli("tz"))

        // poweroff closes transport with no CLI reply
        frames.clear()
        sendAndAdvance(demo, byteArrayOf(0x42) + "poweroff".toByteArray(Charsets.UTF_8), advanceMs = 300L)
        assertTrue(frames.isEmpty())
        assertEquals(1, closed.size)
    }

    @Test
    fun sensorHistorySeriesAndPushSubscribeUnsubscribe() {
        val (demo, frames, _) = startDemo()
        val sensorKey = ByteArray(32) { 0x77 }

        // 1. REQ_GET_AVG_MIN_MAX (0x04)
        val seriesReq = ByteArrayOutputStream().apply {
            write(0x32) // CMD_SEND_BINARY_REQ
            write(sensorKey)
            write(0x04) // REQ_GET_AVG_MIN_MAX
            write(leInt(3600))
            write(leInt(0))
            write(0)
            write(0)
        }.toByteArray()
        sendAndAdvance(demo, seriesReq, advanceMs = 400L)
        val sentFrame = frames.first { (it[0].toInt() and 0xFF) == 0x06 }
        val sentTag = ByteBuffer.wrap(sentFrame, 2, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val binResp = frames.first { (it[0].toInt() and 0xFF) == 0x8C }
        val respTag = ByteBuffer.wrap(binResp, 2, 4).order(ByteOrder.LITTLE_ENDIAN).int
        assertEquals(sentTag, respTag)
        // [0x8C][0][tag:4][time:4] + 4 series * 8 bytes = 10 + 32 = 42 bytes
        assertEquals(42, binResp.size)
        assertEquals(1, binResp[10].toInt() and 0xFF)
        assertEquals(0x67, binResp[11].toInt() and 0xFF) // temperature

        // 2. REQ_SUBSCRIBE (0x08) -> subscribe reply + unsolicited push telemetry
        frames.clear()
        val pushTag = 0x1234_5678
        val subReq = ByteArrayOutputStream().apply {
            write(0x32)
            write(sensorKey)
            write(0x08) // REQ_SUBSCRIBE
            write(leInt(pushTag))
            write(leShort(3600))
            write(0)
            write(4)
            write(byteArrayOf(1, 0x67, 0x00, 0x05))
        }.toByteArray()
        sendAndAdvance(demo, subReq, advanceMs = 2_000L)
        val subSent = frames.first { (it[0].toInt() and 0xFF) == 0x06 }
        val subSentTag = ByteBuffer.wrap(subSent, 2, 4).order(ByteOrder.LITTLE_ENDIAN).int
        val subAnswer = frames.first {
            (it[0].toInt() and 0xFF) == 0x8C &&
                ByteBuffer.wrap(it, 2, 4).order(ByteOrder.LITTLE_ENDIAN).int == subSentTag
        }
        assertEquals(3600, ByteBuffer.wrap(subAnswer, 6, 2).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 0xFFFF)
        assertEquals("omsk", String(subAnswer, 10, subAnswer.size - 10, Charsets.UTF_8))

        val pushed = frames.firstOrNull {
            (it[0].toInt() and 0xFF) == 0x8C &&
                ByteBuffer.wrap(it, 2, 4).order(ByteOrder.LITTLE_ENDIAN).int == pushTag
        }
        assertNotNull("Expected unsolicited sensor push frame under pushTag", pushed)
        assertTrue("Pushed LPP payload should follow 4-byte timestamp", pushed!!.size > 14)

        // 3. REQ_UNSUBSCRIBE (0x09) cancels further pushes
        frames.clear()
        val unsubReq = ByteArrayOutputStream().apply {
            write(0x32)
            write(sensorKey)
            write(0x09) // REQ_UNSUBSCRIBE
        }.toByteArray()
        sendAndAdvance(demo, unsubReq, advanceMs = 300L)
        frames.clear()
        scheduler.advanceBy(45_000L)
        assertTrue("No further sensor pushes after unsubscribe", frames.none { (it[0].toInt() and 0xFF) == 0x8C })
        demo.close()
    }

    @Test
    fun builtInMiniAppGameBotsRespondToChessCheckersAndBattleship() {
        val (demo, frames, _) = startDemo()
        val alicePrefix = ByteArray(6) { 0xAA.toByte() }

        fun sendPeerData(appId: Int, payload: ByteArray, advanceMs: Long = 1_500L): List<ByteArray> {
            frames.clear()
            val req = ByteArrayOutputStream().apply {
                write(0x70) // CMD_MCRS
                write(0x01) // MCRS_SUB_SEND_PEER_DATA
                write(0)    // attempt
                write(leInt(1_700_000_000))
                write(alicePrefix)
                write(leShort(appId))
                write(payload)
            }.toByteArray()
            sendAndAdvance(demo, req, advanceMs = advanceMs)
            // Drain peerDataQueue via MCRS_SUB_SYNC_PEER_DATA
            val receivedPayloads = mutableListOf<ByteArray>()
            while (true) {
                val before = frames.size
                sendAndAdvance(demo, byteArrayOf(0x70, 0x02), advanceMs = 50L)
                val reply = frames.last()
                if (frames.size == before || reply.size <= 2) break
                assertEquals(0x70, reply[0].toInt() and 0xFF)
                assertEquals(0x02, reply[1].toInt() and 0xFF)
                val len = reply[16].toInt() and 0xFF
                receivedPayloads.add(reply.copyOfRange(17, 17 + len))
            }
            return receivedPayloads
        }

        // Chess (appId 256): invite -> OP_ACCEPT (2), then white e2->e4 -> bot OP_MOVE (4)
        val chessInviteReplies = sendPeerData(DemoTransport.DEMO_CHESS_APP_ID, byteArrayOf(1, 0x01, 0x00, 0))
        assertEquals(1, chessInviteReplies.size)
        assertEquals(2, chessInviteReplies[0][0].toInt() and 0xFF) // OP_ACCEPT

        val e2e4Bits = 12 or (28 shl 6) // e2=12, e4=28
        val chessMoveReplies = sendPeerData(
            DemoTransport.DEMO_CHESS_APP_ID,
            byteArrayOf(4, 0x01, 0x00, 1, 0, (e2e4Bits and 0xFF).toByte(), ((e2e4Bits shr 8) and 0xFF).toByte(), 0)
        )
        assertEquals(1, chessMoveReplies.size)
        assertEquals(4, chessMoveReplies[0][0].toInt() and 0xFF) // OP_MOVE
        assertEquals(2, chessMoveReplies[0][3].toInt() and 0xFF) // ply 2

        // Checkers (appId 257): invite -> OP_ACCEPT
        val checkersReplies = sendPeerData(DemoTransport.DEMO_CHECKERS_APP_ID, byteArrayOf(1, 0x02, 0x00, 0))
        assertEquals(1, checkersReplies.size)
        assertEquals(2, checkersReplies[0][0].toInt() and 0xFF)

        // Battleship (appId 258): invite -> OP_ACCEPT + OP_READY (11 bytes), shot -> OP_RESULT
        val bsInviteReplies = sendPeerData(DemoTransport.DEMO_BATTLESHIP_APP_ID, byteArrayOf(1, 0x03, 0x00, 0))
        assertEquals(2, bsInviteReplies.size)
        assertEquals(2, bsInviteReplies[0][0].toInt() and 0xFF) // OP_ACCEPT
        assertEquals(4, bsInviteReplies[1][0].toInt() and 0xFF) // OP_READY
        assertEquals(11, bsInviteReplies[1].size)

        val bsShotReplies = sendPeerData(DemoTransport.DEMO_BATTLESHIP_APP_ID, byteArrayOf(5, 0x03, 0x00, 1, 0, 0))
        assertTrue(bsShotReplies.isNotEmpty())
        assertEquals(6, bsShotReplies[0][0].toInt() and 0xFF) // OP_RESULT
        demo.close()
    }

    @Test
    fun transportHelpersRoleIpv6PeerEntryAndLocalizedRelayNotification() {
        // BleScanner role detection & raw advert parsing
        assertEquals(BleDeviceRole.RADIO, BleScanner.detectDeviceRole("MeshCore-PKIO"))
        assertEquals(BleDeviceRole.RADIO, BleScanner.detectDeviceRole("Whisper-1"))
        assertEquals(BleDeviceRole.RADIO, BleScanner.detectDeviceRole(null))
        assertEquals(BleDeviceRole.PHONE, BleScanner.detectDeviceRole("Ommesh PKIO"))
        assertEquals(BleDeviceRole.PHONE, BleScanner.detectDeviceRole("My Relay"))
        assertEquals(BleDeviceRole.PHONE, BleScanner.detectDeviceRole("Pixel 8"))

        val rawAdv = byteArrayOf(
            2, 0x01, 0x06,
            12, 0x09, 'M'.code.toByte(), 'e'.code.toByte(), 's'.code.toByte(), 'h'.code.toByte(),
            'C'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(), 'e'.code.toByte(),
            '-'.code.toByte(), 'V'.code.toByte(), '4'.code.toByte()
        )
        assertEquals("MeshCore-V4", BleScanner.advertisedName(rawAdv))

        // TcpTransport IPv6 normalization & parsing
        assertEquals("::1", TcpTransport.normalizeHost("[::1]"))
        assertEquals("fe80::1", TcpTransport.normalizeHost("fe80::1"))
        assertEquals("TCP [::1]:5000", TcpTransport.formatLabel("[::1]", 5000))
        assertEquals("::1" to 5001, TcpTransport.parseAddress("[::1]:5001"))
        assertEquals("fe80::1" to 5000, TcpTransport.parseAddress("fe80::1"))
        assertEquals("192.168.1.50" to 5000, TcpTransport.parseAddress("192.168.1.50"))
        assertNull(TcpTransport.parseAddress("radio:abc"))

        // BleRelayServer PEER_ENTRY framing
        val peerFrame = BleRelayServer.buildPeerEntryFrame("s:theme", "onyx".toByteArray())
        assertNotNull(peerFrame)
        assertEquals(0xF1, peerFrame!![0].toInt() and 0xFF)
        assertEquals(0x01, peerFrame[1].toInt() and 0xFF)
        assertEquals(7, peerFrame[2].toInt() and 0xFF)

        // MeshRelayService localized notification strings (EN and RU)
        val prevLang = OmmeshI18n.currentLang
        try {
            OmmeshI18n.setLanguageOverride("en")
            val (enTitle, enBody) = MeshRelayService.formatRadioNotificationText("Heltec", reconnecting = true, sharingState = null)
            assertEquals("Reconnecting to Heltec", enTitle)
            assertEquals("Waiting for the radio", enBody)
            val (enShareTitle, enShareBody) = MeshRelayService.formatRadioNotificationText("Heltec", reconnecting = false, sharingState = MeshRelayService.SHARING_CONNECTED)
            assertEquals("Sharing Heltec", enShareTitle)
            assertEquals("A computer is connected", enShareBody)

            OmmeshI18n.setLanguageOverride("ru")
            val (ruTitle, ruBody) = MeshRelayService.formatRadioNotificationText("Heltec", reconnecting = false, sharingState = MeshRelayService.SHARING_WAITING)
            assertEquals("Общий доступ к Heltec", ruTitle)
            assertEquals("Ждём компьютер", ruBody)

            // Typed exceptions exist and carry localized messages
            OmmeshI18n.setLanguageOverride("en")
            assertEquals("Bluetooth is off", BluetoothOffException().message)
            val pairEx = NeedsPairingException("pin needed", "MeshCore-V4")
            assertEquals("MeshCore-V4", pairEx.deviceName)
            assertFalse(TransportTimeoutException("timeout").message.isNullOrBlank())
        } finally {
            OmmeshI18n.setLanguageOverride(prevLang)
        }
    }

    @Test
    fun rustRadioCoreMultiplexesPeerEntriesAndDemoFramesForRelayServer() {
        val radio = Radio(":memory:", ByteArray(0), ByteArray(0), emptyList())
        try {
            radio.attach(Client.PAGE)
            radio.attach(Client.COMPUTER)
            // radioUp queues initial CMD_SYNC_NEXT_MESSAGE drain; answer NO_MORE_MESSAGES
            val upEffects = radio.radioUp()
            assertTrue(upEffects.any { it is Effect.ToRadio && (it.frame[0].toInt() and 0xFF) == 0x0A })
            radio.fromRadio(byteArrayOf(0x0A)) // RESP_NO_MORE_MESSAGES

            // PAGE -> COMPUTER peer entry sync
            val peerFrame = BleRelayServer.buildPeerEntryFrame("s:theme", "onyx".toByteArray())!!
            val toComp = radio.fromClient(Client.PAGE, peerFrame, null)
                .filterIsInstance<Effect.ToClient>()
                .filter { it.client == Client.COMPUTER }
            assertEquals(1, toComp.size)
            assertArrayEquals(peerFrame, toComp[0].frame)

            // COMPUTER -> PAGE read-mark peer entry sync
            val readMark = BleRelayServer.buildPeerEntryFrame("r:ch:0", ByteArray(8))!!
            val toPage = radio.fromClient(Client.COMPUTER, readMark, null)
                .filterIsInstance<Effect.ToClient>()
                .filter { it.client == Client.PAGE }
            assertEquals(1, toPage.size)
            assertArrayEquals(readMark, toPage[0].frame)

            // COMPUTER sends CMD_APP_START -> relayed to radio -> DemoTransport answers RESP_SELF_INFO -> COMPUTER gets RESP_SELF_INFO + PEER_HELLO
            val (demo, frames, _) = startDemo()
            val appStart = byteArrayOf(0x01, 0, 0, 0, 0, 0, 0, 0)
            val radioCmds = radio.fromClient(Client.COMPUTER, appStart, null)
                .filterIsInstance<Effect.ToRadio>()
            assertEquals(1, radioCmds.size)
            sendAndAdvance(demo, radioCmds[0].frame)
            val selfInfo = frames.last()
            val compFrames = radio.fromRadio(selfInfo)
                .filterIsInstance<Effect.ToClient>()
                .filter { it.client == Client.COMPUTER }
            assertTrue("Computer should receive RESP_SELF_INFO", compFrames.any { (it.frame[0].toInt() and 0xFF) == 0x05 })
            assertTrue(
                "Computer should receive PEER_HELLO (0xF1, 0x00, v2, Computer=1)",
                compFrames.any { it.frame.contentEquals(byteArrayOf(0xF1.toByte(), 0x00, 0x02, 0x01)) }
            )
            demo.close()
        } finally {
            radio.close()
        }
    }
}
