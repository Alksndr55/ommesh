package dev.cm4ker.meshnet.app.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Pure-Kotlin / Pure-Compose LaTeX math AST parser and 120fps renderer for `$$...$$` formulas.
 * Supports fractions (`\frac`), roots (`\sqrt`), superscripts/subscripts (`^`, `_`),
 * big operators (`\sum`, `\int`, `\prod`, `\lim`), Greek letters (`\alpha..\Omega`),
 * common math operators/relations, text styles (`\text`, `\mathrm`, `\mathbf`, `\mathbb`),
 * accents (`\hat`, `\bar`, `\overline`, `\vec`, `\tilde`, `\dot`), delimited groups
 * (`\left(...\right)`), and basic matrices (`pmatrix`, `bmatrix`, `vmatrix`, `matrix`).
 * Returns `null` on invalid LaTeX so callers fall back cleanly to raw `$$tex$$`.
 */
sealed interface MathNode {
    data class Row(val items: List<MathNode>) : MathNode
    data class Text(
        val text: String,
        val italic: Boolean = false,
        val bold: Boolean = false,
        val isOperator: Boolean = false,
        val isBigOp: Boolean = false
    ) : MathNode
    data class Frac(val num: MathNode, val den: MathNode) : MathNode
    data class Sqrt(val radicand: MathNode, val index: MathNode? = null) : MathNode
    data class Script(val base: MathNode, val sup: MathNode? = null, val sub: MathNode? = null) : MathNode
    data class Delimited(val left: String, val inner: MathNode, val right: String) : MathNode
    data class Accent(val kind: String, val inner: MathNode) : MathNode
    data class Matrix(val left: String, val right: String, val rows: List<List<MathNode>>) : MathNode
}

object MathFormulaParser {
    private val GREEK_LOWER = mapOf(
        "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ",
        "epsilon" to "ϵ", "varepsilon" to "ε", "zeta" to "ζ", "eta" to "η",
        "theta" to "θ", "vartheta" to "ϑ", "iota" to "ι", "kappa" to "κ",
        "lambda" to "λ", "mu" to "μ", "nu" to "ν", "xi" to "ξ",
        "omicron" to "ο", "pi" to "π", "varpi" to "ϖ", "rho" to "ρ",
        "varrho" to "ϱ", "sigma" to "σ", "varsigma" to "ς", "tau" to "τ",
        "upsilon" to "υ", "phi" to "ϕ", "varphi" to "φ", "chi" to "χ",
        "psi" to "ψ", "omega" to "ω"
    )

    private val GREEK_UPPER = mapOf(
        "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ",
        "Xi" to "Ξ", "Pi" to "Π", "Sigma" to "Σ", "Upsilon" to "Υ",
        "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω"
    )

    private val BIG_OPS = mapOf(
        "sum" to "∑", "prod" to "∏", "coprod" to "∐",
        "int" to "∫", "iint" to "∬", "iiint" to "∭", "oint" to "∮",
        "bigcup" to "⋃", "bigcap" to "⋂", "bigoplus" to "⨁", "bigotimes" to "⨂"
    )

    private val NAMED_FUNCS = setOf(
        "sin", "cos", "tan", "cot", "sec", "csc",
        "arcsin", "arccos", "arctan", "sinh", "cosh", "tanh", "coth",
        "log", "ln", "lg", "exp", "lim", "limsup", "liminf",
        "sup", "inf", "max", "min", "arg", "deg", "det", "dim",
        "gcd", "hom", "ker", "Pr", "mod", "bmod", "pmod"
    )

