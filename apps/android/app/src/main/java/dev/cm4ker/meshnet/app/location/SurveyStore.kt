package dev.cm4ker.meshnet.app.location

import android.content.Context
import dev.cm4ker.meshnet.app.model.ContactRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class SurveyPoint(
    val lat: Double,
    val lon: Double,
    val accuracyM: Float,
    val timestampMs: Long,
    val heardCount: Int,
    val heardNames: List<String>
)

data class SurveyRecord(
    val id: String,
    val startedAtMs: Long,
    val endedAtMs: Long?,
    val points: List<SurveyPoint>
)

data class SurveyState(
    val running: Boolean = false,
    val activeId: String? = null,
    val lastPingAtMs: Long? = null,
    val surveys: List<SurveyRecord> = emptyList()
)

/**
 * 1-to-1 port of `apps/web/src/lib/survey.ts` + `surveyData.ts` + `surveyFiles.ts`:
 * GPS-triggered coverage wardrive recorder with local JSON persistence and GeoJSON export.
 */
object SurveyStore {
    const val FIX_M = 50f
    const val MOVE_M = 150.0
    const val PING_EVERY_MS = 30_000L

    private val _state = MutableStateFlow(SurveyState())
    val state: StateFlow<SurveyState> = _state.asStateFlow()
    private var loaded = false

    fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        val file = File(context.filesDir, "ommesh_surveys.json")
        if (!file.exists()) return
        runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            val list = ArrayList<SurveyRecord>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val ptsArr = o.optJSONArray("points") ?: JSONArray()
                val pts = ArrayList<SurveyPoint>(ptsArr.length())
                for (j in 0 until ptsArr.length()) {
                    val p = ptsArr.optJSONObject(j) ?: continue
                    val namesArr = p.optJSONArray("heardNames") ?: JSONArray()
                    val names = ArrayList<String>(namesArr.length())
                    for (k in 0 until namesArr.length()) names.add(namesArr.optString(k))
                    pts.add(
                        SurveyPoint(
                            lat = p.optDouble("lat", 0.0),
                            lon = p.optDouble("lon", 0.0),
                            accuracyM = p.optDouble("accuracyM", 0.0).toFloat(),
                            timestampMs = p.optLong("timestampMs", 0L),
                            heardCount = p.optInt("heardCount", 0),
                            heardNames = names
                        )
                    )
                }
                list.add(
                    SurveyRecord(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        startedAtMs = o.optLong("startedAtMs", 0L),
                        endedAtMs = if (o.has("endedAtMs") && !o.isNull("endedAtMs")) o.optLong("endedAtMs") else null,
                        points = pts
                    )
                )
            }
            _state.value = _state.value.copy(surveys = list)
        }
    }

    private fun persist(context: Context, list: List<SurveyRecord>) {
        runCatching {
            val arr = JSONArray()
            list.take(40).forEach { s ->
                val ptsArr = JSONArray()
                s.points.forEach { p ->
                    ptsArr.put(
                        JSONObject().apply {
                            put("lat", p.lat)
                            put("lon", p.lon)
                            put("accuracyM", p.accuracyM.toDouble())
                            put("timestampMs", p.timestampMs)
                            put("heardCount", p.heardCount)
                            put("heardNames", JSONArray(p.heardNames))
                        }
                    )
                }
                arr.put(
                    JSONObject().apply {
                        put("id", s.id)
                        put("startedAtMs", s.startedAtMs)
                        if (s.endedAtMs != null) put("endedAtMs", s.endedAtMs)
                        put("points", ptsArr)
                    }
                )
            }
            File(context.filesDir, "ommesh_surveys.json").writeText(arr.toString(), Charsets.UTF_8)
        }
    }

    fun start(context: Context): String {
        ensureLoaded(context)
        val id = UUID.randomUUID().toString()
        val rec = SurveyRecord(id = id, startedAtMs = System.currentTimeMillis(), endedAtMs = null, points = emptyList())
        val next = listOf(rec) + _state.value.surveys
        _state.value = SurveyState(running = true, activeId = id, lastPingAtMs = null, surveys = next)
        persist(context, next)
        return id
    }

    fun shouldRecord(last: SurveyPoint?, lat: Double, lon: Double, nowMs: Long): Boolean {
        if (last == null) return true
        val elapsed = nowMs - last.timestampMs
        if (elapsed < PING_EVERY_MS) return false
        val dist = LosEngine.distanceM(LatLon(last.lat, last.lon), LatLon(lat, lon))
        return dist >= MOVE_M
    }

    fun recordPoint(
        context: Context,
        lat: Double,
        lon: Double,
        accuracyM: Float,
        directContacts: List<ContactRecord>,
        force: Boolean = false
    ): Boolean {
        val cur = _state.value
        val activeId = cur.activeId ?: return false
        val active = cur.surveys.find { it.id == activeId } ?: return false
        val now = System.currentTimeMillis()
        if (!force && !shouldRecord(active.points.lastOrNull(), lat, lon, now)) return false

        val pt = SurveyPoint(
            lat = lat,
            lon = lon,
            accuracyM = accuracyM,
            timestampMs = now,
            heardCount = directContacts.size,
            heardNames = directContacts.take(6).map { it.name.ifBlank { it.publicKey.take(6) } }
        )
        val updated = cur.surveys.map { s ->
            if (s.id == activeId) s.copy(points = s.points + pt) else s
        }
        _state.value = cur.copy(lastPingAtMs = now, surveys = updated)
        persist(context, updated)
        return true
    }

    fun stop(context: Context) {
        val cur = _state.value
        val activeId = cur.activeId ?: return
        val now = System.currentTimeMillis()
        val updated = cur.surveys.mapNotNull { s ->
            if (s.id != activeId) s
            else if (s.points.isEmpty()) null // drop empty survey just like Survey.tsx
            else s.copy(endedAtMs = now)
        }
        _state.value = cur.copy(running = false, activeId = null, surveys = updated)
        persist(context, updated)
    }

    fun delete(context: Context, id: String) {
        val cur = _state.value
        val next = cur.surveys.filterNot { it.id == id }
        _state.value = cur.copy(
            running = if (cur.activeId == id) false else cur.running,
            activeId = if (cur.activeId == id) null else cur.activeId,
            surveys = next
        )
        persist(context, next)
    }

    fun totalDistanceKm(survey: SurveyRecord): Double {
        if (survey.points.size < 2) return 0.0
        var meters = 0.0
        for (i in 1 until survey.points.size) {
            val a = survey.points[i - 1]
            val b = survey.points[i]
            meters += LosEngine.distanceM(LatLon(a.lat, a.lon), LatLon(b.lat, b.lon))
        }
        return meters / 1000.0
    }

    fun formatClock(ms: Long): String {
        val s = (ms / 1000L).coerceAtLeast(0L)
        val m = s / 60L
        val r = s % 60L
        return "%02d:%02d".format(m, r)
    }

    fun toGeoJson(survey: SurveyRecord): String {
        val features = JSONArray()
        survey.points.forEach { p ->
            features.put(
                JSONObject().apply {
                    put("type", "Feature")
                    put(
                        "geometry",
                        JSONObject().apply {
                            put("type", "Point")
                            put("coordinates", JSONArray().put(p.lon).put(p.lat))
                        }
                    )
                    put(
                        "properties",
                        JSONObject().apply {
                            put("timestampMs", p.timestampMs)
                            put("accuracyM", p.accuracyM.toDouble())
                            put("heardCount", p.heardCount)
                            put("heardNames", JSONArray(p.heardNames))
                        }
                    )
                }
            )
        }
        return JSONObject().apply {
            put("type", "FeatureCollection")
            put("features", features)
        }.toString(2)
    }
}
