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
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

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
    private const val NUM = "-?\\d{1,3}(?:\\.\\d+)?"
    private const val WHOLE = "(?!\\d|\\.\\d|\\.\\.|…)"
    private val PLACE_REGEX = Regex(
        "geo:$NUM,$NUM$WHOLE(?:;[A-Za-z-]+=[^;\\s]*)*|\\bm:$NUM,$NUM\\|[^|\\n]*\\|[A-Za-z]+|\\[(?:WAY|LOC)\\]$NUM,$NUM$WHOLE",
        RegexOption.IGNORE_CASE
    )
    private val PARTS_REGEX = Regex(
        "^geo:($NUM),($NUM)((?:;[A-Za-z-]+=[^;\\s]*)*)$|^m:($NUM),($NUM)\\|([^|\\n]*)\\|[A-Za-z]+$|^\\[(?:WAY|LOC)\\]($NUM),($NUM)$",
        RegexOption.IGNORE_CASE
    )

    private fun decimals(number: String): Int {
        val dot = number.indexOf('.')
        return if (dot < 0) 0 else number.length - dot - 1
    }

    fun placeOfMark(mark: String): PlaceMark? {
        val m = PARTS_REGEX.matchEntire(mark) ?: return null
        val (latText, lonText) = when {
            m.groupValues[1].isNotEmpty() -> m.groupValues[1] to m.groupValues[2]
            m.groupValues[4].isNotEmpty() -> m.groupValues[4] to m.groupValues[5]
            else -> m.groupValues[7] to m.groupValues[8]
        }
        val lat = latText.toDoubleOrNull() ?: return null
        val lon = lonText.toDoubleOrNull() ?: return null
        if (!lat.isFinite() || !lon.isFinite() || abs(lat) > 90.0 || abs(lon) > 180.0) return null
        var u: Double? = null
        val params = m.groupValues[3]
        if (params.isNotEmpty()) {
            for (param in params.split(';')) {
                val eq = param.indexOf('=')
                if (eq > 0) {
                    val key = param.substring(0, eq).lowercase(Locale.US)
                    val value = param.substring(eq + 1).toDoubleOrNull()
                    if (key == "u" && value != null && value >= 0.0) u = value
                }
            }
        }
        val fewest = min(decimals(latText), decimals(lonText))
        val cell = when {
            fewest <= 0 -> 100_000.0
            fewest == 1 -> 10_000.0
            fewest == 2 -> ROUGH_M.toDouble()
            else -> null
        }
        if (u == null && cell != null) u = cell
        val label = m.groupValues[6].trim()
        return PlaceMark(lat = lat, lon = lon, u = u, rough = u != null && u >= 500.0, label = label)
    }

    fun findPlaces(text: String): List<FoundPlace> {
        val out = ArrayList<FoundPlace>(2)
        for (m in PLACE_REGEX.findAll(text)) {
            val place = placeOfMark(m.value)
            if (place != null) {
                out.add(FoundPlace(m.range.first, m.range.last + 1, place))
            }
        }
        return out
    }

    fun placeMessage(text: String, from: Int = 0): PlaceMessageResult? {
        val found = findPlaces(text).filter { it.start >= from }
        if (found.size != 1) return null
        val f = found[0]
        val before = text.substring(0, f.start).trimEnd()
        val after = text.substring(f.end).trimStart()
        val caption = when {
            before.isNotEmpty() && after.isNotEmpty() -> "$before $after"
            before.isNotEmpty() -> before
            else -> after
        }
        return PlaceMessageResult(f.place, caption)
    }

    fun roughPoint(lat: Double, lon: Double): LatLon =
        LatLon(
            lat = String.format(Locale.US, "%.2f", lat).toDouble(),
            lon = String.format(Locale.US, "%.2f", lon).toDouble()
        )

    fun placeText(lat: Double, lon: Double, rough: Boolean, accuracy: Float? = null): String {
        if (rough) return String.format(Locale.US, "geo:%.2f,%.2f;u=%d", lat, lon, ROUGH_M)
        val u = if (accuracy != null && accuracy > 0f) ";u=${max(1, accuracy.roundToInt())}" else ""
        return String.format(Locale.US, "geo:%.5f,%.5f%s", lat, lon, u)
    }

    fun coordsText(lat: Double, lon: Double, rough: Boolean = false): String =
        if (rough) String.format(Locale.US, "%.2f, %.2f", lat, lon)
        else String.format(Locale.US, "%.5f, %.5f", lat, lon)

    private const val N = "(-?\\d+(?:\\.\\d+)?)"
    private val YANDEX_RE = Regex("[?&](?:ll|pt)=$N(?:,|%2C)$N", RegexOption.IGNORE_CASE)
    private val HASH_MAP_RE = Regex("#map=\\d+(?:\\.\\d+)?/$N/$N")
    private val OSM_MLAT_RE = Regex("[?&]mlat=$N&mlon=$N")
    private val AT_RE = Regex("@$N,$N")
    private val QUERY_RE = Regex("[?&](?:q|query|ll|daddr|destination)=$N(?:,|%2C)\\s*(?:\\+|%20)?$N", RegexOption.IGNORE_CASE)
    private val PLAIN_RE = Regex("^$N\\s*[,;\\s]\\s*$N$")
    private val COMMA_DEC_RE = Regex("^(-?\\d+,\\d+)\\s*[;,]?\\s+(-?\\d+,\\d+)$|^(-?\\d+,\\d+),\\s*(-?\\d+,\\d+)$")

    private fun onGlobe(lat: Double?, lon: Double?): LatLon? =
        if (lat != null && lon != null && lat.isFinite() && lon.isFinite() && abs(lat) <= 90.0 && abs(lon) <= 180.0) {
            LatLon(lat, lon)
        } else null

    /** Parses coordinates or map links (geo:, Yandex, Google, Apple, OSM, comma decimals). */
    fun pointFromText(text: String): LatLon? {
        val t = text.trim()
        if (t.isEmpty()) return null
        findPlaces(t).firstOrNull()?.let { return LatLon(it.place.lat, it.place.lon) }
        if (t.contains("yandex.", ignoreCase = true)) {
            YANDEX_RE.find(t)?.let { m ->
                return onGlobe(m.groupValues[2].toDoubleOrNull(), m.groupValues[1].toDoubleOrNull())
            }
        }
        HASH_MAP_RE.find(t)?.let { m ->
            return onGlobe(m.groupValues[1].toDoubleOrNull(), m.groupValues[2].toDoubleOrNull())
        }
        OSM_MLAT_RE.find(t)?.let { m ->
            return onGlobe(m.groupValues[1].toDoubleOrNull(), m.groupValues[2].toDoubleOrNull())
        }
        AT_RE.find(t)?.let { m ->
            return onGlobe(m.groupValues[1].toDoubleOrNull(), m.groupValues[2].toDoubleOrNull())
        }
        QUERY_RE.find(t)?.let { m ->
            return onGlobe(m.groupValues[1].toDoubleOrNull(), m.groupValues[2].toDoubleOrNull())
        }
        PLAIN_RE.matchEntire(t)?.let { m ->
            return onGlobe(m.groupValues[1].toDoubleOrNull(), m.groupValues[2].toDoubleOrNull())
        }
        COMMA_DEC_RE.matchEntire(t)?.let { m ->
            val (a, b) = if (m.groupValues[1].isNotEmpty()) {
                m.groupValues[1] to m.groupValues[2]
            } else {
                m.groupValues[3] to m.groupValues[4]
            }
            return onGlobe(a.replace(',', '.').toDoubleOrNull(), b.replace(',', '.').toDoubleOrNull())
        }
        return null
    }

    fun tileMetresPerPixel(lat: Double, zoom: Int): Double =
        (156_543.033_92 * cos(lat * PI / 180.0)) / 2.0.pow(zoom.toDouble())

    fun zoomToFit(lat: Double, metres: Double, px: Double): Int {
        val z = floor(ln((156_543.033_92 * cos(lat * PI / 180.0) * px) / max(1.0, metres)) / ln(2.0)).toInt()
        return z.coerceIn(2, 17)
    }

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
    val atMs: Long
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

