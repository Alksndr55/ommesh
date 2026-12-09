package dev.cm4ker.meshnet.app.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import dev.cm4ker.meshnet.core.domainFindPlacesUtf16Json
import dev.cm4ker.meshnet.core.domainPlaceMessageJson
import dev.cm4ker.meshnet.core.domainPlaceOfMarkJson
import dev.cm4ker.meshnet.core.domainPlaceText
import dev.cm4ker.meshnet.core.domainPointFromTextJson
import dev.cm4ker.meshnet.core.domainRoughPointJson
import dev.cm4ker.meshnet.core.domainTextWithPlaces
import dev.cm4ker.meshnet.core.domainTileMetresPerPixel
import dev.cm4ker.meshnet.core.domainZoomToFit
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 1-to-1 port of `apps/web/src/lib/place.ts`, `placeDraft.ts`, and `phonePosition.ts`.
 */

const val ROUGH_M = 1000
const val FRESH_FIX_MS = 2L * 60_000L
const val GOOD_FIX_M = 100f

data class LatLon(val lat: Double, val lon: Double)

data class PlaceMark(
    val lat: Double,
    val lon: Double,
    val u: Double?,
    val rough: Boolean,
    val label: String
)

data class FoundPlace(
    val start: Int,
    val end: Int,
    val place: PlaceMark
)

data class PlaceMessageResult(
    val place: PlaceMark,
    val caption: String
)

enum class PlaceSource { PHONE, RADIO, POINT }

data class PlaceDraft(
    val source: PlaceSource,
    val lat: Double,
    val lon: Double,
    val accuracy: Float?,
    val rough: Boolean,
    val open: Boolean
) {
    fun sendsRough(): Boolean = rough && source != PlaceSource.POINT
    fun isReady(): Boolean = hasValidCoords(lat, lon)
    fun wireLine(): String = PlaceFormat.placeText(lat, lon, sendsRough(), if (source == PlaceSource.PHONE) accuracy else null)
}

fun hasValidCoords(lat: Double, lon: Double): Boolean =
    lat.isFinite() && lon.isFinite() &&
        abs(lat) <= 90.0 && abs(lon) <= 180.0 &&
        !(lat == 0.0 && lon == 0.0)

object PlaceFormat {
    private fun parsePlace(o: JSONObject): PlaceMark = PlaceMark(
        lat = o.getDouble("lat"),
        lon = o.getDouble("lon"),
        u = if (o.has("u") && !o.isNull("u")) o.optDouble("u") else null,
        rough = o.optBoolean("rough", false),
        label = o.optString("label", "")
    )

    fun placeOfMark(mark: String): PlaceMark? {
        val raw = domainPlaceOfMarkJson(mark) ?: return null
        return runCatching { parsePlace(JSONObject(raw)) }.getOrNull()
    }

    fun findPlaces(text: String): List<FoundPlace> {
        val raw = domainFindPlacesUtf16Json(text)
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = ArrayList<FoundPlace>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val pObj = o.optJSONObject("place") ?: continue
            out.add(FoundPlace(o.optInt("start"), o.optInt("end"), parsePlace(pObj)))
        }
        return out
    }

    fun placeMessage(text: String, from: Int = 0): PlaceMessageResult? {
        val raw = domainPlaceMessageJson(text, from.coerceAtLeast(0).toUInt()) ?: return null
        return runCatching {
            val o = JSONObject(raw)
            PlaceMessageResult(
                place = parsePlace(o.getJSONObject("place")),
                caption = o.optString("caption", "")
            )
        }.getOrNull()
    }

    fun textWithPlaces(text: String, fallbackLabel: String = "Точка"): String =
        domainTextWithPlaces(text, fallbackLabel)

    fun roughPoint(lat: Double, lon: Double): LatLon {
        val o = JSONObject(domainRoughPointJson(lat, lon))
        return LatLon(lat = o.getDouble("lat"), lon = o.getDouble("lon"))
    }

    fun placeText(lat: Double, lon: Double, rough: Boolean, accuracy: Float? = null): String =
        domainPlaceText(lat, lon, rough, accuracy?.toDouble())

    fun coordsText(lat: Double, lon: Double, rough: Boolean = false): String =
        if (rough) String.format(Locale.US, "%.2f, %.2f", lat, lon)
        else String.format(Locale.US, "%.5f, %.5f", lat, lon)

    /** Parses coordinates or map links (geo:, Yandex, Google, Apple, OSM, comma decimals). */
    fun pointFromText(text: String): LatLon? {
        val raw = domainPointFromTextJson(text) ?: return null
        return runCatching {
            val o = JSONObject(raw)
            LatLon(lat = o.getDouble("lat"), lon = o.getDouble("lon"))
        }.getOrNull()
    }

    fun tileMetresPerPixel(lat: Double, zoom: Int): Double =
        domainTileMetresPerPixel(lat, zoom.toDouble())

    fun tileMetresPerPixel(lat: Double, zoom: Double): Double =
        domainTileMetresPerPixel(lat, zoom)

    fun zoomToFit(lat: Double, metres: Double, px: Double): Int =
        domainZoomToFit(lat, metres, px).toInt()

    fun firstSource(
        fix: PhoneFix?,
        canLocate: Boolean,
        radio: LatLon?,
        radioGps: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): PlaceSource? {
        if (canLocate && fix != null && nowMs - fix.atMs <= FRESH_FIX_MS && fix.accuracy <= GOOD_FIX_M) {
            return PlaceSource.PHONE
        }
        if (radio != null && radioGps) return PlaceSource.RADIO
        if (canLocate) return PlaceSource.PHONE
        if (radio != null) return PlaceSource.RADIO
        return null
    }
}

