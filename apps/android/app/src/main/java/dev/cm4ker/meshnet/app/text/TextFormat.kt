package dev.cm4ker.meshnet.app.text

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import dev.cm4ker.meshnet.core.domainFormatParseJson
import dev.cm4ker.meshnet.core.domainFormatPlainText
import org.json.JSONArray
import org.json.JSONObject

/**
 * 1-to-1 port of `apps/web/src/lib/textFormat.ts`:
 * Supports `**bold**`, `__italic__`, `~~strike~~`, `` `code` ``, ```block```, `||spoiler||`,
 * `$$math$$`, `@[mentions]`, and `https://...` URLs.
 */

enum class FormatKind { BOLD, ITALIC, STRIKE, CODE, BLOCK, SPOILER, MATH }

sealed interface FormatNode {
    data class Text(val text: String) : FormatNode
    data class Styled(val kind: FormatKind, val children: List<FormatNode>) : FormatNode
}

object TextFormat {
    const val HIDDEN = "▒▒▒"

    private val MARKS = listOf(
        "```" to FormatKind.BLOCK,
        "`" to FormatKind.CODE,
        "**" to FormatKind.BOLD,
        "__" to FormatKind.ITALIC,
        "~~" to FormatKind.STRIKE,
        "||" to FormatKind.SPOILER,
        "$$" to FormatKind.MATH
    )
    private val LITERAL = setOf(FormatKind.CODE, FormatKind.BLOCK, FormatKind.MATH)
    private val LOOSE = setOf(FormatKind.BLOCK, FormatKind.MATH)
    private val ANY_MARK = Regex("\\*\\*|__|~~|\\|\\||`|\\$\\$")
    private val GUARDED = Regex("@\\[[^\\]\\n]{1,32}\\]|https?://\\S+|geo:-?\\d{1,3}(?:\\.\\d+)?,-?\\d{1,3}(?:\\.\\d+)?(?:;[A-Za-z-]+=[^;\\s]*)*", RegexOption.IGNORE_CASE)
    private val INLINE_TOKEN = Regex("(@\\[([^\\]\\n]{1,32})\\])|(https?://[^\\s<>\"'\\])]+)", RegexOption.IGNORE_CASE)

    fun hasFormattingOrTokens(text: String): Boolean {
        val n = text.length
        var i = 0
        while (i < n) {
            when (val ch = text[i]) {
                '`' -> return true
                '*', '_', '~', '|', '$' -> {
                    if (i + 1 < n && text[i + 1] == ch) return true
                }
                '@' -> {
                    if (i + 1 < n && text[i + 1] == '[') return true
                }
                'h', 'H' -> {
                    if (i + 6 < n &&
                        (text.regionMatches(i, "http://", 0, 7, ignoreCase = true) ||
                            text.regionMatches(i, "https://", 0, 8, ignoreCase = true))
                    ) return true
                }
            }
            i++
        }
        return false
    }

    private fun protectedRanges(text: String): List<IntRange> =
        GUARDED.findAll(text).map { it.range }.toList()

    private data class Span(val start: Int, val inner: Int, val close: Int, val end: Int, val kind: FormatKind)

    private fun firstSpan(text: String, from: Int, to: Int, guarded: List<IntRange>): Span? {
        fun clear(at: Int, len: Int): Boolean = guarded.none { it.first < at + len && at <= it.last }
        fun inRun(kind: FormatKind, at: Int, n: Int): Boolean =
            (kind == FormatKind.CODE && ((at > 0 && text[at - 1] == '`') || (at + 1 < text.length && text[at + 1] == '`'))) ||
                (kind == FormatKind.MATH && ((at > 0 && text[at - 1] == '$') || (at + n < text.length && text[at + n] == '$')))

        var best: Span? = null
        for ((mark, kind) in MARKS) {
            val n = mark.length
            var i = text.indexOf(mark, from)
            while (i != -1 && i + n <= to && (best == null || i < best.start)) {
                if (!inRun(kind, i, n) && clear(i, n)) {
                    val inner = i + n
                    val openOk = kind in LOOSE || (inner < text.length && !text[inner].isWhitespace())
                    if (openOk) {
                        var close = -1
                        var j = text.indexOf(mark, inner + 1)
                        while (j != -1 && j + n <= to) {
                            if (!inRun(kind, j, n) && clear(j, n)) {
                                val closeOk = kind in LOOSE || !text[j - 1].isWhitespace()
                                if (closeOk) {
                                    close = j
                                    break
                                }
                            }
                            j = text.indexOf(mark, j + 1)
                        }
                        if (close != -1) {
                            val slice = text.substring(inner, close)
                            val valid = when {
                                kind == FormatKind.CODE && slice.contains('\n') -> false
                                kind in LOOSE && slice.isBlank() -> false
                                else -> true
                            }
                            if (valid) {
                                best = Span(i, inner, close, close + n, kind)
                                break
                            }
                        }
                    }
                }
                i = text.indexOf(mark, i + 1)
            }
        }
        return best
    }

