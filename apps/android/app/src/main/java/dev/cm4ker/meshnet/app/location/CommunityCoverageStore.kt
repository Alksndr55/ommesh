package dev.cm4ker.meshnet.app.location

import android.content.Context
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.core.domainCoverageCellPolygon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tan

/** Unit Web Mercator X (`0.0..1.0`) precomputed once per cell/tile for zero-trig 120fps map projection. */
fun unitMercatorX(lon: Double): Double = (lon + 180.0) / 360.0

/** Unit Web Mercator Y (`0.0..1.0`) precomputed once per cell/tile for zero-trig 120fps map projection. */
fun unitMercatorY(lat: Double): Double {
    val rad = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
    return (1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) / 2.0
}

/** Precomputed `1 / max(0.05, |cos(lat)|)` for exact latitude-scaled hex radii at any zoom. */
fun hexInvCosLat(lat: Double): Float =
    (1.0 / abs(cos(Math.toRadians(lat))).coerceAtLeast(0.05)).toFloat()

/**
 * 1-to-1 port of `apps/web/src/lib/coverage/community.ts`, `layer.ts`, and `tiles.ts`.
 * Fetches community honeycomb coverage cells from `https://nw.ommesh.ru/api/coverage`,
 * caches them on disk (`cacheDir/community_coverage.json`) for offline use, and picks
 * the appropriate hexagon resolution level for the current map zoom.
 */

enum class CoverageTone { GOOD, FAIR, WEAK, NONE }

data class CommunityNodeEntry(
    val key: String,
    val name: String,
    val n: Int,
    val bestSnr: Double?
)

data class CommunitySenderEntry(
    val key: String,
    val name: String,
    val n: Int
)

data class CommunityCell(
    val id: String,
    val cellM: Int,
    val lat: Double,
    val lon: Double,
    val n: Int,
    val ok: Int,
    val snr: Double?,
    val best: Double?,
    val tone: CoverageTone,
    val firstAtMs: Long,
    val lastAtMs: Long,
    val nodes: List<CommunityNodeEntry>,
    val senders: List<CommunitySenderEntry>,
    val mx: Double = unitMercatorX(lon),
    val my: Double = unitMercatorY(lat),
    val invCosLat: Float = hexInvCosLat(lat)
)

data class CommunityLevel(
    val cellM: Int,
    val cells: List<CommunityCell>
)

data class CommunityCoverage(
    val days: Int,
    val from: Long,
    val to: Long,
    val samples: Int,
    val levels: List<CommunityLevel>
)

data class CoverageLayerState(
    val on: Boolean = false,
    val loading: Boolean = false,
    val data: CommunityCoverage? = null,
    val fetchedAtMs: Long? = null
)

object CommunityCoverageStore {
    const val COVERAGE_URL = "https://nw.ommesh.ru/api/coverage"
    const val SITE_URL = "https://nw.ommesh.ru/"
    const val HOST = "nw.ommesh.ru"
    private const val PREFS_NAME = "ommesh_map_prefs"
    private const val KEY_ON = "coverage_on"
    private const val KEY_FETCHED = "coverage_fetched_at"
    private const val CACHE_FILE = "community_coverage.json"
    private const val FRESH_MS = 10L * 60_000L

    private val _state = MutableStateFlow(CoverageLayerState())
    val state: StateFlow<CoverageLayerState> = _state.asStateFlow()
    @Volatile
    private var initialized = false

    fun ensureLoaded(context: Context) {
        if (initialized) return
        val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val on = p.getBoolean(KEY_ON, false)
        val fetched = p.getLong(KEY_FETCHED, 0L).takeIf { it > 0L }
        _state.value = _state.value.copy(on = on, fetchedAtMs = fetched)
        initialized = true
    }