/* ---------- Persisted PlaceDraftStore (per radio + conversation) ---------- */

object PlaceDraftStore {
    private const val PREFS_NAME = "ommesh_place_drafts"
    private const val KEY_DRAFTS = "drafts_json"
    private const val KEY_ROUGH = "rough_json"

    private val _drafts = MutableStateFlow<Map<String, PlaceDraft>>(emptyMap())
    val drafts: StateFlow<Map<String, PlaceDraft>> = _drafts.asStateFlow()
    private val roughBy = HashMap<String, Boolean>()
    @Volatile
    private var loaded = false

    private fun slot(radioKey: String, conversationId: String) = "$radioKey/$conversationId"

    fun ensureLoaded(context: Context) {
        if (loaded) return
        val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val map = HashMap<String, PlaceDraft>()
        runCatching {
            val raw = p.getString(KEY_DRAFTS, null) ?: return@runCatching
            val obj = JSONObject(raw)
            for (k in obj.keys()) {
                val item = obj.optJSONObject(k) ?: continue
                val src = runCatching { PlaceSource.valueOf(item.optString("source")) }.getOrNull() ?: continue
                map[k] = PlaceDraft(
                    source = src,
                    lat = item.optDouble("lat", 0.0),
                    lon = item.optDouble("lon", 0.0),
                    accuracy = if (item.isNull("accuracy")) null else item.optDouble("accuracy").toFloat(),
                    rough = item.optBoolean("rough", false),
                    open = item.optBoolean("open", false)
                )
            }
        }
        runCatching {
            val raw = p.getString(KEY_ROUGH, null) ?: return@runCatching
            val obj = JSONObject(raw)
            for (k in obj.keys()) {
                roughBy[k] = obj.optBoolean(k, false)
            }
        }
        _drafts.value = map
        loaded = true
    }

    fun get(context: Context, radioKey: String, conversationId: String): PlaceDraft? {
        ensureLoaded(context)
        return _drafts.value[slot(radioKey, conversationId)]
    }

    fun set(context: Context, radioKey: String, conversationId: String, draft: PlaceDraft?) {
        ensureLoaded(context)
        val key = slot(radioKey, conversationId)
        val cur = _drafts.value
        if (cur[key] == draft) return
        val next = if (draft != null) cur + (key to draft) else cur - key
        _drafts.value = next
        persistDrafts(context, next)
    }

    fun update(context: Context, radioKey: String, conversationId: String, transform: (PlaceDraft) -> PlaceDraft) {
        val current = get(context, radioKey, conversationId) ?: return
        set(context, radioKey, conversationId, transform(current))
    }

    fun startsRough(context: Context, radioKey: String, conversationId: String, many: Boolean): Boolean {
        ensureLoaded(context)
        return roughBy[slot(radioKey, conversationId)] ?: many
    }

