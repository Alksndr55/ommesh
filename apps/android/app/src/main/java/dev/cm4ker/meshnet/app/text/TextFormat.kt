package dev.cm4ker.meshnet.app.text

import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.location.PlaceFormat
import dev.cm4ker.meshnet.app.ui.components.MathFormulaParser
import dev.cm4ker.meshnet.core.domainFormatParseJson
import dev.cm4ker.meshnet.core.domainFormatPlainText
import dev.cm4ker.meshnet.core.domainFormatToggleJson
import org.json.JSONArray
import org.json.JSONObject

/**
 * Thin Compose renderer over Rust `meshcore-domain::format` (`domain_ffi.rs`).
 * Supports `**bold**`, `__italic__`, `~~strike~~`, `` `code` ``, ```block```, `||spoiler||`,
 * `$$math$$`, `@[mentions]`, `geo:lat,lon` inline places, and `http(s)://` + bare `www.` URLs.
 */

enum class FormatKind { BOLD, ITALIC, STRIKE, CODE, BLOCK, SPOILER, MATH }

sealed interface FormatNode {
    data class Text(val text: String) : FormatNode
    data class Styled(val kind: FormatKind, val children: List<FormatNode>) : FormatNode
}

data class WebLink(val text: String, val href: String)

enum class ComposerFormatChoice(val id: String, val marker: String) {
    BOLD("bold", "**"),
    ITALIC("italic", "__"),
    STRIKE("strike", "~~"),
    CODE("code", "`"),
    SPOILER("spoiler", "||"),
    MATH("math", "$$")
}

data class FormatToggleResult(val text: String, val start: Int, val end: Int)

sealed interface BodySegment {
    data class Inline(val nodes: List<FormatNode>, val spoilerOffset: Int) : BodySegment
    data class CodeBlock(val code: String) : BodySegment
    data class MathBlock(val tex: String, val display: Boolean) : BodySegment
}

object TextFormat {
    const val HIDDEN = "▒▒▒"
    const val LINK_MARK_PREFIX = "linkmark:"

