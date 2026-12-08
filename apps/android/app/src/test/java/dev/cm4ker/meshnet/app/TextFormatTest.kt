package dev.cm4ker.meshnet.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.buildAnnotatedString
import dev.cm4ker.meshnet.app.text.FormatKind
import dev.cm4ker.meshnet.app.text.FormatNode
import dev.cm4ker.meshnet.app.text.TextFormat
import dev.cm4ker.meshnet.app.ui.theme.OnyxColors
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

    @Test
    fun selfMentionAnnotatesForRoundedPillWithoutRawSpanBackground() {
        val annotated = buildAnnotatedString {
            TextFormat.appendFormatted(
                builder = this,
                text = "Привет @[AVA6 T096 🔋] и @[Other]",
                selfName = "AVA6 T096 🔋",
                accentColor = OnyxColors.bubbleAccent,
                accentSubtle = OnyxColors.bubbleAccentSubtle,
                textColor = OnyxColors.bubbleText,
                codeBg = OnyxColors.bubbleText.copy(alpha = 0.13f),
                spoilerBg = OnyxColors.bubbleTextFaint,
                annotateSelfMention = true
            )
        }
        val mentions = annotated.getStringAnnotations(TextFormat.SELF_MENTION_TAG, 0, annotated.length)
        assertEquals(1, mentions.size)
        assertEquals("@AVA6 T096 🔋", annotated.text.substring(mentions[0].start, mentions[0].end))
        // No raw opaque SpanStyle background on the annotated self-mention span
        assertTrue(annotated.spanStyles.none { it.item.background != Color.Unspecified })
        // Onyx bubbleAccentSubtle must be translucent bubbleAccent, not dark bg-mixed accentSubtle
        assertTrue(OnyxColors.bubbleAccentSubtle.alpha in 0.14f..0.18f)
        assertEquals(OnyxColors.bubbleAccent.red, OnyxColors.bubbleAccentSubtle.red, 0.001f)
        assertEquals(OnyxColors.bubbleAccent.green, OnyxColors.bubbleAccentSubtle.green, 0.001f)
        assertEquals(OnyxColors.bubbleAccent.blue, OnyxColors.bubbleAccentSubtle.blue, 0.001f)
    }
}