    fun rememberRough(context: Context, radioKey: String, conversationId: String, rough: Boolean) {
        ensureLoaded(context)
        val key = slot(radioKey, conversationId)
        if (roughBy[key] == rough) return
        roughBy[key] = rough
        val obj = JSONObject()
        for ((k, v) in roughBy) obj.put(k, v)
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ROUGH, obj.toString())
            .apply()
    }

    private fun persistDrafts(context: Context, map: Map<String, PlaceDraft>) {
        val obj = JSONObject()
        for ((k, d) in map) {
            obj.put(
                k,
                JSONObject()
                    .put("source", d.source.name)
                    .put("lat", d.lat)
                    .put("lon", d.lon)
                    .put("accuracy", d.accuracy?.toDouble() ?: JSONObject.NULL)
                    .put("rough", d.rough)
                    .put("open", d.open)
            )
        }
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DRAFTS, obj.toString())
            .apply()
    }
}

/* ---------- Native Android Phone Location Service (LocationManager) ---------- */

data class PhoneFix(
    val lat: Double,
    val lon: Double,
    val accuracy: Float,
    val atMs: Long,
    val bearingDeg: Double? = null,
    val speedMps: Float? = null,
    val provider: String? = null
)

enum class LocateProblem { DENIED, OFF, TIMEOUT, UNAVAILABLE }

data class PhoneLocationState(
    val fix: PhoneFix? = null,
    val problem: LocateProblem? = null
)

fun locateErrorMessageRu(problem: LocateProblem?): String = when (problem) {
    LocateProblem.DENIED -> "Нет доступа к местоположению. Его можно дать Ommesh в настройках телефона."
    LocateProblem.OFF -> "Геолокация на телефоне выключена."
    LocateProblem.TIMEOUT -> "Телефон не нашёл, где он. Попробуйте под открытым небом."
    else -> "Это устройство не сообщает, где оно"
}

private const val FIX_STALE_MS = 15_000L
private const val GPS_HOLD_OVER_FUSED_MS = 8_000L
private const val MAX_PLAUSIBLE_SPEED_MPS = 85.0

private fun providerRank(provider: String?): Int = when (provider?.lowercase(Locale.ROOT)) {
    LocationManager.GPS_PROVIDER -> 2
    LocationManager.FUSED_PROVIDER -> 1
    LocationManager.NETWORK_PROVIDER -> 0
    else -> 1
}

/**
 * Decides whether a new [candidate] fix should replace [current].
 * Prevents multi-provider ping-pong (e.g. coarse Wi-Fi/cell network fixes interleaving
 * between 1 Hz GPS fixes while driving) and drops out-of-order or teleporting spikes.
 */
fun shouldAcceptPhoneFix(candidate: PhoneFix, current: PhoneFix?): Boolean {
    if (!hasValidCoords(candidate.lat, candidate.lon)) return false
    if (!candidate.accuracy.isFinite() || candidate.accuracy <= 0f) return false
    if (current == null) return true

    val ageDiffMs = candidate.atMs - current.atMs
    // Reject out-of-order fixes arriving from a slower provider.
    if (ageDiffMs < -500L) return false
    // Once the current fix is stale, take any valid newer fix.
    if (ageDiffMs > FIX_STALE_MS) return true

    val candRank = providerRank(candidate.provider)
    val currRank = providerRank(current.provider)
    val sameProvider = candidate.provider != null && candidate.provider == current.provider

    // Reject impossible cell/Wi-Fi teleport spikes when accuracy is coarse.
    if (ageDiffMs in 1L..4_999L && candidate.accuracy > 15f) {
        val distM = geoDistanceMeters(current.lat, current.lon, candidate.lat, candidate.lon)
        if (distM / (ageDiffMs / 1000.0) > MAX_PLAUSIBLE_SPEED_MPS) return false
    }

    if (sameProvider) {
        // Ignore transient accuracy blowups while a recent accurate fix from the same provider exists.
        if (ageDiffMs < 10_000L && candidate.accuracy > max(current.accuracy * 3f, 60f)) return false
        return true
    }

    // Lower-ranked provider (e.g. network vs gps/fused, or fused vs active gps):
    // do not let it interleave while the higher-ranked provider is actively delivering accurate fixes.
    if (candRank < currRank) {
        val holdWindowMs = if (candRank == 0) FIX_STALE_MS else GPS_HOLD_OVER_FUSED_MS
        if (ageDiffMs < holdWindowMs && current.accuracy <= 35f && candidate.accuracy >= current.accuracy * 0.5f) {
            return false
        }
        return candidate.accuracy <= current.accuracy + 15f || ageDiffMs >= holdWindowMs
    }

    // Higher-ranked or equal different provider: take it if monotonic and reasonably accurate.
    if (ageDiffMs < 0L) return false
    return candidate.accuracy <= max(current.accuracy * 2f, 35f) || ageDiffMs > 6_000L
}