    suspend fun toggle(context: Context): String? {
        ensureLoaded(context)
        val nextOn = !_state.value.on
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ON, nextOn)
            .apply()
        _state.value = _state.value.copy(on = nextOn)
        if (!nextOn) return null
        hydrateCache(context)
        if (!_state.value.on) return null
        val cur = _state.value
        val fresh = cur.data != null && cur.fetchedAtMs != null && System.currentTimeMillis() - cur.fetchedAtMs < FRESH_MS
        if (fresh) return null
        return fetchRemote(context, isToggle = true)
    }

    suspend fun hydrateIfOn(context: Context) {
        ensureLoaded(context)
        if (!_state.value.on) return
        hydrateCache(context)
        val cur = _state.value
        val fresh = cur.data != null && cur.fetchedAtMs != null && System.currentTimeMillis() - cur.fetchedAtMs < FRESH_MS
        if (!fresh) fetchRemote(context, isToggle = false)
    }

    suspend fun refresh(context: Context): String? {
        ensureLoaded(context)
        hydrateCache(context)
        return fetchRemote(context, isToggle = false)
    }

    /** Clears freshness after a survey upload so the next open reloads, and quietly refreshes now if the layer is on. */
    suspend fun invalidateAndRefreshIfOn(context: Context) {
        ensureLoaded(context)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_FETCHED)
            .apply()
        _state.value = _state.value.copy(fetchedAtMs = null)
        if (_state.value.on) {
            fetchRemote(context, isToggle = false)
        }
    }

    private suspend fun hydrateCache(context: Context) {
        if (_state.value.data != null) return
        val parsed = withContext(Dispatchers.IO) {
            val f = File(context.applicationContext.cacheDir, CACHE_FILE)
            if (!f.isFile || f.length() < 10) return@withContext null
            runCatching { parseCoverage(f.readText(Charsets.UTF_8)) }.getOrNull()
        }
        if (parsed != null) {
            _state.value = _state.value.copy(data = parsed)
        }
    }

    private suspend fun fetchRemote(context: Context, isToggle: Boolean): String? {
        if (_state.value.loading) return null
        _state.value = _state.value.copy(loading = true)
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL(COVERAGE_URL).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "Ommesh-Android/0.13")
                }
                try {
                    if (conn.responseCode !in 200..299) {
                        throw IllegalStateException("HTTP ${conn.responseCode}")
                    }
                    val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val parsed = parseCoverage(body) ?: throw IllegalStateException("Неверный формат ответа")
                    File(context.applicationContext.cacheDir, CACHE_FILE).writeText(body, Charsets.UTF_8)
                    parsed
                } finally {
                    conn.disconnect()
                }
            }
        }
        return result.fold(
            onSuccess = { cov ->
                val now = System.currentTimeMillis()
                context.applicationContext
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putLong(KEY_FETCHED, now)
                    .apply()
                _state.value = _state.value.copy(data = cov, fetchedAtMs = now, loading = false)
                null
            },
            onFailure = {
                _state.value = _state.value.copy(loading = false)
                if (isToggle) {
                    if (_state.value.data != null) {
                        "Нет сети · показаны сохранённые замеры"
                    } else {
                        context.applicationContext
                            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                            .edit()
                            .putBoolean(KEY_ON, false)
                            .apply()
                        _state.value = _state.value.copy(on = false)
                        "Не удалось загрузить замеры"
                    }
                } else {
                    if (_state.value.data != null) {
                        "Нет сети · показаны сохранённые замеры"
                    } else {
                        "Не удалось загрузить замеры"
                    }
                }
            }
        )
    }

    private const val MIN_CELL_DP = 24.0
    private const val EQUATOR_M_PER_PX = 156_543.03392

    /**
     * Picks the finest coverage level whose hexagons are at least 24dp wide on screen,
     * matching `meshcore_domain::coverage::pick_level_index` with zero FFI overhead per frame.
     */
    fun pickLevel(coverage: CommunityCoverage, mapZoom: Double, lat: Double): CommunityLevel? {
        if (coverage.levels.isEmpty()) return null
        val mPerDp = (EQUATOR_M_PER_PX * abs(cos(Math.toRadians(lat))).coerceAtLeast(0.05)) / 2.0.pow(mapZoom)
        val minM = MIN_CELL_DP * mPerDp
        for (level in coverage.levels) {
            if (level.cellM.toDouble() >= minM) return level
        }
        return coverage.levels.last()
    }

    fun findCell(coverage: CommunityCoverage?, cellId: String): CommunityCell? {
        if (coverage == null || cellId.isEmpty()) return null
        val colon = cellId.indexOf(':')
        if (colon <= 0) return null
        val cellM = cellId.substring(0, colon).toIntOrNull() ?: return null
        val level = coverage.levels.firstOrNull { it.cellM == cellM } ?: return null
        return level.cells.firstOrNull { it.id == cellId }
    }

    /** Matches a node entry in a community cell by full 64-hex key or prefix of >= 6 hex chars. */
    fun cellNodeMatch(cell: CommunityCell, key: String): CommunityNodeEntry? {
        val target = key.lowercase()
        if (target.isEmpty()) return null
        for (entry in cell.nodes) {
            val k = entry.key.lowercase()
            if (k.isEmpty()) continue
            if (k == target || (k.length >= 6 && target.startsWith(k))) return entry
        }
        return null
    }

    /** Whether any cell at [level] recorded an answer from the repeater [key]. */
    fun levelHasNode(level: CommunityLevel, key: String): Boolean =
        level.cells.any { cellNodeMatch(it, key) != null }

    /** Cell tone for overall layer (`only == null`) or for a single selected repeater (`null` where it did not answer). */
    fun cellToneFor(cell: CommunityCell, only: String?): CoverageTone? {
        if (only.isNullOrEmpty()) return cell.tone
        val hit = cellNodeMatch(cell, only) ?: return null
        return hit.bestSnr?.let { snrQualityTone(it) } ?: CoverageTone.FAIR
    }

    /** Resolves a community cell node/sender key (full key or unique 6+ hex prefix) to a local contact. */
    fun contactForCoverageNode(contacts: List<ContactRecord>, nodeKey: String): ContactRecord? {
        val k = nodeKey.lowercase()
        if (k.isEmpty()) return null
        contacts.firstOrNull { it.publicKey.equals(k, ignoreCase = true) }?.let { return it }
        if (k.length < 6 || k.length >= 64) return null
        var found: ContactRecord? = null
        for (c in contacts) {
            if (!c.publicKey.lowercase().startsWith(k)) continue
            if (found != null) return null
            found = c
        }
        return found
    }

    /** Whether at least one cell at [level] lies within the visible lat/lon bounds. */
    fun hasCellsInBounds(
        level: CommunityLevel,
        south: Double,
        north: Double,
        west: Double,
        east: Double
    ): Boolean {
        val wholeLon = east - west >= 360.0
        fun wrapLon(lon: Double): Double = ((((lon + 180.0) % 360.0) + 360.0) % 360.0) - 180.0
        val w = wrapLon(west)
        val e = wrapLon(east)
        for (c in level.cells) {
            if (c.lat < south || c.lat > north) continue
            if (wholeLon) return true
            if (if (w <= e) c.lon in w..e else c.lon >= w || c.lon <= e) return true
        }
        return false
    }

    /** Returns the 6 vertices (lat, lon) of a flat-top hexagon of width `cellM` across its flats. */
    fun hexVertices(lat: Double, lon: Double, cellM: Int): List<LatLon> {
        val coords = domainCoverageCellPolygon(lat, lon, cellM.toDouble())
        return List(coords.size / 2) { k -> LatLon(coords[k * 2], coords[k * 2 + 1]) }
    }

    /**
     * Streams `/api/coverage` directly into typed Kotlin models without building an intermediate
     * `JSONObject` DOM or round-tripping the multi-megabyte payload over JNA.
     */
    fun parseCoverage(jsonText: String): CommunityCoverage? =
        runCatching { CoverageJsonScanner(jsonText).parseRoot() }.getOrNull()
}

