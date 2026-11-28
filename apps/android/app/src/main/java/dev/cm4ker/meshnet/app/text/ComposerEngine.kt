package dev.cm4ker.meshnet.app.text

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 1-to-1 port of `apps/web/src/lib/composer.ts`, `lookalikes.ts`, and `shortLink.ts`.
 */

data class MentionQuery(val start: Int, val query: String)
data class LongLink(val text: String, val href: String, val at: Int)

object ComposerEngine {
    const val PREVIEW_SERVER = "https://preview.ommesh.ru"

    private val EXACT = mapOf(
        'а' to 'a', 'е' to 'e', 'о' to 'o', 'р' to 'p', 'с' to 'c', 'х' to 'x', 'і' to 'i',
        'А' to 'A', 'В' to 'B', 'Е' to 'E', 'К' to 'K', 'М' to 'M', 'Н' to 'H',
        'О' to 'O', 'Р' to 'P', 'С' to 'C', 'Т' to 'T', 'Х' to 'X', 'І' to 'I'
    )
    private val NEAR = mapOf(
        'у' to 'y', 'У' to 'Y', 'ё' to 'e', 'Ё' to 'E', 'З' to '3', 'Ь' to 'b'
    )
    private val CURSIVE = mapOf(
        'т' to 'm', 'п' to 'n', 'и' to 'u'
    )
    private val PRESERVE = Regex("(@\\[[^\\]\\n]{1,32}\\]|\\$\\$(?!\\$)[\\s\\S]+?\\$\\$)")
    private val MENTION_QUERY_RE = Regex("(^|\\s)@([^\\s@\\[\\]]{0,24})$")
    private val CYRILLIC_RE = Regex("[\\u0400-\\u04FF]")
    private val URL_RE = Regex("https?://[^\\s<>\"'\\])]+", RegexOption.IGNORE_CASE)
    private val SHORT_PATH_RE = Regex("^[a-z0-9]{4,12}$")

    private val TRANSLIT = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ё' to "yo",
        'ж' to "zh", 'з' to "z", 'и' to "i", 'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m",
        'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s", 'т' to "t", 'у' to "u",
        'ф' to "f", 'х' to "h", 'ц' to "c", 'ч' to "ch", 'ш' to "sh", 'щ' to "sch", 'ъ' to "",
        'ы' to "y", 'ь' to "", 'э' to "e", 'ю' to "yu", 'я' to "ya"
    )

    fun utf8Bytes(text: String): Int = text.toByteArray(Charsets.UTF_8).size

    fun packLookalikes(text: String, on: Boolean = true, near: Boolean = false, cursive: Boolean = false): String {
        if (!on) return text
        val out = StringBuilder(text.length)
        var last = 0
        fun appendSwapped(from: Int, to: Int) {
            for (i in from until to) {
                val ch = text[i]
                val swapped = EXACT[ch]
                    ?: (if (near) NEAR[ch] else null)
                    ?: (if (cursive) CURSIVE[ch] else null)
                    ?: ch
                out.append(swapped)
            }
        }
        for (m in PRESERVE.findAll(text)) {
            appendSwapped(last, m.range.first)
            out.append(m.value)
            last = m.range.last + 1
        }
        appendSwapped(last, text.length)
        return out.toString()
    }

    fun mentionQuery(value: String, caret: Int): MentionQuery? {
        val safeCaret = caret.coerceIn(0, value.length)
        val m = MENTION_QUERY_RE.find(value.substring(0, safeCaret)) ?: return null
        val q = m.groupValues[2]
        return MentionQuery(start = safeCaret - q.length - 1, query = q)
    }

    fun mentionOf(name: String): String = "@[$name] "

    fun findMentionMatches(people: List<String>, query: String): List<String> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return people.take(20)
        val starts = people.filter { it.lowercase().startsWith(q) }
        val contains = people.filter { !it.lowercase().startsWith(q) && it.lowercase().contains(q) }
        return (starts + contains).take(20)
    }

    fun hasCyrillic(text: String): Boolean = CYRILLIC_RE.containsMatchIn(text)

    fun translit(text: String): String {
        val out = StringBuilder(text.length)
        for (ch in text) {
            val lower = ch.lowercaseChar()
            val lat = TRANSLIT[lower]
            if (lat == null) {
                out.append(ch)
            } else if (ch != lower && lat.isNotEmpty()) {
                out.append(lat[0].uppercaseChar()).append(lat.substring(1))
            } else {
                out.append(lat)
            }
        }
        return out.toString()
    }

    /** Exact `splitParts` from `apps/web/src/lib/composer.ts`. */
    fun splitParts(text: String, budget: Int): List<String> {
        if (budget <= 10) return listOf(text)
        val tokens = Regex("\\s+|\\S+").findAll(text).map { it.value }.toList()
        for (n in 2 until 16) {
            val parts = ArrayList<String>()
            var current = ""
            fun room(): Int = (budget - utf8Bytes(" (${parts.size + 1}/$n)")).coerceAtLeast(8)
            for (word in tokens) {
                if (utf8Bytes(current + word) <= room()) {
                    current += word
                    continue
                }
                if (current.trim().isNotEmpty()) parts.add(current.trim())
                current = if (word.trim().isNotEmpty()) word else ""
                while (utf8Bytes(current) > room()) {
                    val piece = StringBuilder()
                    var idx = 0
                    while (idx < current.length) {
                        val cp = current.codePointAt(idx)
                        val chars = Character.toChars(cp)
                        val candidate = piece.toString() + String(chars)
                        if (utf8Bytes(candidate) > room()) break
                        piece.append(chars)
                        idx += Character.charCount(cp)
                    }
                    if (piece.isEmpty()) break
                    parts.add(piece.toString())
                    current = current.substring(piece.length)
                }
            }
            if (current.trim().isNotEmpty()) parts.add(current.trim())
            if (parts.size <= n) {
                return parts.mapIndexed { i, p -> "$p (${i + 1}/${parts.size})" }
            }
        }
        return listOf(text)
    }

    fun longestLink(text: String): LongLink? {
        var best: LongLink? = null
        for (m in URL_RE.findAll(text)) {
            val raw = m.value.trimEnd('.', ',', ';', ':', '!', '?', ')')
            if (raw.length < 12) continue
            if (best == null || raw.length > best.text.length) {
                best = LongLink(text = raw, href = raw, at = m.range.first)
            }
        }
        return best
    }

    suspend fun shortenLink(href: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL("$PREVIEW_SERVER/v1/shorten").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("Content-Type", "application/json")
            }
            try {
                val payload = JSONObject().put("url", href).toString().toByteArray(Charsets.UTF_8)
                conn.outputStream.use { it.write(payload) }
                if (conn.responseCode == 429) throw IllegalStateException("busy")
                val body = (if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val json = JSONObject(body)
                if (json.has("refused")) throw IllegalStateException(json.optString("refused"))
                val path = json.optString("path", "")
                if (conn.responseCode !in 200..299 || !SHORT_PATH_RE.matches(path)) {
                    throw IllegalStateException("network")
                }
                "$PREVIEW_SERVER/$path"
            } finally {
                conn.disconnect()
            }
        }
    }
}
