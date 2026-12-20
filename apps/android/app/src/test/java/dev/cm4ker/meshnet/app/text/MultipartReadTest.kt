package dev.cm4ker.meshnet.app.text

import dev.cm4ker.meshnet.app.model.ChannelRecord
import dev.cm4ker.meshnet.app.model.MessageDirection
import dev.cm4ker.meshnet.app.model.MessageRecord
import dev.cm4ker.meshnet.app.model.MessageStatus
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.ui.screens.buildChatListItems
import org.junit.Assert.assertEquals
import org.junit.Test

class MultipartReadTest {
    private fun msg(
        id: String,
        text: String = "body",
        direction: MessageDirection = MessageDirection.IN,
        receivedAt: Long = 1_000L,
        sender: String? = "Bob",
        convId: String = "ch:0"
    ) = MessageRecord(
        id = id,
        conversation = convId,
        direction = direction,
        text = text,
        senderName = if (direction == MessageDirection.IN) sender else null,
        timestamp = receivedAt / 1000L,
        receivedAt = receivedAt,
        snr = null,
        hops = null,
        status = MessageStatus.DELIVERED,
        ackTag = null,
        roundTripMs = null,
        error = null
    )

    @Test
    fun oneBubbleAdvancesThroughEveryPartInArrivalOrder() {
        val ids = listOf("two", "one", "four", "three")
        val records = ids.mapIndexed { i, id -> msg(id, receivedAt = 1_000L + i * 100L) }
        val anchors = ids.associateWith { "two" }
        assertEquals(mapOf("two" to "three"), multipartReadThrough(records, anchors))
        assertEquals(listOf("two"), unreadBubbles(ids, 4, anchors))
        assertEquals(listOf("two"), unreadBubbles(ids, 1, anchors))
    }

    @Test
    fun interleavedMessagesStopTheReadPositionUntilTheirOwnRowIsSeen() {
        val ids = listOf("old", "a1", "b1", "a2", "b2", "next")
        val records = ids.mapIndexed { i, id -> msg(id, receivedAt = 1_000L + i * 100L) }
        val anchors = mapOf("a1" to "a1", "a2" to "a1", "b1" to "b1", "b2" to "b1")
        val through = multipartReadThrough(records, anchors)
        assertEquals("a1", through["a1"] ?: "a1")
        assertEquals("b2", through["b1"])
        assertEquals(listOf("a1", "b1", "next"), unreadBubbles(ids, 4, anchors))
        assertEquals(emptyList<String>(), unreadBubbles(ids, 0, anchors))
    }

    @Test
    fun outgoingMessageBetweenPartsStillAdvancesReadPositionFromIncomingAndOutgoingRows() {
        val records = listOf(
            msg("a1", direction = MessageDirection.IN, receivedAt = 1_000L),
            msg("out1", direction = MessageDirection.OUT, receivedAt = 2_000L),
            msg("a2", direction = MessageDirection.IN, receivedAt = 3_000L),
            msg("b1", direction = MessageDirection.IN, receivedAt = 4_000L)
        )
        val anchors = mapOf("a1" to "a1", "a2" to "a1")
        val through = multipartReadThrough(records, anchors)
        assertEquals("a2", through["a1"])
        assertEquals("a2", through["out1"])
        assertEquals(null, through["b1"])
    }

    @Test
    fun latePartChangesReadPositionWithoutAddingARow() {
        val anchors = mapOf("first" to "first", "late" to "first")
        assertEquals(emptyMap<String, String>(), multipartReadThrough(listOf(msg("first")), anchors))
        assertEquals(
            "late",
            multipartReadThrough(listOf(msg("first"), msg("late")), anchors)["first"]
        )
        assertEquals(listOf("a", "b"), unreadBubbles(listOf("a", "b"), 99, emptyMap()))
    }

    @Test
    fun chatListAndTotalUnreadCountFourPartMessageAsOneBubble() {
        val parts = listOf(
            msg("old", text = "already read", receivedAt = 100L),
            msg("p1", text = "part one (1/4)", receivedAt = 1_000L),
            msg("p2", text = "part two (2/4)", receivedAt = 2_000L),
            msg("p3", text = "part three (3/4)", receivedAt = 3_000L),
            msg("p4", text = "part four (4/4)", receivedAt = 4_000L)
        )
        assertEquals(1, countUnreadBubbles(parts, 4))
        assertEquals(1, countUnreadBubbles(parts, 3))
        assertEquals(0, countUnreadBubbles(parts, 0))
        assertEquals(4, countUnreadBubbles(emptyList(), 4))

        val withTail = parts + msg("m5", text = "follow up", receivedAt = 5_000L)
        assertEquals(2, countUnreadBubbles(withTail, 5))

        val snapshot = SessionSnapshot(
            channels = listOf(ChannelRecord(index = 0, name = "Public", secret = "00")),
            messages = mapOf("ch:0" to withTail),
            unread = mapOf("ch:0" to 5)
        )
        assertEquals(2, snapshot.unreadBubbleCount("ch:0"))
        assertEquals(2, snapshot.totalUnread)
        val rows = buildChatListItems(snapshot, blocked = emptySet(), lang = "en")
        assertEquals(2, rows.first { it.conversationId == "ch:0" }.unread)
    }
}
