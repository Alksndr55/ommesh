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

/**
 * Thin Compose renderer over Rust `meshcore-domain::format` (`domain_ffi.rs`).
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

    private val ANY_MARK = Regex("\\*\\*|__|~~|\\|\\||`|\\$\\$")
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
        return decodeNodesJson(JSONArray(domainFormatParseJson(text)))
    }

    fun plainText(text: String): String {
        if (!ANY_MARK.containsMatchIn(text)) return text
        return domainFormatPlainText(text)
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
