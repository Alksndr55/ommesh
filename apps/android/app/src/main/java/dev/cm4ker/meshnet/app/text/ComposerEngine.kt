package dev.cm4ker.meshnet.app.text

import dev.cm4ker.meshnet.core.domainComposerAirtimeMs
import dev.cm4ker.meshnet.core.domainComposerHasCyrillic
import dev.cm4ker.meshnet.core.domainComposerMentionQueryJson
import dev.cm4ker.meshnet.core.domainComposerSplitParts
import dev.cm4ker.meshnet.core.domainComposerTranslit
import dev.cm4ker.meshnet.core.domainPackLookalikesFlags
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

data class ComposerCost(
    val typed: Int,
    val used: Int,
    val prefix: Int,
    val budget: Int,
    val over: Int,
    val plain: Int,
    val blocks: Int,
    val packet: Int,
    val airMs: Double?
)

object ComposerEngine {
    const val PREVIEW_SERVER = "https://preview.ommesh.ru"
    const val BLOCK = 16
    const val STAMP = 5
    const val CHANNEL_TEXT_LEN = 155
    const val DIRECT_TEXT_LEN = 158
    const val ROOM_TEXT_LEN = 151

    /** Exact Semtech LoRa time-on-air in ms via Rust `meshcore-domain::composer`. */
    fun airtimeMs(size: Int, spreadingFactor: Int, bandwidthHz: Long, codingRate: Int): Double? {
        if (spreadingFactor !in 5..12 || bandwidthHz <= 0L || codingRate !in 5..8) return null
        return try {
            domainComposerAirtimeMs(
                size.coerceAtLeast(0).toUInt(),
                spreadingFactor.toUByte(),
                bandwidthHz.coerceAtMost(UInt.MAX_VALUE.toLong()).toUInt(),
                codingRate.toUByte()
            )
        } catch (_: UnsatisfiedLinkError) {
            airtimeMsFallback(size, spreadingFactor, bandwidthHz, codingRate)
        } catch (_: NoClassDefFoundError) {
            airtimeMsFallback(size, spreadingFactor, bandwidthHz, codingRate)
        }
    }

    private fun airtimeMsFallback(size: Int, spreadingFactor: Int, bandwidthHz: Long, codingRate: Int): Double {
        val symbol = ((1 shl spreadingFactor).toDouble() / bandwidthHz.toDouble()) * 1000.0
        val lowRate = if (symbol >= 16.0) 1 else 0
        val preamble = if (spreadingFactor <= 8) 32 else 16
        val payload = 8.0 + kotlin.math.max(
            kotlin.math.ceil((8.0 * size - 4.0 * spreadingFactor + 28.0 + 16.0) / (4.0 * (spreadingFactor - 2 * lowRate))) * codingRate,
            0.0
        )
        return (preamble + 4.25 + payload) * symbol
    }

    fun pathBytes(outPathLen: Int): Int {
        if (outPathLen == 0xff || outPathLen < 0) return 0
        return (outPathLen and 63) * ((outPathLen shr 6) + 1)
    }

    fun headerBytes(isChannel: Boolean, pathBytes: Int = 0): Int =
        if (isChannel) 1 + 1 + 1 + 2 else 1 + 1 + pathBytes + 1 + 1 + 2

    fun ceilingOf(isChannel: Boolean, isRoom: Boolean): Int = when {
        isChannel -> CHANNEL_TEXT_LEN
        isRoom -> ROOM_TEXT_LEN
        else -> DIRECT_TEXT_LEN
    }

    fun blockEdges(ceiling: Int): List<Int> {
        val out = ArrayList<Int>(10)
        var at = BLOCK - STAMP
        while (at < ceiling) {
            out.add(at)
            at += BLOCK
        }
        return out
    }

    fun costOf(
        typedText: String,
        packedText: String,
        prefixText: String,
        ceiling: Int,
        header: Int,
        spreadingFactor: Int?,
        bandwidthHz: Long?,
        codingRate: Int?
    ): ComposerCost {
        val typed = utf8Bytes(typedText)
        val used = utf8Bytes(packedText)
        val prefix = utf8Bytes(prefixText)
        val budget = (ceiling - prefix).coerceAtLeast(16)
        val over = (used - budget).coerceAtLeast(0)
        val plain = STAMP + prefix + used
        val blocks = kotlin.math.ceil(plain.toDouble() / BLOCK.toDouble()).toInt().coerceAtLeast(1)
        val packet = header + blocks * BLOCK
        val airMs = if (spreadingFactor != null && bandwidthHz != null && codingRate != null) {
            airtimeMs(packet, spreadingFactor, bandwidthHz, codingRate)
        } else null
        return ComposerCost(
            typed = typed,
            used = used,
            prefix = prefix,
            budget = budget,
            over = over,
            plain = plain,
            blocks = blocks,
            packet = packet,
            airMs = airMs
        )
    }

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
        return try {
            domainPackLookalikesFlags(text, on, near, cursive)
        } catch (_: UnsatisfiedLinkError) {
            packLookalikesFallback(text, near, cursive)
        } catch (_: NoClassDefFoundError) {
            packLookalikesFallback(text, near, cursive)
        }
    }

    private fun packLookalikesFallback(text: String, near: Boolean, cursive: Boolean): String {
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
        return try {
            domainComposerMentionQueryJson(value, safeCaret.toUInt())?.let { raw ->
                val o = JSONObject(raw)
                MentionQuery(start = o.optInt("start", 0), query = o.optString("query", ""))
            }
        } catch (_: UnsatisfiedLinkError) {
            val m = MENTION_QUERY_RE.find(value.substring(0, safeCaret)) ?: return null
            val q = m.groupValues[2]
            MentionQuery(start = safeCaret - q.length - 1, query = q)
        } catch (_: NoClassDefFoundError) {
            val m = MENTION_QUERY_RE.find(value.substring(0, safeCaret)) ?: return null
            val q = m.groupValues[2]
            MentionQuery(start = safeCaret - q.length - 1, query = q)
        }
    }

    fun mentionOf(name: String): String = "@[$name] "

    fun findMentionMatches(people: List<String>, query: String): List<String> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return people.take(20)
        val starts = people.filter { it.lowercase().startsWith(q) }
        val contains = people.filter { !it.lowercase().startsWith(q) && it.lowercase().contains(q) }
        return (starts + contains).take(20)
    }

    fun hasCyrillic(text: String): Boolean = try {
        domainComposerHasCyrillic(text)
    } catch (_: UnsatisfiedLinkError) {
        CYRILLIC_RE.containsMatchIn(text)
    } catch (_: NoClassDefFoundError) {
        CYRILLIC_RE.containsMatchIn(text)
    }

    fun translit(text: String): String = try {
        domainComposerTranslit(text)
    } catch (_: UnsatisfiedLinkError) {
        translitFallback(text)
    } catch (_: NoClassDefFoundError) {
        translitFallback(text)
    }

    private fun translitFallback(text: String): String {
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

    /** Exact `splitParts` via Rust `meshcore-domain::composer`. */
    fun splitParts(text: String, budget: Int): List<String> {
        if (budget <= 10) return listOf(text)
        return try {
            domainComposerSplitParts(text, budget.toUInt())
        } catch (_: UnsatisfiedLinkError) {
            splitPartsFallback(text, budget)
        } catch (_: NoClassDefFoundError) {
            splitPartsFallback(text, budget)
        }
    }

    private fun splitPartsFallback(text: String, budget: Int): List<String> {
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
