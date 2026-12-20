package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.radio.BleConnectQueue
import dev.cm4ker.meshnet.app.radio.BleRelayServer
import dev.cm4ker.meshnet.app.service.MeshRelayService
import dev.cm4ker.meshnet.app.service.MessageNotifier
import dev.cm4ker.meshnet.app.service.NoticeDelivery
import dev.cm4ker.meshnet.app.session.AppSettingsStore
import dev.cm4ker.meshnet.app.session.OmmeshAppPrefs
import dev.cm4ker.meshnet.app.session.RadioSessionManager
import dev.cm4ker.meshnet.app.session.SavedRadioTarget
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MultiRadioTest {
    private lateinit var prefs: FakeSharedPreferences
    private val keyA = "a".repeat(64)
    private val keyB = "b".repeat(64)

    @Before
    fun setUp() {
        prefs = FakeSharedPreferences()
        AppSettingsStore.init(prefs)
    }

    @Test
    fun bleConnectQueueSerializesHandshakesWithSettleDelay() {
        val scheduled = mutableListOf<Pair<Long, () -> Unit>>()
        val queue = BleConnectQueue(settleDelayMs = 350L) { delay, action ->
            scheduled.add(delay to action)
        }
        val started = mutableListOf<String>()

        val release1 = queue.enqueue { started.add("first") }
        val release2 = queue.enqueue { started.add("second") }
        val release3 = queue.enqueue { started.add("third") }

        // Only the first handshake is scheduled immediately; others wait.
        assertEquals(1, scheduled.size)
        assertEquals(0L, scheduled[0].first)
        scheduled.removeAt(0).second()
        assertEquals(listOf("first"), started)

        // Cancel the second before it runs; releasing the first should settle and run the third.
        release2()
        release1()
        release1() // Idempotent release must not double-schedule.
        assertEquals(1, scheduled.size)
        assertEquals(350L, scheduled[0].first)
        scheduled.removeAt(0).second()
        assertEquals(listOf("first", "third"), started)

        release3()
        assertTrue(scheduled.isEmpty())
    }

    @Test
    fun perChatPreferencesStayIsolatedAcrossRadiosWithLegacyFallback() {
        AppSettingsStore.muteChat("ch:0", radioKey = keyA)
        AppSettingsStore.setPerChatSound("ch:0", OmmeshAppPrefs.SIGNAL_SONAR, radioKey = keyA)
        AppSettingsStore.setChatBackgroundOverride("ch:0", "planets", radioKey = keyA)

        // Reload from SharedPreferences to verify scoped keys survive disk persistence.
        val reloaded = AppSettingsStore.reload(prefs)

        assertTrue(reloaded.isChatMutedAt("ch:0", radioKey = keyA))
        assertFalse(reloaded.isChatMutedAt("ch:0", radioKey = keyB))
        assertEquals(OmmeshAppPrefs.LEVEL_OFF, reloaded.effectiveChatNoticeLevel("ch:0", isDirect = false, radioKey = keyA))
        assertEquals(OmmeshAppPrefs.LEVEL_ALL, reloaded.effectiveChatNoticeLevel("ch:0", isDirect = false, radioKey = keyB))

        assertEquals(OmmeshAppPrefs.SIGNAL_SONAR, reloaded.chatSoundFor("ch:0", radioKey = keyA))
        assertNull(reloaded.chatSoundFor("ch:0", radioKey = keyB))
        assertEquals(mapOf("ch:0" to OmmeshAppPrefs.SIGNAL_SONAR), reloaded.perChatSoundsForRadio(keyA))
        assertTrue(reloaded.perChatSoundsForRadio(keyB).isEmpty())

        assertEquals("planets", reloaded.effectiveBackground("ch:0", radioKey = keyA))
        assertEquals(OmmeshAppPrefs.DEFAULT_CHAT_BACKGROUND, reloaded.effectiveBackground("ch:0", radioKey = keyB))

        // MessageNotifier evaluates policy strictly per radio.
        assertEquals(
            NoticeDelivery.SUPPRESS,
            MessageNotifier.evaluateMessageNotice(reloaded, "ch:0", "hello", isDirect = false, radioKey = keyA)
        )
        assertEquals(
            NoticeDelivery.LOUD,
            MessageNotifier.evaluateMessageNotice(reloaded, "ch:0", "hello", isDirect = false, radioKey = keyB)
        )

        // Legacy unscoped mute still applies when no scoped override exists, and unmuting clears it.
        AppSettingsStore.muteChat("ch:1", radioKey = null)
        assertTrue(AppSettingsStore.current.isChatMutedAt("ch:1", radioKey = keyB))
        AppSettingsStore.unmuteChat("ch:1", radioKey = keyB)
        assertFalse(AppSettingsStore.current.isChatMutedAt("ch:1", radioKey = keyB))
    }

    @Test
    fun notificationTagsDistinguishSameEntityAcrossRadios() {
        val node = "12".repeat(32)
        val tagA = MessageNotifier.nodeTag(node, keyA)
        val tagB = MessageNotifier.nodeTag(node, keyB)
        assertNotEquals(tagA, tagB)
        assertNotEquals(MessageNotifier.notificationIdForTag(tagA), MessageNotifier.notificationIdForTag(tagB))

        val appA = MessageNotifier.appTag("chess", "game-1", keyA)
        val appB = MessageNotifier.appTag("chess", "game-1", keyB)
        assertNotEquals(appA, appB)
    }

    @Test
    fun savedMultiRadioJsonDeduplicatesCapsAndSkipsDemo() {
        val list = listOf(
            SavedRadioTarget(kind = "ble", label = "Pocket", address = "AA:BB:CC:DD:EE:01", radioKey = keyA),
            SavedRadioTarget(kind = "ble", label = "Pocket dup", address = "aa:bb:cc:dd:ee:01", radioKey = keyA),
            SavedRadioTarget(kind = "tcp", label = "Home 868", host = "192.168.1.40", port = 5000, radioKey = keyB),
            SavedRadioTarget(kind = "demo", label = "Demo"),
            SavedRadioTarget(kind = "tcp", label = "Dacha", host = "10.8.0.14", port = 5000),
            SavedRadioTarget(kind = "tcp", label = "Roof", host = "10.8.0.15", port = 5000),
            SavedRadioTarget(kind = "tcp", label = "Overflow", host = "10.8.0.16", port = 5000)
        )
        val raw = RadioSessionManager.serializeSavedRadiosJson(list)
        val parsed = RadioSessionManager.parseSavedRadiosJson(raw)

        assertEquals(RadioSessionManager.MAX_RADIOS, parsed.size)
        assertEquals("ble", parsed[0].kind)
        assertEquals("AA:BB:CC:DD:EE:01", parsed[0].address)
        assertEquals("tcp", parsed[1].kind)
        assertEquals("192.168.1.40", parsed[1].host)
        assertTrue(parsed.none { it.kind == "demo" })
    }

    @Test
    fun bleRelayInboxDbFilenameIsIsolatedPerVerifiedRadioKey() {
        assertNull(BleRelayServer.inboxDbFileNameForKey(null))
        assertNull(BleRelayServer.inboxDbFileNameForKey(""))
        assertNull(BleRelayServer.inboxDbFileNameForKey("not-a-valid-key"))
        assertEquals(
            "relay_inboxes_key_$keyA.db",
            BleRelayServer.inboxDbFileNameForKey(keyA.uppercase())
        )
        assertNotEquals(
            BleRelayServer.inboxDbFileNameForKey(keyA),
            BleRelayServer.inboxDbFileNameForKey(keyB)
        )
    }

    @Test
    fun relayServiceFormatsSingleAndMultiRadioNotifications() {
        val prevLang = OmmeshI18n.currentLang
        OmmeshI18n.setLanguageOverride(OmmeshI18n.LANG_EN)
        try {
            val single = MeshRelayService.formatMultiRadioNotificationText(
                listOf(MeshRelayService.SlotRelayInfo("Home 868", reconnecting = false))
            )
            assertTrue(single.first.contains("Home 868"))

            val twoOnline = MeshRelayService.formatMultiRadioNotificationText(
                listOf(
                    MeshRelayService.SlotRelayInfo("Home 868", reconnecting = false),
                    MeshRelayService.SlotRelayInfo("Pocket", reconnecting = false)
                )
            )
            assertTrue(twoOnline.second.contains("Home 868"))
            assertTrue(twoOnline.second.contains("Pocket"))

            val mixed = MeshRelayService.formatMultiRadioNotificationText(
                listOf(
                    MeshRelayService.SlotRelayInfo("Home 868", reconnecting = false),
                    MeshRelayService.SlotRelayInfo("Pocket", reconnecting = true)
                )
            )
            assertTrue(mixed.second.contains("Home 868"))
            assertTrue(mixed.second.contains("Pocket"))
        } finally {
            OmmeshI18n.setLanguageOverride(prevLang)
        }
    }
}