/**
 * Zero-DOM streaming JSON parser for `nw.ommesh.ru/api/coverage`.
 * Eliminates the multi-second GC hitch caused by materialising a 4+ MB `JSONObject` tree on toggle.
 */
private class CoverageJsonScanner(private val s: String) {
    private val len = s.length
    private var i = 0
    private val strBuf = StringBuilder(64)

    fun parseRoot(): CommunityCoverage? {
        skipWs()
        if (peek() != '{') return null
        i++
        var days = 90
        var from = 0L
        var to = 0L
        var samples = 0
        var levels: MutableList<CommunityLevel>? = null
        skipWs()
        if (peek() == '}') {
            i++
            return null
        }
        while (true) {
            skipWs()
            val key = readString() ?: return null
            expect(':')
            when (key) {
                "days" -> readNumberOrNull()?.let { days = it.roundToInt() }
                "from" -> readLongOrNull()?.let { from = it }
                "to" -> readLongOrNull()?.let { to = it }
                "samples" -> readNumberOrNull()?.let { samples = it.roundToInt() }
                "levels" -> levels = readLevels() ?: return null
                else -> skipValue()
            }
            skipWs()
            when (peek()) {
                ',' -> i++
                '}' -> {
                    i++
                    break
                }
                else -> return null
            }
        }
        val list = levels ?: return null
        list.sortBy { it.cellM }
        return CommunityCoverage(
            days = days,
            from = from,
            to = to,
            samples = samples,
            levels = list
        )
    }

