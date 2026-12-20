package dev.cm4ker.meshnet.app.text

import org.junit.Assert.assertEquals
import org.junit.Test

class MultipartReadTest {
    @Test
    fun oneBubbleAdvancesThroughEveryPartInArrivalOrder() {
        val ids = listOf("two", "one", "four", "three")
        val anchors = ids.associateWith { "two" }
        assertEquals(mapOf("two" to "three"), multipartReadThrough(ids.asSequence(), anchors))
        assertEquals(listOf("two"), unreadBubbles(ids, 4, anchors))
        assertEquals(listOf("two"), unreadBubbles(ids, 1, anchors))
    }

    @Test
    fun interleavedMessagesStopTheReadPositionUntilTheirOwnRowIsSeen() {
        val ids = listOf("old", "a1", "b1", "a2", "b2", "next")
        val anchors = mapOf("a1" to "a1", "a2" to "a1", "b1" to "b1", "b2" to "b1")
        val through = multipartReadThrough(ids.asSequence(), anchors)
        assertEquals("a1", through["a1"] ?: "a1")
        assertEquals("b2", through["b1"])
        assertEquals(listOf("a1", "b1", "next"), unreadBubbles(ids, 4, anchors))
        assertEquals(emptyList<String>(), unreadBubbles(ids, 0, anchors))
    }

    @Test
    fun latePartChangesReadPositionWithoutAddingARow() {
        val anchors = mapOf("first" to "first", "late" to "first")
        assertEquals(emptyMap<String, String>(), multipartReadThrough(sequenceOf("first"), anchors))
        assertEquals("late", multipartReadThrough(sequenceOf("first", "late"), anchors)["first"])
        assertEquals(listOf("a", "b"), unreadBubbles(listOf("a", "b"), 99, emptyMap()))
    }
}