    private val OPERATORS = mapOf(
        "pm" to "±", "mp" to "∓", "times" to "×", "cdot" to "·", "div" to "÷",
        "ast" to "∗", "star" to "⋆", "circ" to "∘", "bullet" to "•",
        "le" to "≤", "leq" to "≤", "ge" to "≥", "geq" to "≥",
        "ne" to "≠", "neq" to "≠", "approx" to "≈", "equiv" to "≡",
        "sim" to "∼", "simeq" to "≃", "cong" to "≅", "propto" to "∝",
        "ll" to "≪", "gg" to "≫", "doteq" to "≐", "asymp" to "≍",
        "in" to "∈", "notin" to "∉", "ni" to "∋",
        "subset" to "⊂", "supset" to "⊃", "subseteq" to "⊆", "supseteq" to "⊇",
        "cup" to "∪", "cap" to "∩", "setminus" to "∖",
        "land" to "∧", "wedge" to "∧", "lor" to "∨", "vee" to "∨",
        "to" to "→", "rightarrow" to "→", "leftarrow" to "←", "leftrightarrow" to "↔",
        "Rightarrow" to "⇒", "Leftarrow" to "⇐", "Leftrightarrow" to "⇔",
        "implies" to "⇒", "iff" to "⇔", "mapsto" to "↦",
        "uparrow" to "↑", "downarrow" to "↓", "oplus" to "⊕", "otimes" to "⊗",
        "perp" to "⊥", "parallel" to "∥", "mid" to "∣"
    )

    private val SYMBOLS = mapOf(
        "infty" to "∞", "partial" to "∂", "nabla" to "∇",
        "forall" to "∀", "exists" to "∃", "neg" to "¬", "lnot" to "¬",
        "emptyset" to "∅", "varnothing" to "∅",
        "ldots" to "…", "dots" to "…", "cdots" to "⋯", "vdots" to "⋮", "ddots" to "⋱",
        "angle" to "∠", "degree" to "°", "triangle" to "△", "square" to "□",
        "therefore" to "∴", "because" to "∵", "aleph" to "ℵ", "hbar" to "ℏ",
        "ell" to "ℓ", "Re" to "ℜ", "Im" to "ℑ", "wp" to "℘", "prime" to "′",
        "langle" to "⟨", "rangle" to "⟩", "lceil" to "⌈", "rceil" to "⌉",
        "lfloor" to "⌊", "rfloor" to "⌋", "vert" to "|", "Vert" to "‖",
        "|" to "‖", "{" to "{", "}" to "}", "%" to "%", "_" to "_", "&" to "&", "#" to "#", "$" to "$",
        "," to "\u2009", ";" to "\u2005", ":" to "\u2005", "!" to "", " " to " ",
        "quad" to "  ", "qquad" to "    "
    )

    private val BLACKBOARD = mapOf(
        'R' to "ℝ", 'N' to "ℕ", 'Z' to "ℤ", 'Q' to "ℚ", 'C' to "ℂ",
        'H' to "ℍ", 'P' to "ℙ", 'E' to "𝔼", 'F' to "𝔽", 'K' to "𝕂"
    )

    private val ACCENTS = setOf("bar", "overline", "hat", "widehat", "vec", "tilde", "widetilde", "dot", "ddot")

    /**
     * Parses a LaTeX math string into a [MathNode] AST, or returns `null` on syntax error
     * (unmatched braces, missing `\frac` arguments, empty input, unclosed `\left`, etc.).
     */
    fun parse(tex: String): MathNode? {
        val trimmed = tex.trim()
        if (trimmed.isEmpty()) return null
        val p = Parser(trimmed)
        val node = p.parseSequence(stopAt = null) ?: return null
        p.skipWhitespace()
        if (!p.isEof) return null
        return node
    }

    /** True if [node] needs custom Compose layout (fractions, roots, accents, matrices, big-op limits, nested scripts). */
    fun hasStructuralNodes(node: MathNode): Boolean = when (node) {
        is MathNode.Text -> false
        is MathNode.Frac, is MathNode.Sqrt, is MathNode.Accent, is MathNode.Matrix -> true
        is MathNode.Delimited -> hasStructuralNodes(node.inner)
        is MathNode.Row -> node.items.any(::hasStructuralNodes)
        is MathNode.Script -> {
            val baseIsBigOp = node.base is MathNode.Text && node.base.isBigOp
            val bothScripts = node.sup != null && node.sub != null
            baseIsBigOp || bothScripts ||
                hasStructuralNodes(node.base) ||
                (node.sup != null && (node.sup is MathNode.Script || hasStructuralNodes(node.sup))) ||
                (node.sub != null && (node.sub is MathNode.Script || hasStructuralNodes(node.sub)))
        }
    }