object PhoneLocationStore {
    private val _state = MutableStateFlow(PhoneLocationState())
    val state: StateFlow<PhoneLocationState> = _state.asStateFlow()

    private var watchCount = 0
    private var highFreqCount = 0
    private var currentHighFreq = false
    private var activeListener: LocationListener? = null
    private var activeManager: LocationManager? = null
    private var activeContext: Context? = null

    fun hasPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    fun isLocationEnabled(context: Context): Boolean {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lm.isLocationEnabled
        } else {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }
    }

    fun noteProblem(problem: LocateProblem) {
        _state.value = _state.value.copy(problem = problem)
    }

    private fun toFix(loc: Location): PhoneFix {
        val speed = if (loc.hasSpeed() && loc.speed.isFinite() && loc.speed >= 0f) loc.speed else null
        val bearingTrusted = loc.provider != LocationManager.NETWORK_PROVIDER &&
            loc.hasBearing() &&
            loc.bearing.isFinite() &&
            (speed == null || speed >= 1.5f) &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !loc.hasBearingAccuracy() || loc.bearingAccuracyDegrees <= 45f)
        val bearing = if (bearingTrusted) ((loc.bearing.toDouble() % 360.0) + 360.0) % 360.0 else null
        return PhoneFix(
            lat = loc.latitude,
            lon = loc.longitude,
            accuracy = if (loc.hasAccuracy() && loc.accuracy > 0f) loc.accuracy else 25f,
            atMs = if (loc.time > 0L) loc.time else System.currentTimeMillis(),
            bearingDeg = bearing,
            speedMps = speed,
            provider = loc.provider
        )
    }

    @SuppressLint("MissingPermission")
    fun seedLastKnown(context: Context): PhoneFix? {
        if (!hasPermission(context)) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val nowMs = System.currentTimeMillis()
        val candidates = listOf(
            LocationManager.FUSED_PROVIDER,
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER
        ).mapNotNull { provider ->
            runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
        }.map(::toFix).filter { nowMs - it.atMs <= 5 * 60_000L }.sortedBy { it.atMs }
        var best: PhoneFix? = null
        for (c in candidates) {
            if (shouldAcceptPhoneFix(c, best)) best = c
        }
        if (best != null && shouldAcceptPhoneFix(best, _state.value.fix)) {
            _state.value = PhoneLocationState(fix = best, problem = null)
        }
        return best
    }

    @SuppressLint("MissingPermission")
    suspend fun locateOnce(context: Context, timeoutMs: Long = 25_000L): Result<PhoneFix> {
        if (!hasPermission(context)) {
            _state.value = _state.value.copy(problem = LocateProblem.DENIED)
            return Result.failure(IllegalStateException(LocateProblem.DENIED.name))
        }
        if (!isLocationEnabled(context)) {
            _state.value = _state.value.copy(problem = LocateProblem.OFF)
            return Result.failure(IllegalStateException(LocateProblem.OFF.name))
        }
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: run {
                _state.value = _state.value.copy(problem = LocateProblem.UNAVAILABLE)
                return Result.failure(IllegalStateException(LocateProblem.UNAVAILABLE.name))
            }

        // Fast-path: fresh last-known fix (< 30s)
        seedLastKnown(context)?.let { fresh ->
            if (System.currentTimeMillis() - fresh.atMs <= 30_000L) {
                return Result.success(fresh)
            }
        }

        val providers = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && lm.allProviders.contains(LocationManager.FUSED_PROVIDER)) {
                add(LocationManager.FUSED_PROVIDER)
            }
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) add(LocationManager.GPS_PROVIDER)
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) add(LocationManager.NETWORK_PROVIDER)
        }
        if (providers.isEmpty()) {
            _state.value = _state.value.copy(problem = LocateProblem.OFF)
            return Result.failure(IllegalStateException(LocateProblem.OFF.name))
        }

        val loc = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Location?> { cont: CancellableContinuation<Location?> ->
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        runCatching { lm.removeUpdates(this) }
                        if (cont.isActive) cont.resume(location)
                    }
                    @Suppress("OVERRIDE_DEPRECATION")
                    @Deprecated("Deprecated in Java")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                    override fun onProviderEnabled(provider: String) {}
                    override fun onProviderDisabled(provider: String) {}
                }
                for (p in providers) {
                    runCatching {
                        lm.requestLocationUpdates(p, 1000L, 0f, listener, Looper.getMainLooper())
                    }
                }
                cont.invokeOnCancellation {
                    runCatching { lm.removeUpdates(listener) }
                }
            }
        }
        return if (loc != null) {
            val fix = toFix(loc)
            if (shouldAcceptPhoneFix(fix, _state.value.fix)) {
                _state.value = PhoneLocationState(fix = fix, problem = null)
            }
            Result.success(_state.value.fix ?: fix)
        } else {
            _state.value = _state.value.copy(problem = LocateProblem.TIMEOUT)
            Result.failure(IllegalStateException(LocateProblem.TIMEOUT.name))
        }
    }

    @SuppressLint("MissingPermission")
    private fun bindWatcher(context: Context, highFrequency: Boolean) {
        activeListener?.let { l -> runCatching { activeManager?.removeUpdates(l) } }
        activeListener = null
        activeManager = null
        if (!hasPermission(context) || !isLocationEnabled(context)) return
        val lm = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                val fix = toFix(location)
                if (shouldAcceptPhoneFix(fix, _state.value.fix)) {
                    _state.value = PhoneLocationState(fix = fix, problem = null)
                }
            }
            @Suppress("OVERRIDE_DEPRECATION")
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        activeManager = lm
        activeListener = listener
        currentHighFreq = highFrequency
        val minTimeMs = if (highFrequency) 1_000L else 5_000L
        val minDistM = if (highFrequency) 0f else 5f
        val providers = listOfNotNull(
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) LocationManager.GPS_PROVIDER else null,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && lm.allProviders.contains(LocationManager.FUSED_PROVIDER)) LocationManager.FUSED_PROVIDER else null,
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) LocationManager.NETWORK_PROVIDER else null
        )
        for (p in providers) {
            runCatching {
                lm.requestLocationUpdates(p, minTimeMs, minDistM, listener, Looper.getMainLooper())
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun startWatch(context: Context, highFrequency: Boolean = false): () -> Unit {
        val appCtx = context.applicationContext
        activeContext = appCtx
        watchCount += 1
        if (highFrequency) highFreqCount += 1
        val wantHighFreq = highFreqCount > 0
        if (activeListener == null || currentHighFreq != wantHighFreq) {
            bindWatcher(appCtx, wantHighFreq)
        }
        var released = false
        return {
            if (!released) {
                released = true
                watchCount = max(0, watchCount - 1)
                if (highFrequency) highFreqCount = max(0, highFreqCount - 1)
                if (watchCount == 0) {
                    activeListener?.let { l -> runCatching { activeManager?.removeUpdates(l) } }
                    activeListener = null
                    activeManager = null
                    currentHighFreq = false
                } else {
                    val stillHigh = highFreqCount > 0
                    if (currentHighFreq != stillHigh) {
                        activeContext?.let { ctx -> bindWatcher(ctx, stillHigh) }
                    }
                }
            }
        }
    }
}

/* ---------- Geo math matching apps/web/src/lib/geo.ts ---------- */

private const val EARTH_RADIUS_M = 6_371_000.0
private const val COURSE_SPEED_MPS = 2.0
private const val COURSE_STALE_MS = 20_000L

fun geoDistanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2.0).let { it * it } +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2.0).let { it * it }
    return 2.0 * EARTH_RADIUS_M * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
}

