package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.service.MessageNotifier
import dev.cm4ker.meshnet.app.service.NoticeDelivery
import dev.cm4ker.meshnet.app.session.AppSettingsStore
import dev.cm4ker.meshnet.app.session.OmmeshAppPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class QuietScheduleTest {
    private val utc: TimeZone = TimeZone.getTimeZone("UTC")
    private lateinit var prefs: FakeSharedPreferences

    @Before
    fun setUp() {
        prefs = FakeSharedPreferences()
        AppSettingsStore.init(prefs)
    }

    private fun utcMs(year: Int, month1Based: Int, day: Int, hour: Int, minute: Int = 0): Long {
        val cal = Calendar.getInstance(utc).apply {
            clear()
            set(year, month1Based - 1, day, hour, minute, 0)
        }
        return cal.timeInMillis
    }

    @Test
    fun manualQuietModesOffHourMorningAndForever() {
        // Wednesday 2026-06-10 22:00 UTC
        val t2200 = utcMs(2026, 6, 10, 22, 0)
        assertFalse(OmmeshAppPrefs().isQuietAt(t2200, utc))

        AppSettingsStore.setQuietForHour(t2200)
        val afterHour = AppSettingsStore.current
        assertTrue(afterHour.isQuietAt(t2200, utc))
        assertTrue(afterHour.isQuietAt(t2200 + 59 * 60_000L, utc))
        assertFalse(afterHour.isQuietAt(t2200 + 60 * 60_000L, utc))

        // Until morning (default 07:00) from 22:00 -> next day 07:00
        AppSettingsStore.setQuietUntilMorning(t2200, utc)
        val morning = AppSettingsStore.current
        assertEquals(utcMs(2026, 6, 11, 7, 0), morning.quietEndsAt(t2200, utc))
        assertTrue(morning.isQuietAt(utcMs(2026, 6, 11, 6, 59), utc))
        assertFalse(morning.isQuietAt(utcMs(2026, 6, 11, 7, 0), utc))

        // Until morning from 02:00 -> same day 07:00
        val t0200 = utcMs(2026, 6, 11, 2, 0)
        AppSettingsStore.setQuietUntilMorning(t0200, utc)
        assertEquals(utcMs(2026, 6, 11, 7, 0), AppSettingsStore.current.quietEndsAt(t0200, utc))

        // Forever (-1L)
        AppSettingsStore.setQuietForever()
        val forever = AppSettingsStore.current
        assertEquals(OmmeshAppPrefs.QUIET_MANUAL_FOREVER, forever.quietManualUntil)
        assertTrue(forever.isQuietAt(t2200, utc))
        assertTrue(forever.isQuietForeverAt(t2200, utc))
        assertNull(forever.nextQuietTurnAt(t2200, utc))
    }

    @Test
    fun nightlyScheduleCrossesMidnightAndRespectsWeekdaysVsWeekends() {
        // 2026-06-12 is Friday, 2026-06-13 is Saturday, 2026-06-14 is Sunday, 2026-06-15 is Monday.
        val weekdaysOnly = OmmeshAppPrefs(
            quietNightEnabled = true,
            quietNightFromMin = 23 * 60,
            quietNightToMin = 7 * 60,
            quietNightDays = OmmeshAppPrefs.QUIET_DAYS_WEEKDAYS
        )
        // Friday 23:30 starts on Friday (weekday) -> quiet, carries into Saturday 06:30 -> quiet
        assertTrue(weekdaysOnly.isQuietAt(utcMs(2026, 6, 12, 23, 30), utc))
        assertTrue(weekdaysOnly.isQuietAt(utcMs(2026, 6, 13, 6, 30), utc))
        assertFalse(weekdaysOnly.isQuietAt(utcMs(2026, 6, 13, 7, 0), utc))
        // Saturday 23:30 starts on Saturday (weekend) -> NOT quiet for weekdays schedule
        assertFalse(weekdaysOnly.isQuietAt(utcMs(2026, 6, 13, 23, 30), utc))
        assertFalse(weekdaysOnly.isQuietAt(utcMs(2026, 6, 14, 2, 0), utc))
        // Monday 23:00 -> quiet again
        assertTrue(weekdaysOnly.isQuietAt(utcMs(2026, 6, 15, 23, 0), utc))

        val weekendsOnly = weekdaysOnly.copy(quietNightDays = OmmeshAppPrefs.QUIET_DAYS_WEEKENDS)
        assertFalse(weekendsOnly.isQuietAt(utcMs(2026, 6, 12, 23, 30), utc))
        assertTrue(weekendsOnly.isQuietAt(utcMs(2026, 6, 13, 23, 30), utc))
        assertTrue(weekendsOnly.isQuietAt(utcMs(2026, 6, 14, 23, 30), utc))
        assertTrue(weekendsOnly.isQuietAt(utcMs(2026, 6, 15, 6, 0), utc))
    }

    @Test
    fun turningOffMidNightSetsAwakeOnlyForThatNight() {
        AppSettingsStore.setQuietNightSchedule(
            enabled = true,
            fromMin = 23 * 60,
            toMin = 7 * 60,
            days = OmmeshAppPrefs.QUIET_DAYS_ALL
        )
        val midNight = utcMs(2026, 6, 11, 1, 30) // inside June 10 23:00..June 11 07:00
        assertTrue(AppSettingsStore.current.isQuietAt(midNight, utc))

        // Turn off mid-night
        AppSettingsStore.setQuietOff(midNight, utc)
        val afterOff = AppSettingsStore.current
        assertEquals(utcMs(2026, 6, 11, 7, 0), afterOff.quietAwakeUntil)
        assertFalse(afterOff.isQuietAt(midNight, utc))
        assertFalse(afterOff.isQuietAt(utcMs(2026, 6, 11, 6, 59), utc))
        // Next night is quiet again!
        assertTrue(afterOff.isQuietAt(utcMs(2026, 6, 11, 23, 0), utc))
    }

    @Test
    fun extendOneHourAndSpanMerging() {
        AppSettingsStore.setQuietNightSchedule(enabled = true, fromMin = 23 * 60, toMin = 7 * 60, days = "all")
        val t0630 = utcMs(2026, 6, 11, 6, 30)
        AppSettingsStore.extendQuietOneHour(t0630, utc)
        val extended = AppSettingsStore.current
        assertEquals(utcMs(2026, 6, 11, 8, 0), extended.quietEndsAt(t0630, utc))
        assertTrue(extended.isQuietAt(utcMs(2026, 6, 11, 7, 59), utc))
        assertFalse(extended.isQuietAt(utcMs(2026, 6, 11, 8, 0), utc))
    }

    @Test
    fun ringsThroughRulesForFavouritesAndMentions() {
        val favOnly = OmmeshAppPrefs(quietAllowFavourites = true, quietAllowMentions = false)
        assertTrue(favOnly.ringsThrough(isFavourite = true, isMention = false))
        assertFalse(favOnly.ringsThrough(isFavourite = false, isMention = true))
        // Channel message from a favourite contact does NOT ring through as direct favourite
        assertFalse(favOnly.ringsThrough(isDirect = false, isFavouriteContact = true, isMention = false))

        val mentionsOnly = OmmeshAppPrefs(quietAllowFavourites = false, quietAllowMentions = true)
        assertFalse(mentionsOnly.ringsThrough(isFavourite = true, isMention = false))
        assertTrue(mentionsOnly.ringsThrough(isFavourite = false, isMention = true))
    }

    @Test
    fun notifierEvaluatesQuietBlockedMentionsNodesAndApps() {
        val now = utcMs(2026, 6, 11, 2, 0)
        val base = OmmeshAppPrefs(
            notificationsEnabled = true,
            directEnabled = true,
            channelsLevel = OmmeshAppPrefs.LEVEL_MENTIONS,
            nodesLevel = OmmeshAppPrefs.NODE_LEVEL_PEOPLE,
            appsEnabled = true,
            quietManualUntil = OmmeshAppPrefs.QUIET_MANUAL_FOREVER,
            quietAllowFavourites = true,
            quietAllowMentions = true,
            globalBlockedSenders = setOf("n:spammer", "k:deadbeef")
        )

        // Blocked channel sender (even with Cyrillic lookalike 'р'/'а'/'е'!) is suppressed
        assertEquals(
            NoticeDelivery.SUPPRESS,
            MessageNotifier.evaluateMessageNotice(
                prefs = base,
                conversationId = "ch:0",
                body = "@[Alice] buy now!",
                selfName = "Alice",
                senderName = "Sраmmеr", // Cyrillic р, а, е -> folds to "spammer"
                isDirect = false,
                nowMs = now,
                timeZone = utc
            )
        )

        // Channel message without mention suppressed under channelsLevel="mentions"
        assertEquals(
            NoticeDelivery.SUPPRESS,
            MessageNotifier.evaluateMessageNotice(
                prefs = base,
                conversationId = "ch:0",
                body = "Hello everyone",
                selfName = "Alice",
                senderName = "Bob",
                isDirect = false,
                nowMs = now,
                timeZone = utc
            )
        )

        // Channel message with exact @[Alice] rings loud because quietAllowMentions=true
        assertEquals(
            NoticeDelivery.LOUD,
            MessageNotifier.evaluateMessageNotice(
                prefs = base,
                conversationId = "ch:0",
                body = "Hey @[Alice] check this",
                selfName = "Alice",
                senderName = "Bob",
                isDirect = false,
                nowMs = now,
                timeZone = utc
            )
        )

        // Lookalike-decoded mention matches @[Ольга] even when sent with Latin O/a
        assertTrue(
            MessageNotifier.mentionsMe(
                body = "@[Oльгa] привет",
                selfName = "Ольга",
                decodeLookalikes = { it.replace("Oльгa", "Ольга") }
            )
        )

        // Direct message from non-favourite during quiet -> QUIET_DND
        assertEquals(
            NoticeDelivery.QUIET_DND,
            MessageNotifier.evaluateMessageNotice(
                prefs = base,
                conversationId = "c:bob",
                body = "ping",
                selfName = "Alice",
                isDirect = true,
                isFavouriteContact = false,
                nowMs = now,
                timeZone = utc
            )
        )

        // Direct message from favourite during quiet -> LOUD
        assertEquals(
            NoticeDelivery.LOUD,
            MessageNotifier.evaluateMessageNotice(
                prefs = base,
                conversationId = "c:fav",
                body = "urgent",
                selfName = "Alice",
                isDirect = true,
                isFavouriteContact = true,
                nowMs = now,
                timeZone = utc
            )
        )

        // New nodes are suppressed during quiet hours
        assertEquals(NoticeDelivery.SUPPRESS, MessageNotifier.evaluateNodeNotice(base, nodeType = 1, nowMs = now, timeZone = utc))
        // Outside quiet hours, people (type=1) rings loud while repeater (type=2) is suppressed under "people"
        val loudPrefs = base.copy(quietManualUntil = 0L)
        assertEquals(NoticeDelivery.LOUD, MessageNotifier.evaluateNodeNotice(loudPrefs, nodeType = 1, nowMs = now, timeZone = utc))
        assertEquals(NoticeDelivery.SUPPRESS, MessageNotifier.evaluateNodeNotice(loudPrefs, nodeType = 2, nowMs = now, timeZone = utc))
        assertEquals(
            NoticeDelivery.LOUD,
            MessageNotifier.evaluateNodeNotice(loudPrefs.copy(nodesLevel = OmmeshAppPrefs.NODE_LEVEL_ALL), nodeType = 2, nowMs = now, timeZone = utc)
        )

        // Mini-app per-app notice levels + quiet hours
        val appPrefs = loudPrefs.copy(
            perAppNoticeLevel = mapOf("10" to "silent", "11" to "off")
        )
        assertEquals(NoticeDelivery.LOUD, MessageNotifier.evaluateAppNotice(appPrefs, "9", nowMs = now, timeZone = utc))
        assertEquals(NoticeDelivery.QUIET_DND, MessageNotifier.evaluateAppNotice(appPrefs, "10", nowMs = now, timeZone = utc))
        assertEquals(NoticeDelivery.SUPPRESS, MessageNotifier.evaluateAppNotice(appPrefs, "11", nowMs = now, timeZone = utc))
        assertEquals(NoticeDelivery.QUIET_DND, MessageNotifier.evaluateAppNotice(base, "9", nowMs = now, timeZone = utc))

        // Sound normalization & channel IDs
        assertEquals("roger", MessageNotifier.normalizeSound("ack"))
        assertEquals("ommesh_direct_roger", MessageNotifier.channelId("direct", "ack"))
        assertEquals("ommesh_apps_none", MessageNotifier.channelId("apps", "none"))
        assertNotNull(MessageNotifier.notificationIdForTag("c:ch:0"))
        assertTrue(MessageNotifier.notificationIdForTag("c:ch:0") >= 1000)
    }
}