    /**
     * Appends a non-structural inline [MathNode] directly into an [AnnotatedString.Builder]
     * using italic serif variables, superscripts/subscripts via [BaselineShift], and Greek/math Unicode.
     */
    fun appendInlineAnnotated(
        builder: AnnotatedString.Builder,
        node: MathNode,
        baseFontSize: TextUnit
    ) {
        when (node) {
            is MathNode.Row -> {
                for (child in node.items) appendInlineAnnotated(builder, child, baseFontSize)
            }
            is MathNode.Text -> {
                if (node.isOperator) builder.append("\u2009")
                builder.pushStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Serif,
                        fontStyle = if (node.italic) FontStyle.Italic else FontStyle.Normal,
                        fontWeight = if (node.bold) FontWeight.Bold else FontWeight.Normal
                    )
                )
                builder.append(node.text)
                builder.pop()
                if (node.isOperator) builder.append("\u2009")
            }
            is MathNode.Delimited -> {
                if (node.left.isNotEmpty()) {
                    builder.pushStyle(SpanStyle(fontFamily = FontFamily.Serif))
                    builder.append(node.left)
                    builder.pop()
                }
                appendInlineAnnotated(builder, node.inner, baseFontSize)
                if (node.right.isNotEmpty()) {
                    builder.pushStyle(SpanStyle(fontFamily = FontFamily.Serif))
                    builder.append(node.right)
                    builder.pop()
                }
            }
            is MathNode.Script -> {
                appendInlineAnnotated(builder, node.base, baseFontSize)
                val scriptSize = (baseFontSize.value * 0.72f).sp
                if (node.sup != null) {
                    builder.pushStyle(
                        SpanStyle(
                            fontSize = scriptSize,
                            baselineShift = BaselineShift.Superscript
                        )
                    )
                    appendInlineAnnotated(builder, node.sup, scriptSize)
                    builder.pop()
                }
                if (node.sub != null) {
                    builder.pushStyle(
                        SpanStyle(
                            fontSize = scriptSize,
                            baselineShift = BaselineShift.Subscript
                        )
                    )
                    appendInlineAnnotated(builder, node.sub, scriptSize)
                    builder.pop()
                }
            }
            else -> Unit
        }
    }

    /** Plain readable text representation (used for debugging & unit tests). */
    fun toPlainReadable(node: MathNode): String = when (node) {
        is MathNode.Text -> if (node.isOperator) " ${node.text} " else node.text
        is MathNode.Row -> node.items.joinToString("") { toPlainReadable(it) }
        is MathNode.Frac -> "(${toPlainReadable(node.num)})/(${toPlainReadable(node.den)})"
        is MathNode.Sqrt -> {
            val idx = node.index?.let { "[${toPlainReadable(it)}]" }.orEmpty()
            "√$idx(${toPlainReadable(node.radicand)})"
        }
        is MathNode.Script -> buildString {
            append(toPlainReadable(node.base))
            if (node.sub != null) append("_{${toPlainReadable(node.sub)}}")
            if (node.sup != null) append("^{${toPlainReadable(node.sup)}}")
        }
        is MathNode.Delimited -> "${node.left}${toPlainReadable(node.inner)}${node.right}"
        is MathNode.Accent -> "${node.kind}(${toPlainReadable(node.inner)})"
        is MathNode.Matrix -> "${node.left}${node.rows.joinToString("; ") { r -> r.joinToString(", ") { toPlainReadable(it) } }}${node.right}"
    }

    private class Parser(private val src: String) {
        var pos: Int = 0
        val isEof: Boolean get() = pos >= src.length

        fun skipWhitespace() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        private fun peek(): Char? = if (pos < src.length) src[pos] else null

        private fun matchWord(word: String): Boolean =
            src.startsWith(word, pos)

        fun parseSequence(stopAt: Set<String>?): MathNode? {
            val items = ArrayList<MathNode>()
            while (true) {
                skipWhitespace()
                if (isEof) {
                    if (stopAt != null && "}" in stopAt) return null // unclosed brace
                    break
                }
                val ch = src[pos]
                if (ch == '}') {
                    if (stopAt != null && "}" in stopAt) break
                    return null // stray closing brace
                }
                if (stopAt != null) {
                    if (ch == '&' && "&" in stopAt) break
                    if (matchWord("\\\\") && "\\\\" in stopAt) break
                    if (matchWord("\\right") && "\\right" in stopAt) break
                    if (matchWord("\\end") && "\\end" in stopAt) break
                }
                val atom = parseAtomWithScripts() ?: return null
                items.add(atom)
            }
            return when (items.size) {
                0 -> MathNode.Row(emptyList())
                1 -> items[0]
                else -> MathNode.Row(items)
            }
        }

        private fun parseAtomWithScripts(): MathNode? {
            var base = parseAtom() ?: return null
            var sup: MathNode? = null
            var sub: MathNode? = null
            while (true) {
                skipWhitespace()
                val ch = peek() ?: break
                when (ch) {
                    '^' -> {
                        if (sup != null) return null
                        pos++
                        sup = parseScriptArg() ?: return null
                    }
                    '_' -> {
                        if (sub != null) return null
                        pos++
                        sub = parseScriptArg() ?: return null
                    }
                    '\'' -> {
                        val primes = StringBuilder()
                        while (pos < src.length && src[pos] == '\'') {
                            primes.append('′')
                            pos++
                        }
                        val pNode = MathNode.Text(primes.toString())
                        sup = if (sup == null) pNode else MathNode.Row(listOf(sup, pNode))
                    }
                    else -> break
                }
            }
            if (sup != null || sub != null) {
                base = MathNode.Script(base, sup = sup, sub = sub)
            }
            return base
        }

        private fun parseScriptArg(): MathNode? {
            skipWhitespace()
            if (isEof) return null
            return if (src[pos] == '{') parseBracedGroup() else parseAtom()
        }

        private fun parseBracedGroup(): MathNode? {
            skipWhitespace()
            if (isEof || src[pos] != '{') return null
            pos++ // skip '{'
            val inner = parseSequence(stopAt = setOf("}")) ?: return null
            skipWhitespace()
            if (isEof || src[pos] != '}') return null
            pos++ // skip '}'
            return inner
        }

        private fun parseRawBracedText(): String? {
            skipWhitespace()
            if (isEof || src[pos] != '{') return null
            pos++
            val sb = StringBuilder()
            var depth = 1
            while (pos < src.length && depth > 0) {
                val c = src[pos++]
                when {
                    c == '\\' && pos < src.length -> sb.append(src[pos++])
                    c == '{' -> {
                        depth++
                        sb.append(c)
                    }
                    c == '}' -> {
                        depth--
                        if (depth > 0) sb.append(c)
                    }
                    else -> sb.append(c)
                }
            }
            return if (depth == 0) sb.toString() else null
        }

        private fun parseOptionalBracketArg(): MathNode? {
            skipWhitespace()
            if (isEof || src[pos] != '[') return null
            pos++ // skip '['
            val start = pos
            var depth = 0
            while (pos < src.length) {
                val c = src[pos]
                if (c == '{') depth++
                else if (c == '}') depth--
                else if (c == ']' && depth == 0) break
                pos++
            }
            if (isEof || src[pos] != ']') return null
            val subSrc = src.substring(start, pos)
            pos++ // skip ']'
            return parse(subSrc) ?: MathNode.Text(subSrc)
        }

        private fun parseDelimiter(): String? {
            skipWhitespace()
            if (isEof) return null
            val ch = src[pos]
            if (ch == '.') {
                pos++
                return ""
            }
            if (ch in "()[]|/") {
                pos++
                return ch.toString()
            }
            if (ch == '\\') {
                pos++
                val cmd = readCommandName()
                return when (cmd) {
                    "{", "lbrace" -> "{"
                    "}", "rbrace" -> "}"
                    "|", "Vert" -> "‖"
                    "vert" -> "|"
                    "langle" -> "⟨"
                    "rangle" -> "⟩"
                    "lceil" -> "⌈"
                    "rceil" -> "⌉"
                    "lfloor" -> "⌊"
                    "rfloor" -> "⌋"
                    else -> null
                }
            }
            return null
        }

        private fun readCommandName(): String {
            if (isEof) return ""
            val first = src[pos]
            if (!first.isLetter()) {
                pos++
                return first.toString()
            }
            val start = pos
            while (pos < src.length && src[pos].isLetter()) pos++
            return src.substring(start, pos)
        }

        private fun parseAtom(): MathNode? {
            skipWhitespace()
            if (isEof) return null
            val ch = src[pos]
            return when {
                ch == '{' -> parseBracedGroup()
                ch == '\\' -> {
                    pos++
                    val cmd = readCommandName()
                    if (cmd.isEmpty()) return null
                    parseCommand(cmd)
                }
                ch == '^' || ch == '_' || ch == '}' -> null
                ch.isDigit() -> {
                    val start = pos
                    while (pos < src.length && (src[pos].isDigit() || (src[pos] == '.' && pos + 1 < src.length && src[pos + 1].isDigit()))) {
                        pos++
                    }
                    MathNode.Text(src.substring(start, pos), italic = false)
                }
                ch.isLetter() -> {
                    pos++
                    val isLatin = ch in 'a'..'z' || ch in 'A'..'Z'
                    MathNode.Text(ch.toString(), italic = isLatin)
                }
                ch in setOf('+', '-', '=', '<', '>') -> {
                    pos++
                    val glyph = if (ch == '-') "−" else ch.toString()
                    MathNode.Text(glyph, isOperator = true)
                }
                ch == '*' -> {
                    pos++
                    MathNode.Text("∗", isOperator = true)
                }
                else -> {
                    pos++
                    MathNode.Text(ch.toString(), italic = false)
                }
            }
        }

        private fun parseCommand(cmd: String): MathNode? {
            return when (cmd) {
                "frac", "dfrac", "tfrac", "cfrac" -> {
                    val num = parseScriptArg() ?: return null
                    val den = parseScriptArg() ?: return null
                    MathNode.Frac(num, den)
                }
                "sqrt" -> {
                    val index = parseOptionalBracketArg()
                    val rad = parseScriptArg() ?: return null
                    MathNode.Sqrt(radicand = rad, index = index)
                }
                "text", "textrm", "mathrm", "operatorname", "mbox" -> {
                    val raw = parseRawBracedText() ?: return null
                    MathNode.Text(raw, italic = false)
                }
                "mathbf", "boldsymbol", "textbf" -> {
                    val raw = parseRawBracedText() ?: return null
                    MathNode.Text(raw, italic = false, bold = true)
                }
                "mathit", "textit" -> {
                    val raw = parseRawBracedText() ?: return null
                    MathNode.Text(raw, italic = true)
                }
                "mathbb" -> {
                    val raw = parseRawBracedText() ?: return null
                    val mapped = buildString {
                        for (c in raw) append(BLACKBOARD[c] ?: c)
                    }
                    MathNode.Text(mapped, italic = false)
                }
                "left" -> {
                    val left = parseDelimiter() ?: return null
                    val inner = parseSequence(stopAt = setOf("\\right")) ?: return null
                    if (!matchWord("\\right")) return null
                    pos += "\\right".length
                    val right = parseDelimiter() ?: return null
                    MathNode.Delimited(left, inner, right)
                }
                "begin" -> parseEnvironment()
                "limits", "nolimits", "displaystyle", "textstyle", "scriptstyle", "big", "Big", "bigg", "Bigg" -> {
                    // Styling hint: skip and parse next atom or empty row
                    MathNode.Row(emptyList())
                }
                in ACCENTS -> {
                    val inner = parseScriptArg() ?: return null
                    MathNode.Accent(cmd, inner)
                }
                in GREEK_LOWER -> MathNode.Text(GREEK_LOWER.getValue(cmd), italic = true)
                in GREEK_UPPER -> MathNode.Text(GREEK_UPPER.getValue(cmd), italic = false)
                in BIG_OPS -> MathNode.Text(BIG_OPS.getValue(cmd), italic = false, isBigOp = true)
                in NAMED_FUNCS -> MathNode.Text(cmd, italic = false, isBigOp = cmd in setOf("lim", "limsup", "liminf", "sup", "inf", "max", "min"))
                in OPERATORS -> MathNode.Text(OPERATORS.getValue(cmd), italic = false, isOperator = true)
                in SYMBOLS -> MathNode.Text(SYMBOLS.getValue(cmd), italic = false)
                else -> null
            }
        }

        private fun parseEnvironment(): MathNode? {
            val env = parseRawBracedText()?.trim() ?: return null
            val (left, right) = when (env) {
                "pmatrix" -> "(" to ")"
                "bmatrix" -> "[" to "]"
                "Bmatrix" -> "{" to "}"
                "vmatrix" -> "|" to "|"
                "Vmatrix" -> "‖" to "‖"
                "matrix", "smallmatrix", "cases", "aligned" -> if (env == "cases") "{" to "" else "" to ""
                else -> return null
            }
            val rows = ArrayList<List<MathNode>>()
            var curRow = ArrayList<MathNode>()
            while (true) {
                val cell = parseSequence(stopAt = setOf("&", "\\\\", "\\end")) ?: return null
                curRow.add(cell)
                skipWhitespace()
                when {
                    !isEof && src[pos] == '&' -> {
                        pos++
                    }
                    matchWord("\\\\") -> {
                        pos += 2
                        rows.add(curRow)
                        curRow = ArrayList()
                    }
                    matchWord("\\end") -> {
                        pos += "\\end".length
                        val endEnv = parseRawBracedText()?.trim() ?: return null
                        if (endEnv != env) return null
                        rows.add(curRow)
                        break
                    }
                    else -> return null
                }
            }
            return MathNode.Matrix(left, right, rows)
        }
    }
}