    private fun parseRange(text: String, from: Int, to: Int, guarded: List<IntRange>): List<FormatNode> {
        val out = ArrayList<FormatNode>()
        var at = from
        while (at < to) {
            val span = firstSpan(text, at, to, guarded)
            if (span == null) {
                out.add(FormatNode.Text(text.substring(at, to)))
                break
            }
            if (span.start > at) out.add(FormatNode.Text(text.substring(at, span.start)))
            val children = if (span.kind in LITERAL) {
                listOf(FormatNode.Text(text.substring(span.inner, span.close)))
            } else {
                parseRange(text, span.inner, span.close, guarded)
            }
            out.add(FormatNode.Styled(span.kind, children))
            at = span.end
        }
        return out
    }

    private fun decodeNodesJson(arr: JSONArray): List<FormatNode> {
        val out = ArrayList<FormatNode>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            when (o.optString("kind")) {
                "text" -> out.add(FormatNode.Text(o.optString("text", "")))
                "bold" -> out.add(FormatNode.Styled(FormatKind.BOLD, decodeNodesJson(o.optJSONArray("children") ?: JSONArray())))
                "italic" -> out.add(FormatNode.Styled(FormatKind.ITALIC, decodeNodesJson(o.optJSONArray("children") ?: JSONArray())))
                "strike" -> out.add(FormatNode.Styled(FormatKind.STRIKE, decodeNodesJson(o.optJSONArray("children") ?: JSONArray())))
                "code" -> out.add(FormatNode.Styled(FormatKind.CODE, decodeNodesJson(o.optJSONArray("children") ?: JSONArray())))
                "block" -> out.add(FormatNode.Styled(FormatKind.BLOCK, decodeNodesJson(o.optJSONArray("children") ?: JSONArray())))
                "spoiler" -> out.add(FormatNode.Styled(FormatKind.SPOILER, decodeNodesJson(o.optJSONArray("children") ?: JSONArray())))
                "math" -> out.add(FormatNode.Styled(FormatKind.MATH, decodeNodesJson(o.optJSONArray("children") ?: JSONArray())))
            }
        }
        return out
    }

    fun parse(text: String): List<FormatNode> {
        if (!ANY_MARK.containsMatchIn(text)) return listOf(FormatNode.Text(text))
        return try {
            decodeNodesJson(JSONArray(domainFormatParseJson(text)))
        } catch (_: UnsatisfiedLinkError) {
            parseRange(text, 0, text.length, protectedRanges(text))
        } catch (_: NoClassDefFoundError) {
            parseRange(text, 0, text.length, protectedRanges(text))
        }
    }

    private fun plainOf(nodes: List<FormatNode>): String = buildString {
        for (node in nodes) {
            when (node) {
                is FormatNode.Text -> append(node.text)
                is FormatNode.Styled -> when (node.kind) {
                    FormatKind.SPOILER -> append(HIDDEN)
                    FormatKind.MATH -> append(plainOf(node.children).trim())
                    FormatKind.BLOCK -> append(plainOf(node.children).removePrefix("\n").removeSuffix("\n"))
                    else -> append(plainOf(node.children))
                }
            }
        }
    }

    fun plainText(text: String): String {
        if (!ANY_MARK.containsMatchIn(text)) return text
        return try {
            domainFormatPlainText(text)
        } catch (_: UnsatisfiedLinkError) {
            plainOf(parse(text))
        } catch (_: NoClassDefFoundError) {
            plainOf(parse(text))
        }
    }

    /** Appends formatted body (bold/italic/strike/code/block/spoiler/math + @mentions + URLs) into an AnnotatedString.Builder. */
    fun appendFormatted(
        builder: AnnotatedString.Builder,
        text: String,
        selfName: String?,
        accentColor: Color,
        accentSubtle: Color,
        textColor: Color,
        codeBg: Color,
        spoilerBg: Color,
        spoilerRevealed: Boolean,
        onRevealSpoiler: () -> Unit
    ) {
        fun emitPlainWithTokens(raw: String, allowLinks: Boolean) {
            if (!allowLinks && !raw.contains("@[")) {
                builder.append(raw)
                return
            }
            var last = 0
            for (m in INLINE_TOKEN.findAll(raw)) {
                if (m.range.first > last) builder.append(raw.substring(last, m.range.first))
                val mentionName = m.groupValues[2]
                val url = m.groupValues[3]
                if (mentionName.isNotEmpty()) {
                    val isSelf = !selfName.isNullOrBlank() && mentionName.equals(selfName, ignoreCase = true)
                    builder.pushStyle(
                        SpanStyle(
                            color = accentColor,
                            fontWeight = FontWeight.Medium,
                            background = if (isSelf) accentSubtle else Color.Unspecified
                        )
                    )
                    builder.append("@$mentionName")
                    builder.pop()
                } else if (url.isNotEmpty() && allowLinks) {
                    val clean = url.trimEnd('.', ',', ';', ':', '!', '?', ')')
                    val trail = url.substring(clean.length)
                    val s = builder.length
                    builder.append(clean)
                    builder.addLink(
                        url = LinkAnnotation.Url(
                            url = clean,
                            styles = TextLinkStyles(
                                style = SpanStyle(color = accentColor, textDecoration = TextDecoration.Underline)
                            )
                        ),
                        start = s,
                        end = s + clean.length
                    )
                    if (trail.isNotEmpty()) builder.append(trail)
                } else {
                    builder.append(m.value)
                }
                last = m.range.last + 1
            }
            if (last < raw.length) builder.append(raw.substring(last))
        }

        fun emitNodes(nodes: List<FormatNode>, inCode: Boolean, inHiddenSpoiler: Boolean) {
            for (node in nodes) {
                when (node) {
                    is FormatNode.Text -> emitPlainWithTokens(node.text, allowLinks = !inCode && !inHiddenSpoiler)
                    is FormatNode.Styled -> {
                        when (node.kind) {
                            FormatKind.BOLD -> {
                                builder.pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                                emitNodes(node.children, inCode, inHiddenSpoiler)
                                builder.pop()
                            }
                            FormatKind.ITALIC -> {
                                builder.pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                                emitNodes(node.children, inCode, inHiddenSpoiler)
                                builder.pop()
                            }
                            FormatKind.STRIKE -> {
                                builder.pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                                emitNodes(node.children, inCode, inHiddenSpoiler)
                                builder.pop()
                            }
                            FormatKind.CODE, FormatKind.BLOCK, FormatKind.MATH -> {
                                builder.pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg))
                                emitNodes(node.children, inCode = true, inHiddenSpoiler = inHiddenSpoiler)
                                builder.pop()
                            }
                            FormatKind.SPOILER -> {
                                val start = builder.length
                                val hidden = !spoilerRevealed
                                builder.pushStyle(
                                    SpanStyle(
                                        color = if (hidden) Color.Transparent else textColor,
                                        background = if (hidden) spoilerBg else spoilerBg.copy(alpha = 0.16f)
                                    )
                                )
                                emitNodes(node.children, inCode, inHiddenSpoiler = hidden)
                                builder.pop()
                                val end = builder.length
                                if (hidden && end > start) {
                                    builder.addLink(
                                        clickable = LinkAnnotation.Clickable(
                                            tag = "spoiler",
                                            linkInteractionListener = { onRevealSpoiler() }
                                        ),
                                        start = start,
                                        end = end
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        emitNodes(parse(text), inCode = false, inHiddenSpoiler = false)
    }
}