    private val ANY_MARK = Regex("\\*\\*|__|~~|\\|\\||`|\\$\\$")
    private val LINK_RE = Regex("(?:https?://|www\\.)[^\\s<>\"«»]+", RegexOption.IGNORE_CASE)
    private val MENTION_OR_LINK_RE = Regex(
        "(@\\[([^\\]\\n]{1,32})\\])|((?:https?://|www\\.)[^\\s<>\"«»]+)",
        RegexOption.IGNORE_CASE
    )
    private val TRAILING_PUNCT = setOf('.', ',', ';', ':', '!', '?', '\'', '…')
    private val BRACKET_PAIRS = mapOf(')' to '(', ']' to '[', '}' to '{')
    private val SCHEME_RE = Regex("^https?://", RegexOption.IGNORE_CASE)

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
                'w', 'W' -> {
                    if (i + 4 < n && text.regionMatches(i, "www.", 0, 4, ignoreCase = true)) return true
                }
                'g', 'G' -> {
                    if (i + 4 < n && text.regionMatches(i, "geo:", 0, 4, ignoreCase = true)) return true
                }
            }
            i++
        }
        return false
    }

    /**
     * Exact 1-to-1 port of `linkOf` in `apps/web/src/lib/webLinks.ts`:
     * strips trailing sentence punctuation and unbalanced closing brackets, preserves
     * balanced brackets (e.g. Wikipedia URLs), and adds `https://` for bare `www.` addresses.
     */
    fun linkOf(match: String): WebLink? {
        var clean = match
        while (clean.isNotEmpty()) {
            val last = clean[clean.length - 1]
            val open = BRACKET_PAIRS[last]
            val drop = last in TRAILING_PUNCT ||
                (open != null && clean.count { it == open } < clean.count { it == last })
            if (drop) clean = clean.substring(0, clean.length - 1) else break
        }
        val hasScheme = SCHEME_RE.containsMatchIn(clean)
        val minLen = if (hasScheme) clean.indexOf("//") + 2 else 4
        if (clean.length <= minLen) return null
        val href = if (hasScheme) clean else "https://$clean"
        return WebLink(text = clean, href = href)
    }

    /** Extracts every distinct valid web link (`http://`, `https://`, `www.`) in order, with no 3-URL cap. */
    fun extractWebLinks(text: String): List<WebLink> {
        if (!text.contains("http", ignoreCase = true) && !text.contains("www.", ignoreCase = true)) {
            return emptyList()
        }
        val seen = LinkedHashSet<String>()
        val out = ArrayList<WebLink>()
        for (m in LINK_RE.findAll(text)) {
            val link = linkOf(m.value) ?: continue
            if (seen.add(link.href)) out.add(link)
        }
        return out
    }

    /** Extracts allowed public preview URLs (including bare `www.`) without any artificial cap. */
    fun extractPreviewUrls(text: String): List<String> {
        val links = extractWebLinks(text)
        if (links.isEmpty()) return emptyList()
        return links.mapNotNull { l -> l.href.takeIf { LinkPreviewStore.linkAllowed(it) } }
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

    private fun rawInnerText(nodes: List<FormatNode>): String = buildString {
        for (n in nodes) {
            when (n) {
                is FormatNode.Text -> append(n.text)
                is FormatNode.Styled -> append(rawInnerText(n.children))
            }
        }
    }

    private fun countSpoilers(nodes: List<FormatNode>): Int {
        var count = 0
        for (n in nodes) {
            if (n is FormatNode.Styled) {
                if (n.kind == FormatKind.SPOILER) count++
                count += countSpoilers(n.children)
            }
        }
        return count
    }

    /** Convenience overload parsing [text] before checking block layout requirements. */
    fun needsBlockLayout(text: String): Boolean = needsBlockLayout(parse(text))

    /** True if [nodes] contains any `BLOCK` or structural/display `MATH` node requiring block-level composition. */
    fun needsBlockLayout(nodes: List<FormatNode>): Boolean {
        for (i in nodes.indices) {
            val n = nodes[i]
            if (n is FormatNode.Styled) {
                if (n.kind == FormatKind.BLOCK) return true
                if (n.kind == FormatKind.MATH) {
                    val tex = rawInnerText(n.children)
                    val parsed = MathFormulaParser.parse(tex)
                    if (isOwnLineMath(nodes, i) || (parsed != null && MathFormulaParser.hasStructuralNodes(parsed))) {
                        return true
                    }
                }
            }
        }
        return false
    }

    private fun isOwnLineMath(nodes: List<FormatNode>, idx: Int): Boolean {
        val node = nodes.getOrNull(idx) as? FormatNode.Styled ?: return false
        if (node.kind != FormatKind.MATH) return false
        val before = nodes.getOrNull(idx - 1)
        val after = nodes.getOrNull(idx + 1)
        val okBefore = before == null || (before is FormatNode.Text && before.text.endsWith("\n"))
        val okAfter = after == null || (after is FormatNode.Text && after.text.startsWith("\n"))
        return okBefore && okAfter
    }

    private fun isOwnLineNode(nodes: List<FormatNode>, idx: Int): Boolean {
        val node = nodes.getOrNull(idx) as? FormatNode.Styled ?: return false
        return node.kind == FormatKind.BLOCK || isOwnLineMath(nodes, idx)
    }

    /** Convenience overload parsing [text] into ordered body segments. */
    fun splitBodySegments(text: String): List<BodySegment> = splitBodySegments(parse(text))

    /**
     * Splits a parsed [FormatNode] tree into ordered inline paragraphs, monospace code blocks,
     * and visual math formula blocks — stripping surrounding line breaks around own-line blocks
     * just like `ChatView.tsx#richText`.
     */
    fun splitBodySegments(nodes: List<FormatNode>): List<BodySegment> {
        val out = ArrayList<BodySegment>()
        val inlineBuf = ArrayList<FormatNode>()
        var spoilerOffset = 0
        var bufSpoilerStart = 0

        fun flushInline() {
            if (inlineBuf.isEmpty()) return
            // Drop purely empty text-only runs
            val hasVisible = inlineBuf.any { it !is FormatNode.Text || it.text.isNotEmpty() }
            if (hasVisible) {
                out.add(BodySegment.Inline(inlineBuf.toList(), bufSpoilerStart))
            }
            inlineBuf.clear()
            bufSpoilerStart = spoilerOffset
        }

        for (i in nodes.indices) {
            val node = nodes[i]
            when {
                node is FormatNode.Text -> {
                    var t = node.text
                    if (isOwnLineNode(nodes, i - 1) && t.startsWith("\n")) t = t.substring(1)
                    if (isOwnLineNode(nodes, i + 1) && t.endsWith("\n")) t = t.substring(0, t.length - 1)
                    if (t.isNotEmpty()) inlineBuf.add(FormatNode.Text(t))
                }
                node is FormatNode.Styled && node.kind == FormatKind.BLOCK -> {
                    flushInline()
                    val code = rawInnerText(node.children).removePrefix("\n").removeSuffix("\n")
                    out.add(BodySegment.CodeBlock(code))
                }
                node is FormatNode.Styled && node.kind == FormatKind.MATH -> {
                    val tex = rawInnerText(node.children)
                    val display = isOwnLineMath(nodes, i)
                    val parsed = MathFormulaParser.parse(tex)
                    val structural = parsed != null && MathFormulaParser.hasStructuralNodes(parsed)
                    if (display || structural) {
                        flushInline()
                        out.add(BodySegment.MathBlock(tex = tex, display = display))
                    } else {
                        inlineBuf.add(node)
                    }
                }
                else -> {
                    inlineBuf.add(node)
                    if (node is FormatNode.Styled) {
                        if (node.kind == FormatKind.SPOILER) spoilerOffset++
                        spoilerOffset += countSpoilers(node.children)
                    }
                }
            }
        }
        flushInline()
        return out
    }

    /**
     * Toggles formatting markers (`**`, `__`, `~~`, `` ` ``, `||`, `$$`) around `[start, end)`
     * for the Composer selection formatting toolbar.
     */
    fun toggleSelectionFormat(
        text: String,
        start: Int,
        end: Int,
        choice: ComposerFormatChoice
    ): FormatToggleResult? {
        val lo = minOf(start, end).coerceIn(0, text.length)
        val hi = maxOf(start, end).coerceIn(0, text.length)
        if (lo == hi) return null

        if (choice != ComposerFormatChoice.MATH) {
            val raw = domainFormatToggleJson(text, lo.toUInt(), hi.toUInt(), choice.id) ?: return null
            return runCatching {
                val o = JSONObject(raw)
                FormatToggleResult(
                    text = o.getString("text"),
                    start = o.getInt("start"),
                    end = o.getInt("end")
                )
            }.getOrNull()
        }

        // Pure toggle for `$$...$$` matching Rust `toggle_format_utf16` behavior
        var a = lo
        var b = hi
        while (a < b && text[a].isWhitespace()) a++
        while (b > a && text[b - 1].isWhitespace()) b--
        if (a == b) return null
        val m = choice.marker
        val mLen = m.length
        // Case 1: markers immediately outside [a, b)
        if (a >= mLen && b + mLen <= text.length &&
            text.substring(a - mLen, a) == m &&
            text.substring(b, b + mLen) == m
        ) {
            val next = text.substring(0, a - mLen) + text.substring(a, b) + text.substring(b + mLen)
            return FormatToggleResult(next, a - mLen, b - mLen)
        }
        // Case 2: markers at the edges inside [a, b)
        if (b - a > mLen * 2 &&
            text.substring(a, a + mLen) == m &&
            text.substring(b - mLen, b) == m
        ) {
            val inner = text.substring(a + mLen, b - mLen)
            val next = text.substring(0, a) + inner + text.substring(b)
            return FormatToggleResult(next, a, a + inner.length)
        }
        // Otherwise wrap [a, b)
        val next = text.substring(0, a) + m + text.substring(a, b) + m + text.substring(b)
        return FormatToggleResult(next, a + mLen, b + mLen)
    }

    /** True if the trimmed selection `[start, end)` is wrapped in [choice]'s markers. */
    fun isSelectionFormatted(
        text: String,
        start: Int,
        end: Int,
        choice: ComposerFormatChoice
    ): Boolean {
        var a = minOf(start, end).coerceIn(0, text.length)
        var b = maxOf(start, end).coerceIn(0, text.length)
        while (a < b && text[a].isWhitespace()) a++
        while (b > a && text[b - 1].isWhitespace()) b--
        if (a == b) return false
        val m = choice.marker
        val mLen = m.length
        val outside = a >= mLen && b + mLen <= text.length &&
            text.substring(a - mLen, a) == m &&
            text.substring(b, b + mLen) == m
        val inside = b - a > mLen * 2 &&
            text.substring(a, a + mLen) == m &&
            text.substring(b - mLen, b) == m
        return outside || inside
    }

    /** String-annotation tag marking self-mentions so Compose bubbles can draw a rounded pill behind them. */
    const val SELF_MENTION_TAG = "self_mention"

    /** Appends formatted body (bold/italic/strike/code/block/spoiler/math + @mentions + geo: + URLs) into an AnnotatedString.Builder. */
    fun appendFormatted(
        builder: AnnotatedString.Builder,
        text: String,
        selfName: String? = null,
        accentColor: Color,
        accentSubtle: Color = Color.Unspecified,
        textColor: Color,
        codeBg: Color,
        spoilerBg: Color,
        spoilerRevealed: Boolean = false,
        onRevealSpoiler: () -> Unit = {},
        revealedSpoilers: Set<Int> = emptySet(),
        onRevealSpoilerIndex: ((Int) -> Unit)? = null,
        onOpenPlaceMark: ((String) -> Unit)? = null,
        highlightQuery: String? = null,
        highlightBg: Color = Color.Unspecified,
        inlineLinkMarkUrls: Set<String> = emptySet(),
        baseFontSize: TextUnit = 14.sp,
        annotateSelfMention: Boolean = false
    ) {
        appendNodes(
            builder = builder,
            nodes = parse(text),
            spoilerOffset = 0,
            selfName = selfName,
            accentColor = accentColor,
            accentSubtle = accentSubtle,
            textColor = textColor,
            codeBg = codeBg,
            spoilerBg = spoilerBg,
            spoilerRevealed = spoilerRevealed,
            onRevealSpoiler = onRevealSpoiler,
            revealedSpoilers = revealedSpoilers,
            onRevealSpoilerIndex = onRevealSpoilerIndex,
            onOpenPlaceMark = onOpenPlaceMark,
            highlightQuery = highlightQuery,
            highlightBg = highlightBg,
            inlineLinkMarkUrls = inlineLinkMarkUrls,
            baseFontSize = baseFontSize,
            annotateSelfMention = annotateSelfMention
        )
    }

    /** Appends a pre-parsed slice of [FormatNode]s (used by block-segmented message rendering). */
    fun appendNodes(
        builder: AnnotatedString.Builder,
        nodes: List<FormatNode>,
        spoilerOffset: Int = 0,
        selfName: String?,
        accentColor: Color,
        accentSubtle: Color,
        textColor: Color,
        codeBg: Color,
        spoilerBg: Color,
        spoilerRevealed: Boolean = false,
        onRevealSpoiler: () -> Unit = {},
        revealedSpoilers: Set<Int> = emptySet(),
        onRevealSpoilerIndex: ((Int) -> Unit)? = null,
        onOpenPlaceMark: ((String) -> Unit)? = null,
        highlightQuery: String? = null,
        highlightBg: Color = Color.Unspecified,
        inlineLinkMarkUrls: Set<String> = emptySet(),
        baseFontSize: TextUnit = 14.sp,
        annotateSelfMention: Boolean = false
    ) {
        val q = highlightQuery?.trim().orEmpty()
        var nextSpoilerIdx = spoilerOffset

        fun appendHighlighted(s: String, allowHighlight: Boolean) {
            if (!allowHighlight || q.isEmpty() || highlightBg == Color.Unspecified || s.isEmpty()) {
                builder.append(s)
                return
            }
            var pos = 0
            while (pos < s.length) {
                val hit = s.indexOf(q, startIndex = pos, ignoreCase = true)
                if (hit < 0) {
                    builder.append(s.substring(pos))
                    break
                }
                if (hit > pos) builder.append(s.substring(pos, hit))
                builder.pushStyle(SpanStyle(background = highlightBg))
                builder.append(s.substring(hit, hit + q.length))
                builder.pop()
                pos = hit + q.length
            }
        }

        fun emitMentionsAndLinks(raw: String, allowLinks: Boolean, allowHighlight: Boolean) {
            if (!allowLinks && !raw.contains("@[")) {
                appendHighlighted(raw, allowHighlight)
                return
            }
            var last = 0
            for (m in MENTION_OR_LINK_RE.findAll(raw)) {
                if (m.range.first > last) appendHighlighted(raw.substring(last, m.range.first), allowHighlight)
                val mentionName = m.groupValues[2]
                val rawUrl = m.groupValues[3]
                if (mentionName.isNotEmpty()) {
                    val isSelf = !selfName.isNullOrBlank() && mentionName.equals(selfName, ignoreCase = true)
                    val s = builder.length
                    builder.pushStyle(
                        SpanStyle(
                            color = accentColor,
                            fontWeight = FontWeight.Medium,
                            background = if (isSelf && !annotateSelfMention) accentSubtle else Color.Unspecified
                        )
                    )
                    appendHighlighted("@$mentionName", allowHighlight)
                    builder.pop()
                    if (isSelf && annotateSelfMention) {
                        builder.addStringAnnotation(SELF_MENTION_TAG, "", s, builder.length)
                    }
                } else if (rawUrl.isNotEmpty() && allowLinks) {
                    val parsed = linkOf(rawUrl)
                    if (parsed != null) {
                        val trail = rawUrl.substring(parsed.text.length)
                        val s = builder.length
                        appendHighlighted(parsed.text, allowHighlight)
                        val e = builder.length
                        builder.addLink(
                            url = LinkAnnotation.Url(
                                url = parsed.href,
                                styles = TextLinkStyles(
                                    style = SpanStyle(color = accentColor, textDecoration = TextDecoration.Underline)
                                )
                            ),
                            start = s,
                            end = e
                        )
                        if (parsed.href in inlineLinkMarkUrls) {
                            // Word joiner glues inline preview toggle mark onto the same line as the link
                            builder.append('\u2060')
                            builder.appendInlineContent("$LINK_MARK_PREFIX${parsed.href}", " ")
                        }
                        if (trail.isNotEmpty()) appendHighlighted(trail, allowHighlight)
                    } else {
                        appendHighlighted(m.value, allowHighlight)
                    }
                } else {
                    appendHighlighted(m.value, allowHighlight)
                }
                last = m.range.last + 1
            }
            if (last < raw.length) appendHighlighted(raw.substring(last), allowHighlight)
        }

        fun emitPlainWithTokens(raw: String, allowLinks: Boolean, allowHighlight: Boolean) {
            if (!allowLinks || !raw.contains("geo:", ignoreCase = true)) {
                emitMentionsAndLinks(raw, allowLinks, allowHighlight)
                return
            }
            val foundPlaces = PlaceFormat.findPlaces(raw)
            if (foundPlaces.isEmpty()) {
                emitMentionsAndLinks(raw, allowLinks, allowHighlight)
                return
            }
            var pos = 0
            for (fp in foundPlaces) {
                val start = fp.start.coerceIn(pos, raw.length)
                val end = fp.end.coerceIn(start, raw.length)
                if (start > pos) {
                    emitMentionsAndLinks(raw.substring(pos, start), allowLinks = true, allowHighlight = allowHighlight)
                }
                val markRaw = raw.substring(start, end)
                val p = fp.place
                val coordLabel = buildString {
                    append("📍 ")
                    if (p.rough) append("≈ ")
                    append(PlaceFormat.coordsText(p.lat, p.lon, p.rough))
                }
                val s = builder.length
                builder.pushStyle(
                    SpanStyle(
                        color = accentColor,
                        fontWeight = FontWeight.Medium,
                        background = if (annotateSelfMention) Color.Unspecified else accentSubtle
                    )
                )
                builder.append(if (annotateSelfMention) coordLabel else " $coordLabel ")
                builder.pop()
                val e = builder.length
                if (annotateSelfMention && e > s) {
                    builder.addStringAnnotation(SELF_MENTION_TAG, "", s, e)
                }
                if (onOpenPlaceMark != null && e > s) {
                    builder.addLink(
                        clickable = LinkAnnotation.Clickable(
                            tag = "geo",
                            linkInteractionListener = { onOpenPlaceMark(markRaw) }
                        ),
                        start = s,
                        end = e
                    )
                }
                pos = end
            }
            if (pos < raw.length) {
                emitMentionsAndLinks(raw.substring(pos), allowLinks = true, allowHighlight = allowHighlight)
            }
        }

        fun emitList(list: List<FormatNode>, inCode: Boolean, inHiddenSpoiler: Boolean) {
            for (node in list) {
                when (node) {
                    is FormatNode.Text -> emitPlainWithTokens(
                        raw = node.text,
                        allowLinks = !inCode && !inHiddenSpoiler,
                        allowHighlight = !inHiddenSpoiler
                    )
                    is FormatNode.Styled -> {
                        when (node.kind) {
                            FormatKind.BOLD -> {
                                builder.pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                                emitList(node.children, inCode, inHiddenSpoiler)
                                builder.pop()
                            }
                            FormatKind.ITALIC -> {
                                builder.pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                                emitList(node.children, inCode, inHiddenSpoiler)
                                builder.pop()
                            }
                            FormatKind.STRIKE -> {
                                builder.pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                                emitList(node.children, inCode, inHiddenSpoiler)
                                builder.pop()
                            }
                            FormatKind.CODE, FormatKind.BLOCK -> {
                                builder.pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg))
                                emitList(node.children, inCode = true, inHiddenSpoiler = inHiddenSpoiler)
                                builder.pop()
                            }
                            FormatKind.MATH -> {
                                val tex = rawInnerText(node.children)
                                val parsed = MathFormulaParser.parse(tex)
                                if (parsed != null && !MathFormulaParser.hasStructuralNodes(parsed)) {
                                    MathFormulaParser.appendInlineAnnotated(builder, parsed, baseFontSize)
                                } else {
                                    builder.pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg))
                                    appendHighlighted("$$$tex$$", !inHiddenSpoiler)
                                    builder.pop()
                                }
                            }
                            FormatKind.SPOILER -> {
                                val myIdx = nextSpoilerIdx++
                                val start = builder.length
                                val isOpen = spoilerRevealed || myIdx in revealedSpoilers
                                val hidden = !isOpen
                                builder.pushStyle(
                                    SpanStyle(
                                        color = if (hidden) Color.Transparent else textColor,
                                        background = if (hidden) spoilerBg else spoilerBg.copy(alpha = 0.16f)
                                    )
                                )
                                emitList(node.children, inCode, inHiddenSpoiler = hidden)
                                builder.pop()
                                val end = builder.length
                                if (hidden && end > start) {
                                    builder.addLink(
                                        clickable = LinkAnnotation.Clickable(
                                            tag = "spoiler:$myIdx",
                                            linkInteractionListener = {
                                                if (onRevealSpoilerIndex != null) onRevealSpoilerIndex(myIdx)
                                                else onRevealSpoiler()
                                            }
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

        emitList(nodes, inCode = false, inHiddenSpoiler = false)
    }
}
