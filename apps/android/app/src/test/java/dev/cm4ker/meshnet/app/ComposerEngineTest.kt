package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.text.ComposerEngine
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
}
