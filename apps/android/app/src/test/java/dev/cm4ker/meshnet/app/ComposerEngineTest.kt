package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.model.MessageDirection
import dev.cm4ker.meshnet.app.model.MessageRecord
import dev.cm4ker.meshnet.app.model.MessageStatus
import dev.cm4ker.meshnet.app.text.ComposerEngine
import dev.cm4ker.meshnet.app.text.MultipartAssembler
import dev.cm4ker.meshnet.app.text.MultipartAssemblyStatus
import dev.cm4ker.meshnet.app.text.MultipartBodyPiece
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposerEngineTest {
    @Test
    fun mentionQueryFindsCaretQuery() {
        val q = ComposerEngine.mentionQuery("Привет @Al", 10)
        assertNotNull(q)
        assertEquals(7, q!!.start)
        assertEquals("Al", q.query)

        assertNull(ComposerEngine.mentionQuery("email@test.ru", 13))
        assertEquals("@[Alice] ", ComposerEngine.mentionOf("Alice"))
    }

    @Test
    fun translitAndCursiveSaveBytes() {
        assertTrue(ComposerEngine.hasCyrillic("Привет мир"))
        assertFalse(ComposerEngine.hasCyrillic("Hello world"))
        assertEquals("Privet mir", ComposerEngine.translit("Привет мир"))

        val exact = ComposerEngine.packLookalikes("привет мир", on = true, near = false, cursive = false)
        val all = ComposerEngine.packLookalikes("привет мир", on = true, near = true, cursive = true)
        assertTrue(ComposerEngine.utf8Bytes(all) < ComposerEngine.utf8Bytes(exact))
        // Mentions stay untouched
        assertEquals("@[Привет] npuвem", ComposerEngine.packLookalikes("@[Привет] привет", on = true, near = true, cursive = true))
    }

    @Test
    fun splitPartsRespectsBudget() {
        val longText = List(40) { "word$it" }.joinToString(" ")
        val parts = ComposerEngine.splitParts(longText, 60)
        assertTrue(parts.size >= 3)
        for (p in parts) {
            assertTrue("Part exceeded budget: $p", ComposerEngine.utf8Bytes(p) <= 60)
        }
        assertTrue(parts.first().endsWith("(1/${parts.size})"))
        assertTrue(parts.last().endsWith("(${parts.size}/${parts.size})"))
    }

    @Test
    fun longestLinkExtractsUrl() {
        val found = ComposerEngine.longestLink("Посмотри https://example.com/a/b/c?x=1, и https://ok.ru")
        assertNotNull(found)
        assertEquals("https://example.com/a/b/c?x=1", found!!.href)
    }

    @Test
    fun groupedMultipartSeparatesInterleavedStreamsAndOrdersOutOfOrderParts() {
        val textA = List(25) { "alpha$it" }.joinToString(" ")
        val textB = List(25) { "beta$it" }.joinToString(" ")
        val partsA = ComposerEngine.splitPartsGrouped(textA, 70, 0)
        val partsB = ComposerEngine.splitPartsGrouped(textB, 70, 1)
        assertTrue(partsA.size >= 3)
        assertTrue(partsB.size >= 3)
        for (p in partsA) assertTrue(ComposerEngine.utf8Bytes(p) <= 70)
        for (p in partsB) assertTrue(ComposerEngine.utf8Bytes(p) <= 70)

        fun incoming(id: String, text: String, atMs: Long) = MessageRecord(
            id = id,
            conversation = "ch:1",
            direction = MessageDirection.IN,
            text = text,
            senderName = "Wan7",
            timestamp = atMs / 1000L,
            receivedAt = atMs,
            snr = 4.5,
            hops = 1,
            status = MessageStatus.DELIVERED,
            ackTag = null,
            roundTripMs = null,
            error = null
        )

        // Interleave A (missing middle part) and complete B out of order.
        val list = mutableListOf(
            incoming("a1", partsA.first(), 1_000L),
            incoming("b1", partsB.first(), 2_000L),
            incoming("aLast", partsA.last(), 3_000L),
            incoming("bLast", partsB.last(), 4_000L)
        )
        for (i in 1 until partsB.lastIndex) {
            list.add(incoming("b${i + 1}", partsB[i], 5_000L + i * 500L))
        }

        val live = MultipartAssembler.foldMessages(list, nowMs = 10_000L)
        assertEquals(2, live.messages.size)
        assertTrue(live.hasAssembling)

        val groupA = live.byAnchor["a1"]
        assertNotNull(groupA)
        assertEquals(MultipartAssemblyStatus.ASSEMBLING, groupA!!.status)
        assertTrue(groupA.pieces.any { it is MultipartBodyPiece.Gap })

        val groupB = live.byAnchor["b1"]
        assertNotNull(groupB)
        assertEquals(MultipartAssemblyStatus.COMPLETE, groupB!!.status)
        assertEquals(textB, groupB.joinedText)

        // After timeout, A transitions to INCOMPLETE without losing received parts.
        val timedOut = MultipartAssembler.foldMessages(list, nowMs = 80_000L)
        assertFalse(timedOut.hasAssembling)
        assertEquals(MultipartAssemblyStatus.INCOMPLETE, timedOut.byAnchor["a1"]?.status)
    }
}
