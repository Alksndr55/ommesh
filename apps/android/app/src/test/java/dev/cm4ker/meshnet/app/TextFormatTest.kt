package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.text.FormatKind
import dev.cm4ker.meshnet.app.text.FormatNode
import dev.cm4ker.meshnet.app.text.TextFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextFormatTest {
    @Test
    fun parsesBoldItalicStrikeCodeAndSpoiler() {
        val nodes = TextFormat.parse("**жирный** __курсив__ ~~зачёркнутый~~ `код` ||секрет||")
        val kinds = nodes.filterIsInstance<FormatNode.Styled>().map { it.kind }
        assertEquals(
            listOf(FormatKind.BOLD, FormatKind.ITALIC, FormatKind.STRIKE, FormatKind.CODE, FormatKind.SPOILER),
            kinds
        )
        assertEquals("жирный курсив зачёркнутый код ▒▒▒", TextFormat.plainText("**жирный** __курсив__ ~~зачёркнутый~~ `код` ||секрет||"))
    }

    @Test
    fun preservesSingleMarkersAndUrls() {
        val raw = "a * b _ c https://example.com/a__b__c"
        val nodes = TextFormat.parse(raw)
        assertEquals(1, nodes.size)
        assertTrue(nodes[0] is FormatNode.Text)
        assertEquals(raw, TextFormat.plainText(raw))
    }
}
