package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.model.MessageDirection
import dev.cm4ker.meshnet.app.model.MessageRecord
import dev.cm4ker.meshnet.app.model.MessageStatus
import dev.cm4ker.meshnet.app.ui.components.computeChatDays
import dev.cm4ker.meshnet.app.ui.components.findDayIndexForMessage
import dev.cm4ker.meshnet.app.ui.components.placeFloatingDay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatDayNavigationTest {

    private fun msg(id: String, tsSec: Long): MessageRecord = MessageRecord(
        id = id,
        conversation = "ch:0",
        direction = MessageDirection.IN,
        text = "msg $id",
        senderName = "Alice",
        timestamp = tsSec,
        receivedAt = tsSec * 1000L,
        snr = null,
        hops = null,
        status = MessageStatus.DELIVERED,
        ackTag = null,
        roundTripMs = null,
        error = null
    )

    @Test
    fun computeChatDaysGroupsMessagesAndCountsPerDay() {
        val day0 = 1_700_000_000L // UTC day boundary test with tzOffset = 0
        val baseDayStart = (day0 / 86_400L) * 86_400L
        val list = listOf(
            msg("m0", baseDayStart + 60),
            msg("m1", baseDayStart + 3_600),
            msg("m2", baseDayStart + 86_400 + 10),
            msg("m3", baseDayStart + 86_400 * 2 + 100),
            msg("m4", baseDayStart + 86_400 * 2 + 200),
            msg("m5", baseDayStart + 86_400 * 2 + 300)
        )

        val days = computeChatDays(list, tzOffsetSec = 0L) { ts -> "day-${ts / 86_400L}" }
        assertEquals(3, days.size)

        assertEquals("m0", days[0].id)
        assertEquals(0, days[0].fromIndex)
        assertEquals(2, days[0].count)

        assertEquals("m2", days[1].id)
        assertEquals(2, days[1].fromIndex)
        assertEquals(1, days[1].count)

        assertEquals("m3", days[2].id)
        assertEquals(3, days[2].fromIndex)
        assertEquals(3, days[2].count)

        assertEquals(0, findDayIndexForMessage(days, 0))
        assertEquals(0, findDayIndexForMessage(days, 1))
        assertEquals(1, findDayIndexForMessage(days, 2))
        assertEquals(2, findDayIndexForMessage(days, 5))
    }

    @Test
    fun placeFloatingDayMatchesWebFloatingDayGeometry() {
        val base = 1_700_000_000L
        val dStart = (base / 86_400L) * 86_400L
        val list = listOf(
            msg("a", dStart + 10),
            msg("b", dStart + 20),
            msg("c", dStart + 86_400 + 10),
            msg("d", dStart + 86_400 + 20)
        )
        val days = computeChatDays(list, tzOffsetSec = 0L) { ts -> "D${ts / 86_400L}" }

        // At top of list: first day inline header is still below restTopPx (20 > 8 + 1) -> null (no duplicate chip)
        val atTop = placeFloatingDay(
            days = days,
            firstVisibleIndex = 0,
            visibleDayTopsPx = mapOf(0 to 20f, 1 to 400f),
            restTopPx = 8f,
            pillHeightPx = 22f,
            gapPx = 4f
        )
        assertNull(atTop)

        // First day scrolled past restTopPx, second day far below -> day 0 floats cleanly with shift 0
        val scrolled = placeFloatingDay(
            days = days,
            firstVisibleIndex = 1,
            visibleDayTopsPx = mapOf(1 to 200f),
            restTopPx = 8f,
            pillHeightPx = 22f,
            gapPx = 4f
        )
        assertNotNull(scrolled)
        assertEquals(0, scrolled!!.dayIndex)
        assertEquals(0f, scrolled.shiftPx, 0.001f)
        assertFalse(scrolled.coversInline)

        // Second day approaches restTopPx + pillHeightPx + gapPx = 34px (at 24px) -> pushes day 0 up by -10px
        val pushing = placeFloatingDay(
            days = days,
            firstVisibleIndex = 1,
            visibleDayTopsPx = mapOf(1 to 24f),
            restTopPx = 8f,
            pillHeightPx = 22f,
            gapPx = 4f
        )
        assertNotNull(pushing)
        assertEquals(0, pushing!!.dayIndex)
        assertEquals(-10f, pushing.shiftPx, 0.001f)

        // Second day reaches restTopPx (8px) -> switches to day 1, coversInline = true, shift = 0
        val switched = placeFloatingDay(
            days = days,
            firstVisibleIndex = 2,
            visibleDayTopsPx = mapOf(1 to 8f),
            restTopPx = 8f,
            pillHeightPx = 22f,
            gapPx = 4f
        )
        assertNotNull(switched)
        assertEquals(1, switched!!.dayIndex)
        assertEquals(0f, switched.shiftPx, 0.001f)
        assertTrue(switched.coversInline)
    }
}
