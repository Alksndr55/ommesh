package dev.cm4ker.meshnet.app

import android.view.KeyCharacterMap
import android.view.KeyEvent
import dev.cm4ker.meshnet.app.location.FollowPhoneManager
import dev.cm4ker.meshnet.app.model.ConsoleEntryRecord
import dev.cm4ker.meshnet.app.model.McepFeature
import dev.cm4ker.meshnet.app.model.McepFeatures
import dev.cm4ker.meshnet.app.model.McrsInfo
import dev.cm4ker.meshnet.app.service.MessageNotifier
import dev.cm4ker.meshnet.app.service.NoticeDelivery
import dev.cm4ker.meshnet.app.session.OmmeshAppPrefs
import dev.cm4ker.meshnet.app.ui.components.NodeReadingsMath
import dev.cm4ker.meshnet.app.ui.components.normalizeBatteryType
import dev.cm4ker.meshnet.app.ui.screens.HardwareEnterAction
import dev.cm4ker.meshnet.app.ui.screens.classifyHardwareEnter
import dev.cm4ker.meshnet.app.ui.screens.inferRemoteIsRs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class IssuesRegressionTest {

    @Test
    fun batchMentionIsNotSuppressedByTrailingOrdinaryMessage() {
        // #159: In a mentions-only channel, [mention, ordinary] in one batch must still notify on mention.
        val prefs = OmmeshAppPrefs(
            notificationsEnabled = true,
            channelsLevel = OmmeshAppPrefs.LEVEL_MENTIONS
        )
        val batch = listOf(
            "Alice: hi @[Alex] check this",
            "Bob: just a regular message"
        )
        val selected = MessageNotifier.selectBatchCandidate(
            items = batch,
            prefs = prefs,
            conversationId = "ch:0",
            selfName = "Alex",
            decodeLookalikes = { it }
        ) { body ->
            MessageNotifier.BatchNoticeCandidate(
                body = body,
                isDirect = false
            )
        }
        assertNotNull("mention must not be suppressed by trailing ordinary message", selected)
        assertEquals(batch[0], selected!!.item)
        assertEquals(NoticeDelivery.LOUD, selected.delivery)
    }

    @Test
    fun batchMentionStaysLoudOverTrailingQuietDndMessage() {
        // #159: During quiet hours with ring-through mentions, [mention, ordinary] keeps the LOUD mention.
        val prefs = OmmeshAppPrefs(
            notificationsEnabled = true,
            channelsLevel = OmmeshAppPrefs.LEVEL_ALL,
            quietManualUntil = OmmeshAppPrefs.QUIET_MANUAL_FOREVER,
            quietAllowMentions = true
        )
        val batch = listOf(
            "Alice: ping @[Alex]",
            "Bob: normal chatter"
        )
        val selected = MessageNotifier.selectBatchCandidate(
            items = batch,
            prefs = prefs,
            conversationId = "ch:0",
            selfName = "Alex",
            nowMs = 12L * 3600_000L,
            timeZone = TimeZone.getTimeZone("UTC"),
            decodeLookalikes = { it }
        ) { body ->
            MessageNotifier.BatchNoticeCandidate(body = body, isDirect = false)
        }
        assertNotNull(selected)
        assertEquals(batch[0], selected!!.item)
        assertEquals(NoticeDelivery.LOUD, selected.delivery)
    }

    @Test
    fun batchAllSuppressedReturnsNull() {
        val prefs = OmmeshAppPrefs(
            notificationsEnabled = true,
            channelsLevel = OmmeshAppPrefs.LEVEL_MENTIONS
        )
        val selected = MessageNotifier.selectBatchCandidate(
            items = listOf("Alice: hello", "Bob: world"),
            prefs = prefs,
            conversationId = "ch:0",
            selfName = "Alex",
            decodeLookalikes = { it }
        ) { body ->
            MessageNotifier.BatchNoticeCandidate(body = body, isDirect = false)
        }
        assertNull(selected)
    }

    @Test
    fun remoteIsRsInferredFromConsoleRepliesBeforeNodeMcrsArrives() {
        // #195: Even before nodeMcrs or ownerInfo is fetched, replies in the console identify Ommesh FW.
        val empty = emptyList<ConsoleEntryRecord>()
        assertFalse(inferRemoteIsRs(empty, ownerFirmware = null, hasNodeMcrs = false))
        assertTrue(inferRemoteIsRs(empty, ownerFirmware = "ommesh-fw D320", hasNodeMcrs = false))
        assertTrue(inferRemoteIsRs(empty, ownerFirmware = null, hasNodeMcrs = true))

        val fwServerOk = listOf(
            ConsoleEntryRecord(
                id = "1",
                command = "get fw.server",
                reply = "> nw.ommesh.ru",
                atMs = 1L,
                status = "done"
            )
        )
        assertTrue(inferRemoteIsRs(fwServerOk, ownerFirmware = null, hasNodeMcrs = false))

        val fwUnknown = listOf(
            ConsoleEntryRecord(
                id = "2",
                command = "get fw.server",
                reply = "Unknown command",
                atMs = 2L,
                status = "done"
            )
        )
        assertFalse(inferRemoteIsRs(fwUnknown, ownerFirmware = null, hasNodeMcrs = false))

        val verOmmesh = listOf(
            ConsoleEntryRecord(
                id = "3",
                command = "ver",
                reply = "ommesh-fw D326 (Heltec V4)",
                atMs = 3L,
                status = "done"
            )
        )
        assertTrue(inferRemoteIsRs(verOmmesh, ownerFirmware = null, hasNodeMcrs = false))
    }

    @Test
    fun nonGpsBoardWithStaleCustomVarDoesNotBlockPhoneGps() {
        // #198: A board whose MCEP features omit GPS must not block phone GPS even if gps=1 remained in prefs.
        val noGpsMcrs = McrsInfo(
            version = 4,
            board = 1,
            role = 2,
            counter = 326,
            caps = 0L,
            productVersion = "0.9.0",
            features = listOf(McepFeature(id = McepFeatures.WIFI, version = 1))
        )
        assertFalse(FollowPhoneManager.radioGpsActive(mapOf("gps" to "1"), noGpsMcrs))

        val withGpsMcrs = McrsInfo(
            version = 4,
            board = 4,
            role = 2,
            counter = 326,
            caps = 1L shl 3,
            productVersion = "0.9.0",
            features = listOf(McepFeature(id = McepFeatures.GPS, version = 1))
        )
        assertTrue(FollowPhoneManager.radioGpsActive(mapOf("gps" to "1"), withGpsMcrs))
        assertFalse(FollowPhoneManager.radioGpsActive(mapOf("gps" to "0"), withGpsMcrs))

        // Upstream / legacy firmware without MCRS falls back to customVars["gps"] == "1".
        assertTrue(FollowPhoneManager.radioGpsActive(mapOf("gps" to "1"), null))
        assertFalse(FollowPhoneManager.radioGpsActive(mapOf("gps" to "0"), null))
    }

    @Test
    fun lto1sBatteryTypeNormalizedAndListed() {
        // #206: LTO 1S must be recognized as its own chemistry alongside LTO 2S.
        assertEquals("lto1s", normalizeBatteryType("lto1s"))
        assertEquals("lto1s", normalizeBatteryType("LTO1S"))
        assertEquals("lto2s", normalizeBatteryType("lto2s"))
        assertEquals("lto2s", normalizeBatteryType("lto"))
        val ids = NodeReadingsMath.batteryTypes("ru").map { it.id }
        assertTrue("lto1s must be offered in battery choices", "lto1s" in ids)
        assertTrue("lto2s must remain in battery choices", "lto2s" in ids)
    }

    @Test
    fun hardwareKeyboardEnterSendsWhileVirtualKeyboardKeepsNewline() {
        // #148: Bluetooth/USB keyboard Enter sends; Shift+Enter or virtual keyboard keeps newline.
        assertEquals(
            HardwareEnterAction.SEND,
            classifyHardwareEnter(
                keyCode = KeyEvent.KEYCODE_ENTER,
                action = KeyEvent.ACTION_DOWN,
                deviceId = 7,
                isShiftPressed = false,
                isCtrlPressed = false,
                isAltPressed = false,
                isMetaPressed = false
            )
        )
        assertEquals(
            HardwareEnterAction.SEND,
            classifyHardwareEnter(
                keyCode = KeyEvent.KEYCODE_NUMPAD_ENTER,
                action = KeyEvent.ACTION_DOWN,
                deviceId = 7,
                isShiftPressed = false,
                isCtrlPressed = false,
                isAltPressed = false,
                isMetaPressed = false
            )
        )
        assertEquals(
            HardwareEnterAction.IGNORE,
            classifyHardwareEnter(
                keyCode = KeyEvent.KEYCODE_ENTER,
                action = KeyEvent.ACTION_DOWN,
                deviceId = 7,
                isShiftPressed = true,
                isCtrlPressed = false,
                isAltPressed = false,
                isMetaPressed = false
            )
        )
        assertEquals(
            HardwareEnterAction.INSERT_NEWLINE,
            classifyHardwareEnter(
                keyCode = KeyEvent.KEYCODE_ENTER,
                action = KeyEvent.ACTION_DOWN,
                deviceId = 7,
                isShiftPressed = false,
                isCtrlPressed = true,
                isAltPressed = false,
                isMetaPressed = false
            )
        )
        assertEquals(
            HardwareEnterAction.IGNORE,
            classifyHardwareEnter(
                keyCode = KeyEvent.KEYCODE_ENTER,
                action = KeyEvent.ACTION_DOWN,
                deviceId = KeyCharacterMap.VIRTUAL_KEYBOARD,
                isShiftPressed = false,
                isCtrlPressed = false,
                isAltPressed = false,
                isMetaPressed = false
            )
        )
        assertEquals(
            HardwareEnterAction.IGNORE,
            classifyHardwareEnter(
                keyCode = KeyEvent.KEYCODE_ENTER,
                action = KeyEvent.ACTION_UP,
                deviceId = 7,
                isShiftPressed = false,
                isCtrlPressed = false,
                isAltPressed = false,
                isMetaPressed = false
            )
        )
    }
}