fun geoBearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val phi1 = Math.toRadians(lat1)
    val phi2 = Math.toRadians(lat2)
    val dLam = Math.toRadians(lon2 - lon1)
    val y = sin(dLam) * cos(phi2)
    val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLam)
    return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
}

data class ScaleBarSpec(val metres: Double, val px: Int)

/** The longest round length (1, 2 or 5 times a power of ten) a map scale of `maxPx` can show. */
fun geoScaleBar(metresPerPx: Double, maxPx: Double): ScaleBarSpec {
    if (!metresPerPx.isFinite() || metresPerPx <= 0.0 || maxPx <= 0.0) return ScaleBarSpec(100.0, 48)
    val most = metresPerPx * maxPx
    val ten = 10.0.pow(floor(log10(most)))
    val metres = ten * when {
        most >= 5.0 * ten -> 5.0
        most >= 2.0 * ten -> 2.0
        else -> 1.0
    }
    return ScaleBarSpec(metres = metres, px = (metres / metresPerPx).roundToInt().coerceAtLeast(1))
}

data class CourseAnchor(val lat: Double, val lon: Double, val atMs: Long)

data class CourseStep(
    val from: CourseAnchor,
    val course: Double?,
    val moving: Boolean
)

private const val COURSE_MIN_STEP_M = 12.0
private const val COURSE_MAX_ACCURACY_M = 45.0
private const val COURSE_DEADBAND_DEG = 2.5