    private fun readLevels(): MutableList<CommunityLevel>? {
        skipWs()
        if (peek() != '[') return null
        i++
        val out = ArrayList<CommunityLevel>(8)
        skipWs()
        if (peek() == ']') {
            i++
            return out
        }
        while (true) {
            skipWs()
            val level = readLevel()
            if (level != null) out.add(level)
            skipWs()
            when (peek()) {
                ',' -> i++
                ']' -> {
                    i++
                    break
                }
                else -> return null
            }
        }
        return out
    }

    private fun readLevel(): CommunityLevel? {
        skipWs()
        if (peek() != '{') {
            skipValue()
            return null
        }
        i++
        var cellM = 0
        var cells: ArrayList<CommunityCell>? = null
        skipWs()
        if (peek() == '}') {
            i++
            return null
        }
        while (true) {
            skipWs()
            val key = readString() ?: return null
            expect(':')
            when (key) {
                "cellM" -> {
                    val m = readNumberOrNull()
                    cellM = if (m != null && m.isFinite() && m > 0.0) m.roundToInt() else 0
                }
                "cells" -> cells = readCells(cellM)
                else -> skipValue()
            }
            skipWs()
            when (peek()) {
                ',' -> i++
                '}' -> {
                    i++
                    break
                }
                else -> return null
            }
        }
        if (cellM <= 0) return null
        val list = cells ?: ArrayList()
        // Fix cell IDs if `"cells"` appeared before `"cellM"` in the JSON object.
        if (list.isNotEmpty() && list[0].cellM != cellM) {
            for (idx in list.indices) {
                val c = list[idx]
                list[idx] = c.copy(id = "$cellM:${c.lat},${c.lon}", cellM = cellM)
            }
        }
        return CommunityLevel(cellM = cellM, cells = list)
    }

    private fun readCells(cellM: Int): ArrayList<CommunityCell> {
        skipWs()
        if (peek() != '[') {
            skipValue()
            return ArrayList()
        }
        i++
        val out = ArrayList<CommunityCell>(256)
        skipWs()
        if (peek() == ']') {
            i++
            return out
        }
        while (true) {
            skipWs()
            val cell = readCell(cellM)
            if (cell != null) out.add(cell)
            skipWs()
            when (peek()) {
                ',' -> i++
                ']' -> {
                    i++
                    break
                }
                else -> throw IllegalStateException("Malformed cells array at $i")
            }
        }
        return out
    }