object PhoneLocationStore {
    private val _state = MutableStateFlow(PhoneLocationState())
    val state: StateFlow<PhoneLocationState> = _state.asStateFlow()

    private var watchCount = 0
    private var activeListener: LocationListener? = null
    private var activeManager: LocationManager? = null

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

    private fun toFix(loc: Location): PhoneFix =
        PhoneFix(
            lat = loc.latitude,
            lon = loc.longitude,
            accuracy = if (loc.hasAccuracy()) loc.accuracy else 25f,
            atMs = if (loc.time > 0L) loc.time else System.currentTimeMillis()
        )

    @SuppressLint("MissingPermission")
    fun seedLastKnown(context: Context): PhoneFix? {
        if (!hasPermission(context)) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val candidates = listOf(
            LocationManager.FUSED_PROVIDER,
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER
        ).mapNotNull { provider ->
            runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
        }
        val best = candidates.maxByOrNull { it.time } ?: return null
        val fix = toFix(best)
        // Only treat lastKnown as immediate fix if reasonably fresh (< 5 min)
        if (System.currentTimeMillis() - fix.atMs <= 5 * 60_000L) {
            _state.value = PhoneLocationState(fix = fix, problem = null)
            return fix
        }
        return null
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
            _state.value = PhoneLocationState(fix = fix, problem = null)
            Result.success(fix)
        } else {
            _state.value = _state.value.copy(problem = LocateProblem.TIMEOUT)
            Result.failure(IllegalStateException(LocateProblem.TIMEOUT.name))
        }
    }

    @SuppressLint("MissingPermission")
    fun startWatch(context: Context): () -> Unit {
        watchCount += 1
        if (watchCount == 1 && hasPermission(context) && isLocationEnabled(context)) {
            val lm = context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            if (lm != null) {
                val listener = object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        _state.value = PhoneLocationState(fix = toFix(location), problem = null)
                    }
                    @Deprecated("Deprecated in Java")
                    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                    override fun onProviderEnabled(provider: String) {}
                    override fun onProviderDisabled(provider: String) {}
                }
                activeManager = lm
                activeListener = listener
                val providers = listOfNotNull(
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && lm.allProviders.contains(LocationManager.FUSED_PROVIDER)) LocationManager.FUSED_PROVIDER else null,
                    if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) LocationManager.GPS_PROVIDER else null,
                    if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) LocationManager.NETWORK_PROVIDER else null
                )
                for (p in providers) {
                    runCatching {
                        lm.requestLocationUpdates(p, 5_000L, 5f, listener, Looper.getMainLooper())
                    }
                }
            }
        }
        var released = false
        return {
            if (!released) {
                released = true
                watchCount = max(0, watchCount - 1)
                if (watchCount == 0) {
                    activeListener?.let { l -> runCatching { activeManager?.removeUpdates(l) } }
                    activeListener = null
                    activeManager = null
                }
            }
        }
    }
}