/**
 * Pure Compose renderer for `$$...$$` formulas (`MathFormulaParser`).
 * Falls back cleanly to raw `$$tex$$` when [tex] contains unsupported or malformed LaTeX.
 */
@Composable
fun MathFormulaView(
    tex: String,
    display: Boolean,
    textColor: Color,
    baseFontSize: TextUnit = 14.sp,
    highlightQuery: String? = null,
    highlightBg: Color = Color.Transparent,
    modifier: Modifier = Modifier
) {
    val parsed = remember(tex) { MathFormulaParser.parse(tex) }
    val fontSize = if (display) (baseFontSize.value * 1.12f).sp else baseFontSize

    if (parsed == null) {
        val raw = "$$\u200B$tex$$".replace("\u200B", "")
        val style = TextStyle(
            color = textColor,
            fontSize = baseFontSize,
            fontFamily = FontFamily.Monospace,
            platformStyle = PlatformTextStyle(includeFontPadding = false)
        )
        if (!highlightQuery.isNullOrBlank() && raw.contains(highlightQuery, ignoreCase = true)) {
            val ann = remember(raw, highlightQuery, highlightBg) {
                val b = AnnotatedString.Builder(raw)
                var idx = raw.indexOf(highlightQuery, ignoreCase = true)
                while (idx >= 0) {
                    b.addStyle(SpanStyle(background = highlightBg), idx, idx + highlightQuery.length)
                    idx = raw.indexOf(highlightQuery, startIndex = idx + highlightQuery.length, ignoreCase = true)
                }
                b.toAnnotatedString()
            }
            Text(text = ann, style = style, modifier = modifier)
        } else {
            Text(text = raw, style = style, modifier = modifier)
        }
        return
    }

    if (display) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp)
                .horizontalScroll(rememberScrollState()),
            contentAlignment = Alignment.Center
        ) {
            MathNodeCompose(
                node = parsed,
                textColor = textColor,
                fontSize = fontSize,
                displayMode = true
            )
        }
    } else {
        Row(
            modifier = modifier.padding(horizontal = 1.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MathNodeCompose(
                node = parsed,
                textColor = textColor,
                fontSize = fontSize,
                displayMode = false
            )
        }
    }
}