    private fun readCell(cellM: Int): CommunityCell? {
        skipWs()
        if (peek() != '{') {
            skipValue()
            return null
        }
        i++
        var lat = Double.NaN
        var lon = Double.NaN
        var n = 0
        var ok = 0
        var snr: Double? = null
        var best: Double? = null
        var tone: CoverageTone? = null
        var firstAt = 0L
        var lastAt = 0L
        var nodes: List<CommunityNodeEntry> = emptyList()
        var senders: List<CommunitySenderEntry> = emptyList()
        skipWs()
        if (peek() == '}') {
            i++
            return null
        }
        while (true) {
            skipWs()
            val key = readString() ?: throw IllegalStateException("Expected cell key at $i")
            expect(':')
            when (key) {
                "lat" -> lat = readNumberOrNull() ?: Double.NaN
                "lon" -> lon = readNumberOrNull() ?: Double.NaN
                "n" -> n = readNumberOrNull()?.roundToInt() ?: 0
                "ok" -> ok = readNumberOrNull()?.roundToInt() ?: 0
                "snr" -> snr = readNumberOrNull()?.takeIf { it.isFinite() }
                "best" -> best = readNumberOrNull()?.takeIf { it.isFinite() }
                "firstAt" -> firstAt = readLongOrNull() ?: 0L
                "lastAt" -> lastAt = readLongOrNull() ?: 0L
                "tone" -> tone = when (readStringOrNull()) {
                    "good" -> CoverageTone.GOOD
                    "fair" -> CoverageTone.FAIR
                    "weak" -> CoverageTone.WEAK
                    "none" -> CoverageTone.NONE
                    else -> null
                }
                "nodes" -> nodes = readNodes()
                "senders" -> senders = readSenders()
                else -> skipValue()
            }
            skipWs()
            when (peek()) {
                ',' -> i++
                '}' -> {
                    i++
                    break
                }
                else -> throw IllegalStateException("Malformed cell object at $i")
            }
        }
        val validTone = tone ?: return null
        if (!lat.isFinite() || !lon.isFinite() || abs(lat) > 90.0 || abs(lon) > 180.0) return null
        return CommunityCell(
            id = "$cellM:$lat,$lon",
            cellM = cellM,
            lat = lat,
            lon = lon,
            n = n,
            ok = ok,
            snr = snr,
            best = best,
            tone = validTone,
            firstAtMs = firstAt,
            lastAtMs = lastAt,
            nodes = nodes,
            senders = senders
        )
    }

    private fun readNodes(): List<CommunityNodeEntry> {
        skipWs()
        if (peek() != '[') {
            skipValue()
            return emptyList()
        }
        i++
        skipWs()
        if (peek() == ']') {
            i++
            return emptyList()
        }
        val out = ArrayList<CommunityNodeEntry>(4)
        while (true) {
            skipWs()
            when (peek()) {
                '[' -> readNodeTuple()?.let { out.add(it) }
                '{' -> readNodeObject()?.let { out.add(it) }
                else -> skipValue()
            }
            skipWs()
            when (peek()) {
                ',' -> i++
                ']' -> {
                    i++
                    break
                }
                else -> throw IllegalStateException("Malformed nodes array at $i")
            }
        }
        return out
    }

    private fun readNodeTuple(): CommunityNodeEntry? {
        i++ // '['
        var key = ""
        var name = ""
        var n = 0
        var best: Double? = null
        var idx = 0
        skipWs()
        if (peek() == ']') {
            i++
            return null
        }
        while (true) {
            skipWs()
            when (idx) {
                0 -> key = readStringOrNull().orEmpty()
                1 -> name = readStringOrNull().orEmpty()
                2 -> n = readNumberOrNull()?.roundToInt() ?: 0
                3 -> best = readNumberOrNull()?.takeIf { it.isFinite() }
                else -> skipValue()
            }
            idx++
            skipWs()
            when (peek()) {
                ',' -> i++
                ']' -> {
                    i++
                    break
                }
                else -> throw IllegalStateException("Malformed node tuple at $i")
            }
        }
        return if (idx >= 3) CommunityNodeEntry(key = key, name = name, n = n, bestSnr = best) else null
    }

