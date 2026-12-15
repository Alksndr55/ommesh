package dev.cm4ker.meshnet.app.text

import dev.cm4ker.meshnet.core.domainComposerAirtimeMs
import dev.cm4ker.meshnet.core.domainComposerBlockEdges
import dev.cm4ker.meshnet.core.domainComposerCeilingOf
import dev.cm4ker.meshnet.core.domainComposerCostOfJson
import dev.cm4ker.meshnet.core.domainComposerHasCyrillic
import dev.cm4ker.meshnet.core.domainComposerHeaderBytes
import dev.cm4ker.meshnet.core.domainComposerMentionQueryJson
import dev.cm4ker.meshnet.core.domainComposerPathBytes
import dev.cm4ker.meshnet.core.domainComposerQuoteOf
import dev.cm4ker.meshnet.core.domainComposerSplitParts
import dev.cm4ker.meshnet.core.domainComposerSplitPartsGrouped
import dev.cm4ker.meshnet.core.domainComposerTranslit
import dev.cm4ker.meshnet.core.domainLongestLink
import dev.cm4ker.meshnet.core.domainPackLookalikesFlags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Thin Android facade over Rust `meshcore-domain::composer` + `text` (`domain_ffi.rs`)
 * plus HTTP link shortening (`preview.ommesh.ru/v1/shorten`).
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
    const val CHANNEL_TEXT_LEN = 155
    const val DIRECT_TEXT_LEN = 158
    const val ROOM_TEXT_LEN = 151

    private val SHORT_PATH_RE = Regex("^[a-z0-9]{4,12}$")

    fun airtimeMs(size: Int, spreadingFactor: Int, bandwidthHz: Long, codingRate: Int): Double? {
        if (spreadingFactor !in 5..12 || bandwidthHz <= 0L || codingRate !in 5..8) return null
        return domainComposerAirtimeMs(
            size.coerceAtLeast(0).toUInt(),
            spreadingFactor.toUByte(),
            bandwidthHz.coerceAtMost(UInt.MAX_VALUE.toLong()).toUInt(),
            codingRate.toUByte()
        )
    }

    fun pathBytes(outPathLen: Int): Int =
        domainComposerPathBytes(outPathLen).toInt()

    fun headerBytes(isChannel: Boolean, pathBytes: Int = 0): Int =
        domainComposerHeaderBytes(isChannel, pathBytes.coerceAtLeast(0).toUInt()).toInt()

    fun ceilingOf(isChannel: Boolean, isRoom: Boolean): Int {
        val kind = when {
            isChannel -> "channel"
            isRoom -> "room"
            else -> "direct"
        }
        return domainComposerCeilingOf(kind).toInt()
    }

    fun blockEdges(ceiling: Int): List<Int> =
        domainComposerBlockEdges(ceiling.coerceAtLeast(0).toUInt()).map { it.toInt() }

    fun costOf(
        typedText: String,
        packOn: Boolean,
        packNear: Boolean,
        packCursive: Boolean,
        prefixText: String,
        ceiling: Int,
        header: Int,
        spreadingFactor: Int?,
        bandwidthHz: Long?,
        codingRate: Int?
    ): ComposerCost {
        val raw = domainComposerCostOfJson(
            input = typedText,
            packOn = packOn,
            packNear = packNear,
            packCursive = packCursive,
            prefix = prefixText,
            ceiling = ceiling.coerceAtLeast(0).toUInt(),
            header = header.coerceAtLeast(0).toUInt(),
            spreadingFactor = spreadingFactor?.takeIf { it in 5..12 }?.toUByte(),
            bandwidthHz = bandwidthHz?.takeIf { it > 0L }?.coerceAtMost(UInt.MAX_VALUE.toLong())?.toUInt(),
            codingRate = codingRate?.takeIf { it in 5..8 }?.toUByte()
        )
        val o = JSONObject(raw)
        return ComposerCost(
            typed = o.optInt("typed", 0),
            used = o.optInt("used", 0),
            prefix = o.optInt("prefix", 0),
            budget = o.optInt("budget", 16).coerceAtLeast(16),
            over = o.optInt("over", 0),
            plain = o.optInt("plain", 0),
            blocks = o.optInt("blocks", 1).coerceAtLeast(1),
            packet = o.optInt("packet", 0),
            airMs = if (o.has("airMs") && !o.isNull("airMs")) o.optDouble("airMs") else null
        )
    }

    /** Convenience overload preserved for tests / callers with pre-packed text. */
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
        val base = costOf(
            typedText = packedText,
            packOn = false,
            packNear = false,
            packCursive = false,
            prefixText = prefixText,
            ceiling = ceiling,
            header = header,
            spreadingFactor = spreadingFactor,
            bandwidthHz = bandwidthHz,
            codingRate = codingRate
        )
        return base.copy(typed = utf8Bytes(typedText))
    }

    fun utf8Bytes(text: String): Int = text.toByteArray(Charsets.UTF_8).size

    fun packLookalikes(text: String, on: Boolean = true, near: Boolean = false, cursive: Boolean = false): String {
        if (!on) return text
        return domainPackLookalikesFlags(text, on, near, cursive)
    }

    fun mentionQuery(value: String, caret: Int): MentionQuery? {
        val safeCaret = caret.coerceIn(0, value.length)
        return domainComposerMentionQueryJson(value, safeCaret.toUInt())?.let { raw ->
            val o = JSONObject(raw)
            MentionQuery(start = o.optInt("start", 0), query = o.optString("query", ""))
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

    fun quoteOf(text: String, later: List<String> = emptyList(), placeFallback: String = "Место"): String =
        domainComposerQuoteOf(text, later, placeFallback)

    fun hasCyrillic(text: String): Boolean = domainComposerHasCyrillic(text)

    fun translit(text: String): String = domainComposerTranslit(text)

    private var splitGroupSeq = 0

    @Synchronized
    fun nextSplitGroupId(): Int {
        val id = splitGroupSeq and 3
        splitGroupSeq = (splitGroupSeq + 1) and 3
        return id
    }

    fun splitParts(text: String, budget: Int): List<String> {
        if (budget <= 10) return listOf(text)
        return domainComposerSplitParts(text, budget.toUInt())
    }

    fun splitPartsGrouped(text: String, budget: Int, groupId: Int? = null): List<String> {
        if (budget <= 10) return listOf(text)
        return domainComposerSplitPartsGrouped(text, budget.toUInt(), groupId?.and(3)?.toUByte())
    }

    fun longestLink(text: String): LongLink? {
        val link = domainLongestLink(text) ?: return null
        if (link.length < 12) return null
        val at = text.indexOf(link).coerceAtLeast(0)
        return LongLink(text = link, href = link, at = at)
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