@Composable
private fun MathNodeCompose(
    node: MathNode,
    textColor: Color,
    fontSize: TextUnit,
    displayMode: Boolean
) {
    when (node) {
        is MathNode.Row -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(0.5.dp)
            ) {
                for (child in node.items) {
                    MathNodeCompose(child, textColor, fontSize, displayMode)
                }
            }
        }
        is MathNode.Text -> {
            val size = if (node.isBigOp && displayMode) (fontSize.value * 1.45f).sp else fontSize
            val padH = if (node.isOperator) 3.dp else 0.dp
            Text(
                text = node.text,
                color = textColor,
                style = TextStyle(
                    fontSize = size,
                    lineHeight = (size.value * 1.15f).sp,
                    fontFamily = FontFamily.Serif,
                    fontStyle = if (node.italic) FontStyle.Italic else FontStyle.Normal,
                    fontWeight = if (node.bold) FontWeight.Bold else FontWeight.Normal,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                    lineHeightStyle = LineHeightStyle(
                        alignment = LineHeightStyle.Alignment.Center,
                        trim = LineHeightStyle.Trim.None
                    )
                ),
                modifier = if (padH > 0.dp) Modifier.padding(horizontal = padH) else Modifier
            )
        }
        is MathNode.Frac -> {
            val childSize = (fontSize.value * if (displayMode) 0.86f else 0.78f).coerceAtLeast(9.5f).sp
            Column(
                modifier = Modifier
                    .padding(horizontal = 3.dp)
                    .width(IntrinsicSize.Max),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center
                ) {
                    MathNodeCompose(node.num, textColor, childSize, displayMode = false)
                }
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                ) {
                    val y = size.height / 2f
                    drawLine(
                        color = textColor,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = 1.1.dp.toPx()
                    )
                }
                Box(
                    modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center
                ) {
                    MathNodeCompose(node.den, textColor, childSize, displayMode = false)
                }
            }
        }
        is MathNode.Sqrt -> {
            val indexSize = (fontSize.value * 0.62f).coerceAtLeast(8.5f).sp
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 1.dp)
            ) {
                if (node.index != null) {
                    Box(modifier = Modifier.padding(end = 1.dp, bottom = 6.dp)) {
                        MathNodeCompose(node.index, textColor, indexSize, displayMode = false)
                    }
                }
                Row(
                    modifier = Modifier.height(IntrinsicSize.Min),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Canvas(
                        modifier = Modifier
                            .width(10.dp)
                            .fillMaxHeight()
                    ) {
                        val w = size.width
                        val h = size.height
                        val strokeW = 1.25.dp.toPx()
                        val path = Path().apply {
                            moveTo(0f, h * 0.56f)
                            lineTo(w * 0.28f, h * 0.50f)
                            lineTo(w * 0.52f, h - strokeW)
                            lineTo(w, strokeW / 2f)
                        }
                        drawPath(
                            path = path,
                            color = textColor,
                            style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    }
                    Column(modifier = Modifier.width(IntrinsicSize.Max)) {
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.5.dp)
                        ) {
                            drawLine(
                                color = textColor,
                                start = Offset(0f, size.height / 2f),
                                end = Offset(size.width, size.height / 2f),
                                strokeWidth = 1.15.dp.toPx()
                            )
                        }
                        Box(modifier = Modifier.padding(horizontal = 2.dp, vertical = 1.dp)) {
                            MathNodeCompose(node.radicand, textColor, fontSize, displayMode = false)
                        }
                    }
                }
            }
        }
        is MathNode.Script -> {
            val scriptSize = (fontSize.value * 0.72f).coerceAtLeast(8.5f).sp
            val isBigOp = node.base is MathNode.Text && node.base.isBigOp
            if (isBigOp && displayMode) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(horizontal = 3.dp)
                ) {
                    if (node.sup != null) {
                        MathNodeCompose(node.sup, textColor, scriptSize, displayMode = false)
                    }
                    MathNodeCompose(node.base, textColor, fontSize, displayMode = true)
                    if (node.sub != null) {
                        MathNodeCompose(node.sub, textColor, scriptSize, displayMode = false)
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MathNodeCompose(node.base, textColor, fontSize, displayMode)
                    when {
                        node.sup != null && node.sub != null -> {
                            Column(
                                modifier = Modifier.padding(start = 1.dp),
                                verticalArrangement = Arrangement.spacedBy(0.dp)
                            ) {
                                MathNodeCompose(node.sup, textColor, scriptSize, displayMode = false)
                                MathNodeCompose(node.sub, textColor, scriptSize, displayMode = false)
                            }
                        }
                        node.sup != null -> {
                            Box(modifier = Modifier.padding(start = 0.5.dp, bottom = (fontSize.value * 0.42f).dp)) {
                                MathNodeCompose(node.sup, textColor, scriptSize, displayMode = false)
                            }
                        }
                        node.sub != null -> {
                            Box(modifier = Modifier.padding(start = 0.5.dp, top = (fontSize.value * 0.35f).dp)) {
                                MathNodeCompose(node.sub, textColor, scriptSize, displayMode = false)
                            }
                        }
                    }
                }
            }
        }
        is MathNode.Delimited -> {
            val delimSize = if (MathFormulaParser.hasStructuralNodes(node.inner)) (fontSize.value * 1.35f).sp else fontSize
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (node.left.isNotEmpty()) {
                    Text(
                        text = node.left,
                        color = textColor,
                        fontSize = delimSize,
                        fontFamily = FontFamily.Serif
                    )
                }
                MathNodeCompose(node.inner, textColor, fontSize, displayMode)
                if (node.right.isNotEmpty()) {
                    Text(
                        text = node.right,
                        color = textColor,
                        fontSize = delimSize,
                        fontFamily = FontFamily.Serif
                    )
                }
            }
        }
        is MathNode.Accent -> {
            val accentMark = when (node.kind) {
                "hat", "widehat" -> "^"
                "tilde", "widetilde" -> "~"
                "vec" -> "→"
                "dot" -> "·"
                "ddot" -> "··"
                else -> null
            }
            Column(
                modifier = Modifier.width(IntrinsicSize.Max),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (accentMark != null) {
                    Text(
                        text = accentMark,
                        color = textColor,
                        fontSize = (fontSize.value * 0.65f).sp,
                        lineHeight = (fontSize.value * 0.65f).sp,
                        fontFamily = FontFamily.Serif
                    )
                } else {
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                    ) {
                        drawLine(
                            color = textColor,
                            start = Offset(0f, size.height / 2f),
                            end = Offset(size.width, size.height / 2f),
                            strokeWidth = 1.1.dp.toPx()
                        )
                    }
                }
                MathNodeCompose(node.inner, textColor, fontSize, displayMode = false)
            }
        }
        is MathNode.Matrix -> {
            val cellSize = (fontSize.value * 0.88f).coerceAtLeast(10f).sp
            val bracketSize = (fontSize.value * (1.1f + (node.rows.size - 1).coerceAtLeast(0) * 0.45f)).sp
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (node.left.isNotEmpty()) {
                    Text(
                        text = node.left,
                        color = textColor,
                        fontSize = bracketSize,
                        fontFamily = FontFamily.Serif
                    )
                }
                Column(
                    modifier = Modifier.padding(horizontal = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    for (r in node.rows) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            for (cell in r) {
                                MathNodeCompose(cell, textColor, cellSize, displayMode = false)
                            }
                        }
                    }
                }
                if (node.right.isNotEmpty()) {
                    Text(
                        text = node.right,
                        color = textColor,
                        fontSize = bracketSize,
                        fontFamily = FontFamily.Serif
                    )
                }
            }
        }
    }
}