    private fun readNodeObject(): CommunityNodeEntry? {
        i++ // '{'
        var key = ""
        var name = ""
        var n = 0
        var snr: Double? = null
        var best: Double? = null
        skipWs()
        if (peek() == '}') {
            i++
            return null
        }
        while (true) {
            skipWs()
            val field = readString() ?: throw IllegalStateException("Expected node key at $i")
            expect(':')
            when (field) {
                "key" -> key = readStringOrNull().orEmpty()
                "name" -> name = readStringOrNull().orEmpty()
                "n" -> n = readNumberOrNull()?.roundToInt() ?: 0
                "snr" -> snr = readNumberOrNull()?.takeIf { it.isFinite() }
                "best" -> best = readNumberOrNull()?.takeIf { it.isFinite() }
                else -> skipValue()
            }
            skipWs()
            when (peek()) {
                ',' -> i++
                '}' -> {
                    i++
                    break
                }
                else -> throw IllegalStateException("Malformed node object at $i")
            }
        }
        return CommunityNodeEntry(key = key, name = name, n = n, bestSnr = best ?: snr)
    }

    private fun readSenders(): List<CommunitySenderEntry> {
        skipWs()
        if (peek() != '[') {
            skipValue()
            return emptyList()
        }
        i++
        skipWs()
        if (peek() == ']') {
            i++
            return emptyList()
        }
        val out = ArrayList<CommunitySenderEntry>(4)
        while (true) {
            skipWs()
            when (peek()) {
                '[' -> readSenderTuple()?.let { out.add(it) }
                '{' -> readSenderObject()?.let { out.add(it) }
                '"' -> readString()?.let { out.add(CommunitySenderEntry(key = "", name = it, n = 1)) }
                else -> skipValue()
            }
            skipWs()
            when (peek()) {
                ',' -> i++
                ']' -> {
                    i++
                    break
                }
                else -> throw IllegalStateException("Malformed senders array at $i")
            }
        }
        return out
    }

    private fun readSenderTuple(): CommunitySenderEntry? {
        i++ // '['
        var key = ""
        var name = ""
        var n = 0
        var idx = 0
        skipWs()
        if (peek() == ']') {
            i++
            return null
        }
        while (true) {
            skipWs()
            when (idx) {
                0 -> key = readStringOrNull().orEmpty()
                1 -> name = readStringOrNull().orEmpty()
                2 -> n = readNumberOrNull()?.roundToInt() ?: 0
                else -> skipValue()
            }
            idx++
            skipWs()
            when (peek()) {
                ',' -> i++
                ']' -> {
                    i++
                    break
                }
                else -> throw IllegalStateException("Malformed sender tuple at $i")
            }
        }
        return if (idx >= 3) CommunitySenderEntry(key = key, name = name, n = n) else null
    }

    private fun readSenderObject(): CommunitySenderEntry? {
        i++ // '{'
        var key = ""
        var name = ""
        var n = 0
        skipWs()
        if (peek() == '}') {
            i++
            return null
        }
        while (true) {
            skipWs()
            val field = readString() ?: throw IllegalStateException("Expected sender key at $i")
            expect(':')
            when (field) {
                "key" -> key = readStringOrNull().orEmpty()
                "name" -> name = readStringOrNull().orEmpty()
                "n" -> n = readNumberOrNull()?.roundToInt() ?: 0
                else -> skipValue()
            }
            skipWs()
            when (peek()) {
                ',' -> i++
                '}' -> {
                    i++
                    break
                }
                else -> throw IllegalStateException("Malformed sender object at $i")
            }
        }
        return CommunitySenderEntry(key = key, name = name, n = n)
    }

    private fun skipWs() {
        while (i < len) {
            val ch = s[i]
            if (ch == ' ' || ch == '\n' || ch == '\r' || ch == '\t') i++ else break
        }
    }

    private fun peek(): Char = if (i < len) s[i] else '\u0000'

    private fun expect(expected: Char) {
        skipWs()
        if (i >= len || s[i] != expected) {
            throw IllegalStateException("Expected '$expected' at $i")
        }
        i++
    }

    private fun readStringOrNull(): String? {
        skipWs()
        if (peek() == '"') return readString()
        skipValue()
        return null
    }