/**
 * Shortest-arc circular exponential smoothing for compass bearings in degrees `[0, 360)`.
 * Damps small GPS jitter with a deadband and gentle weight while still following real turns.
 */
fun smoothBearingDeg(previous: Double?, target: Double, alpha: Double? = null): Double {
    val normTarget = ((target % 360.0) + 360.0) % 360.0
    if (previous == null || !previous.isFinite()) return normTarget
    val normPrev = ((previous % 360.0) + 360.0) % 360.0
    var delta = normTarget - normPrev
    if (delta > 180.0) delta -= 360.0
    if (delta < -180.0) delta += 360.0
    val absDelta = abs(delta)
    if (absDelta < COURSE_DEADBAND_DEG) return normPrev
    val weight = (alpha ?: when {
        absDelta < 25.0 -> 0.28
        absDelta < 60.0 -> 0.38
        else -> 0.48
    }).coerceIn(0.0, 1.0)
    return (((normPrev + delta * weight) % 360.0) + 360.0) % 360.0
}

/**
 * Computes smoothed heading clockwise from north once the phone moves at least
 * `max(12m, accuracy * 0.8)` at >= 2 m/s (or reports reliable GNSS Doppler speed/bearing);
 * keeps the prior course when stopped or on rough fixes so the map never spins at a light.
 */
fun geoCourseStep(
    from: CourseAnchor?,
    fix: PhoneFix,
    kept: Double?
): CourseStep {
    val here = CourseAnchor(fix.lat, fix.lon, fix.atMs)
    if (from == null) return CourseStep(from = here, course = kept, moving = false)
    if (!fix.accuracy.isFinite() || fix.accuracy > COURSE_MAX_ACCURACY_M) {
        return CourseStep(
            from = if (fix.atMs - from.atMs > COURSE_STALE_MS) here else from,
            course = kept,
            moving = false
        )
    }
    val metres = geoDistanceMeters(from.lat, from.lon, fix.lat, fix.lon)
    val seconds = (fix.atMs - from.atMs) / 1000.0
    val minStepM = max(COURSE_MIN_STEP_M, fix.accuracy.toDouble() * 0.8)
    val hasHardwareCourse = fix.bearingDeg != null &&
        fix.speedMps != null &&
        fix.speedMps >= COURSE_SPEED_MPS &&
        fix.accuracy <= 25f

    if (metres < minStepM) {
        if (hasHardwareCourse) {
            return CourseStep(
                from = if (fix.atMs - from.atMs > COURSE_STALE_MS) here else from,
                course = smoothBearingDeg(kept, fix.bearingDeg!!),
                moving = true
            )
        }
        return CourseStep(
            from = if (fix.atMs - from.atMs > COURSE_STALE_MS) here else from,
            course = kept,
            moving = false
        )
    }
    if (seconds <= 0.0 || metres / seconds < COURSE_SPEED_MPS) {
        return CourseStep(from = here, course = kept, moving = false)
    }
    if (fix.speedMps != null && fix.speedMps < 1.2f && metres < max(25.0, fix.accuracy.toDouble() * 1.5)) {
        return CourseStep(from = here, course = kept, moving = false)
    }
    val geoCourse = geoBearingDeg(from.lat, from.lon, fix.lat, fix.lon)
    val rawCourse = if (hasHardwareCourse) {
        // Blend displacement bearing with hardware Doppler bearing so single-fix lateral noise is cancelled.
        smoothBearingDeg(geoCourse, fix.bearingDeg!!, alpha = 0.5)
    } else {
        geoCourse
    }
    return CourseStep(
        from = here,
        course = smoothBearingDeg(kept, rawCourse),
        moving = true
    )
}
