package dev.cm4ker.meshnet.app.location

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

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
    val senders: List<CommunitySenderEntry>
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
    private const val MIN_CELL_DP = 24.0
    private const val M_PER_DEG = 111_320.0
    private val SQRT3 = sqrt(3.0)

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
                        "Показано сохранённое покрытие"
                    } else {
                        context.applicationContext
                            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                            .edit()
                            .putBoolean(KEY_ON, false)
                            .apply()
                        _state.value = _state.value.copy(on = false)
                        "Не удалось загрузить покрытие"
                    }
                } else {
                    "Не удалось обновить покрытие"
                }
            }
        )
    }

    fun pickLevel(coverage: CommunityCoverage, mapZoom: Double, lat: Double): CommunityLevel? {
        if (coverage.levels.isEmpty()) return null
        val metresPerDp = (156_543.033_92 * cos(lat * PI / 180.0)) / 2.0.pow(mapZoom)
        val dpPerMetre = 1.0 / metresPerDp.coerceAtLeast(1e-6)
        for (lvl in coverage.levels) {
            if (lvl.cellM * dpPerMetre >= MIN_CELL_DP) return lvl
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

    /** Returns the 6 vertices (lat, lon) of a flat-top hexagon of width `cellM` across its flats. */
    fun hexVertices(lat: Double, lon: Double, cellM: Int): List<LatLon> {
        val sideDeg = (cellM / SQRT3) / M_PER_DEG
        val dLon = sideDeg / cos(lat * PI / 180.0).coerceAtLeast(0.05)
        return List(6) { k ->
            val a = k * PI / 3.0
            LatLon(lat + sideDeg * sin(a), lon + dLon * cos(a))
        }
    }

    fun parseCoverage(jsonText: String): CommunityCoverage? {
        val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        val rawLevels = root.optJSONArray("levels") ?: return null
        val levels = ArrayList<CommunityLevel>(rawLevels.length())
        for (i in 0 until rawLevels.length()) {
            val lObj = rawLevels.optJSONObject(i) ?: continue
            val cellM = lObj.optInt("cellM", 0)
            val rawCells = lObj.optJSONArray("cells") ?: continue
            if (cellM <= 0) continue
            val cells = ArrayList<CommunityCell>(rawCells.length())
            for (j in 0 until rawCells.length()) {
                val cObj = rawCells.optJSONObject(j) ?: continue
                val lat = cObj.optDouble("lat", Double.NaN)
                val lon = cObj.optDouble("lon", Double.NaN)
                if (!lat.isFinite() || !lon.isFinite() || abs(lat) > 90.0 || abs(lon) > 180.0) continue
                val tone = when (cObj.optString("tone")) {
                    "good" -> CoverageTone.GOOD
                    "fair" -> CoverageTone.FAIR
                    "weak" -> CoverageTone.WEAK
                    "none" -> CoverageTone.NONE
                    else -> continue
                }
                val n = cObj.optInt("n", 0)
                val ok = cObj.optInt("ok", 0)
                val snr = if (cObj.isNull("snr")) null else cObj.optDouble("snr").takeIf { it.isFinite() }
                val best = if (cObj.isNull("best")) null else cObj.optDouble("best").takeIf { it.isFinite() }
                val firstAt = cObj.optLong("firstAt", 0L)
                val lastAt = cObj.optLong("lastAt", 0L)
                val nodes = parseNodes(cObj.optJSONArray("nodes"))
                val senders = parseSenders(cObj.optJSONArray("senders"))
                cells.add(
                    CommunityCell(
                        id = "$cellM:$lat,$lon",
                        cellM = cellM,
                        lat = lat,
                        lon = lon,
                        n = n,
                        ok = ok,
                        snr = snr,
                        best = best,
                        tone = tone,
                        firstAtMs = firstAt,
                        lastAtMs = lastAt,
                        nodes = nodes,
                        senders = senders
                    )
                )
            }
            levels.add(CommunityLevel(cellM = cellM, cells = cells))
        }
        levels.sortBy { it.cellM }
        return CommunityCoverage(
            days = root.optInt("days", 90),
            from = root.optLong("from", 0L),
            to = root.optLong("to", 0L),
            samples = root.optInt("samples", 0),
            levels = levels
        )
    }

    private fun parseNodes(arr: JSONArray?): List<CommunityNodeEntry> {
        if (arr == null) return emptyList()
        val out = ArrayList<CommunityNodeEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONArray(i) ?: continue
            if (item.length() < 3) continue
            val key = item.optString(0, "")
            val name = item.optString(1, "")
            val n = item.optInt(2, 0)
            val best = if (item.length() > 3 && !item.isNull(3)) item.optDouble(3).takeIf { it.isFinite() } else null
            out.add(CommunityNodeEntry(key, name, n, best))
        }
        return out
    }

    private fun parseSenders(arr: JSONArray?): List<CommunitySenderEntry> {
        if (arr == null) return emptyList()
        val out = ArrayList<CommunitySenderEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONArray(i) ?: continue
            if (item.length() < 3) continue
            out.add(CommunitySenderEntry(item.optString(0, ""), item.optString(1, ""), item.optInt(2, 0)))
        }
        return out
    }
}