    private fun readString(): String? {
        skipWs()
        if (i >= len || s[i] != '"') return null
        i++
        val start = i
        // Fast path: unescaped ASCII/UTF-16 strings take a direct substring with zero StringBuilder copy.
        while (i < len) {
            val ch = s[i]
            if (ch == '"') {
                val res = s.substring(start, i)
                i++
                return res
            }
            if (ch == '\\') break
            i++
        }
        strBuf.setLength(0)
        strBuf.append(s, start, i)
        while (i < len) {
            val ch = s[i++]
            if (ch == '"') return strBuf.toString()
            if (ch == '\\') {
                if (i >= len) return null
                when (val esc = s[i++]) {
                    '"', '\\', '/' -> strBuf.append(esc)
                    'b' -> strBuf.append('\b')
                    'f' -> strBuf.append('\u000C')
                    'n' -> strBuf.append('\n')
                    'r' -> strBuf.append('\r')
                    't' -> strBuf.append('\t')
                    'u' -> {
                        if (i + 4 > len) return null
                        val code = parseHex4(i)
                        if (code < 0) return null
                        strBuf.append(code.toChar())
                        i += 4
                    }
                    else -> strBuf.append(esc)
                }
            } else {
                strBuf.append(ch)
            }
        }
        return null
    }

    private fun parseHex4(offset: Int): Int {
        var v = 0
        for (k in 0 until 4) {
            val ch = s[offset + k]
            val d = when (ch) {
                in '0'..'9' -> ch - '0'
                in 'a'..'f' -> ch - 'a' + 10
                in 'A'..'F' -> ch - 'A' + 10
                else -> return -1
            }
            v = (v shl 4) or d
        }
        return v
    }

    private fun readNumberOrNull(): Double? {
        skipWs()
        val ch = peek()
        if (ch != '-' && ch !in '0'..'9') {
            skipValue()
            return null
        }
        val start = i
        if (ch == '-') i++
        while (i < len) {
            val c = s[i]
            if (c in '0'..'9' || c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') i++ else break
        }
        return s.substring(start, i).toDoubleOrNull()
    }

    private fun readLongOrNull(): Long? {
        skipWs()
        val ch = peek()
        if (ch != '-' && ch !in '0'..'9') {
            skipValue()
            return null
        }
        val start = i
        var isFloat = false
        if (ch == '-') i++
        while (i < len) {
            val c = s[i]
            when {
                c in '0'..'9' -> i++
                c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-' -> {
                    isFloat = true
                    i++
                }
                else -> break
            }
        }
        val tok = s.substring(start, i)
        return if (isFloat) tok.toDoubleOrNull()?.toLong() else tok.toLongOrNull()
    }

    private fun skipValue() {
        skipWs()
        when (peek()) {
            '"' -> readString() ?: throw IllegalStateException("Unterminated string at $i")
            '{' -> {
                i++
                skipWs()
                if (peek() == '}') {
                    i++
                    return
                }
                while (true) {
                    skipWs()
                    readString() ?: throw IllegalStateException("Expected key at $i")
                    expect(':')
                    skipValue()
                    skipWs()
                    when (peek()) {
                        ',' -> i++
                        '}' -> {
                            i++
                            return
                        }
                        else -> throw IllegalStateException("Malformed skipped object at $i")
                    }
                }
            }
            '[' -> {
                i++
                skipWs()
                if (peek() == ']') {
                    i++
                    return
                }
                while (true) {
                    skipValue()
                    skipWs()
                    when (peek()) {
                        ',' -> i++
                        ']' -> {
                            i++
                            return
                        }
                        else -> throw IllegalStateException("Malformed skipped array at $i")
                    }
                }
            }
            't' -> i += 4
            'f' -> i += 5
            'n' -> i += 4
            '-', in '0'..'9' -> {
                i++
                while (i < len) {
                    val c = s[i]
                    if (c in '0'..'9' || c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') i++ else break
                }
            }
            else -> throw IllegalStateException("Unexpected JSON token '${peek()}' at $i")
        }
    }
}
