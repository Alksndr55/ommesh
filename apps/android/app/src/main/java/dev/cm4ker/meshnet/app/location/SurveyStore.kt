package dev.cm4ker.meshnet.app.location

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import dev.cm4ker.meshnet.app.R
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.service.MeshRelayService
import dev.cm4ker.meshnet.app.session.OmmeshController
import dev.cm4ker.meshnet.app.session.RadioSessionManager
import dev.cm4ker.meshnet.app.session.SurveyAskOutcome
import dev.cm4ker.meshnet.app.session.SurveyCheckOutcome
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.core.domainCoverageCellOfJson
import dev.cm4ker.meshnet.core.domainCoverageTilesAtJson
import kotlin.math.cos
import kotlin.math.pow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 1-to-1 port of `apps/web/src/lib/surveyData.ts`, `apps/web/src/lib/survey.ts`,
 * and `apps/web/src/lib/chime.ts`, backed by Rust [dev.cm4ker.meshnet.core.Session]
 * prefix-only repeater discover asks, one-hop trace checks, and [MeshRelayService]
 * background location notification.
 */

const val SURVEY_PING_EVERY_MS = 30_000L
const val SURVEY_MOVE_M = 50.0
const val SURVEY_FIX_M = 50.0
const val SURVEY_FIX_AGE_MS = 20_000L
const val SURVEY_CHECK_MOVE_M = 150.0
const val SURVEY_CHECK_EVERY_MS = 10_000L
const val SURVEY_CHECK_RETRY_MS = 3_000L
const val SURVEY_CHECK_BEFORE_ASK_MS = 3_000L
const val SURVEY_LISTEN_MS = 10_000L
const val SURVEY_ASK_LIMIT = 4
const val SURVEY_ASK_WINDOW_MS = 120_000L

data class SurveyReply(
    val key: String,
    val us: Double,
    val them: Double,
    val rssi: Int? = null
)

data class SurveyPoint(
    val at: Long,
    val lat: Double,
    val lon: Double,
    val accuracy: Double,
    val replies: List<SurveyReply> = emptyList(),
    val check: Boolean = false
)

data class SurveyNode(
    val name: String,
    val lat: Double?,
    val lon: Double?
)

data class SurveySent(
    val at: Long,
    val points: Int,
    val by: String? = null
)

data class SurveyRecord(
    val id: String,
    val radio: String,
    val startedAt: Long,
    val endedAt: Long? = null,
    val points: List<SurveyPoint> = emptyList(),
    val nodes: Map<String, SurveyNode> = emptyMap(),
    val sent: Map<String, SurveySent> = emptyMap()
)

enum class SurveyPhase { GPS, LISTENING, WAIT, STILL, OFFLINE }

enum class SurveyStep { GPS, WAIT, STILL, PING }

data class SurveyPauseNotice(
    val ms: Long,
    val until: Long
)

data class SurveyRun(
    val id: String,
    val phase: SurveyPhase,
    val lastPingAt: Long? = null,
    val paused: SurveyPauseNotice? = null,
    val unattended: Boolean = true
)

enum class SurveyView { RUN, LIST, SUMMARY, EXPORT }

data class SurveyToolState(
    val view: SurveyView,
    val id: String? = null,
    val point: Int? = null,
    val only: String? = null
)

data class SurveyStats(
    val ms: Long,
    val km: Double,
    val points: Int,
    val answered: Int
)

data class SurveyRepeaterRow(
    val key: String,
    val count: Int,
    val best: SurveyReply
)

data class SurveyHexCell(
    val key: String,
    val r: Long,
    val c: Long,
    val lat: Double,
    val lon: Double,
    val mx: Double = unitMercatorX(lon),
    val my: Double = unitMercatorY(lat),
    val invCosLat: Float = hexInvCosLat(lat)
)

data class SurveyHexTile(
    val key: String,
    val r: Long,
    val c: Long,
    val lat: Double,
    val lon: Double,
    val tone: CoverageTone,
    val mx: Double = unitMercatorX(lon),
    val my: Double = unitMercatorY(lat),
    val invCosLat: Float = hexInvCosLat(lat)
)

data class SurveyState(
    val radio: String? = null,
    val list: List<SurveyRecord> = emptyList(),
    val run: SurveyRun? = null,
    val soundEnabled: Boolean = true,
    val signEnabled: Boolean = false,
    val holdUsed: Boolean = false
)

/** Quality bucket from SNR, matching `apps/web/src/lib/los.ts#quality` (`>= 0` good, `>= -5` fair, else weak). */
fun snrQualityTone(snr: Double): CoverageTone = when {
    snr >= 0.0 -> CoverageTone.GOOD
    snr >= -5.0 -> CoverageTone.FAIR
    else -> CoverageTone.WEAK
}

/** How well a repeater and the radio hear each other: the worse of the two ways. */
fun replyScore(reply: SurveyReply): Double = min(reply.us, reply.them)

/** The answer that makes the point: the repeater that both hears us and is heard best. */
fun bestReply(point: SurveyPoint): SurveyReply? {
    var best: SurveyReply? = null
    for (reply in point.replies) {
        if (best == null || replyScore(reply) > replyScore(best)) best = reply
    }
    return best
}

/** A point's colour: green means a message would go both ways from there, grey that nobody answered. */
fun pointTone(point: SurveyPoint): CoverageTone {
    val best = bestReply(point)
    return if (best != null) snrQualityTone(replyScore(best)) else CoverageTone.NONE
}

/**
 * The point's colour with one repeater picked (`only != null`): its own answer tone, or `null` ("off")
 * when that repeater did not answer at this point.
 */
fun toneFor(point: SurveyPoint, only: String?): CoverageTone? {
    if (only.isNullOrEmpty()) return pointTone(point)
    val reply = point.replies.firstOrNull { it.key.equals(only, ignoreCase = true) } ?: return null
    return snrQualityTone(replyScore(reply))
}

fun surveyOnMap(survey: SurveyRecord): Boolean = survey.sent.isNotEmpty()

/** What the survey does now: wait for a good fix, wait out the half minute, wait for motion, or ask. */
fun surveyStep(
    now: Long,
    fix: PhoneFix?,
    lastPingAt: Long?,
    last: SurveyPoint?
): SurveyStep {
    if (fix == null || fix.accuracy > SURVEY_FIX_M || now - fix.atMs > SURVEY_FIX_AGE_MS) {
        return SurveyStep.GPS
    }
    if (lastPingAt != null && now - lastPingAt < SURVEY_PING_EVERY_MS) {
        return SurveyStep.WAIT
    }
    if (last != null && geoDistanceMeters(last.lat, last.lon, fix.lat, fix.lon) < SURVEY_MOVE_M) {
        return SurveyStep.STILL
    }
    return SurveyStep.PING
}

/** Whether a 1-hop trace check is due between asks. */
fun checkDue(
    now: Long,
    fix: PhoneFix?,
    lastPingAt: Long?,
    last: SurveyPoint?,
    nextAt: Long?
): Boolean {
    if (fix == null || fix.accuracy > SURVEY_FIX_M || now - fix.atMs > SURVEY_FIX_AGE_MS) return false
    if (lastPingAt == null || now - lastPingAt >= SURVEY_PING_EVERY_MS - SURVEY_CHECK_BEFORE_ASK_MS) return false
    if (nextAt == null || now < nextAt || last == null) return false
    return geoDistanceMeters(last.lat, last.lon, fix.lat, fix.lon) >= SURVEY_CHECK_MOVE_M
}

/** Repeaters to check in turn after an ask: best-scored both ways first. */
fun checkTurn(point: SurveyPoint): List<String> =
    point.replies.sortedByDescending { replyScore(it) }.map { it.key }

/** The last point that was a discover ask (a check only adds a dot to the map). */
fun lastAsk(points: List<SurveyPoint>): SurveyPoint? =
    points.lastOrNull { !it.check }

fun lastAskIndex(points: List<SurveyPoint>): Int =
    points.indexOfLast { !it.check }

/** Remaining metres from the last point before the next ask is due. */
fun metresToGo(fix: PhoneFix?, last: SurveyPoint?): Int? {
    if (fix == null || last == null) return null
    val moved = geoDistanceMeters(last.lat, last.lon, fix.lat, fix.lon)
    return max(0.0, SURVEY_MOVE_M - moved).roundToInt()
}

fun surveyStats(survey: SurveyRecord, now: Long = System.currentTimeMillis()): SurveyStats {
    var metres = 0.0
    val pts = survey.points
    for (i in 1 until pts.size) {
        metres += geoDistanceMeters(pts[i - 1].lat, pts[i - 1].lon, pts[i].lat, pts[i].lon)
    }
    return SurveyStats(
        ms = max(0L, (survey.endedAt ?: now) - survey.startedAt),
        km = metres / 1000.0,
        points = pts.size,
        answered = pts.count { it.replies.isNotEmpty() }
    )
}

fun surveyRepeaterRows(survey: SurveyRecord): List<SurveyRepeaterRow> {
    val byKey = LinkedHashMap<String, Pair<Int, SurveyReply>>()
    for (point in survey.points) {
        for (reply in point.replies) {
            val prev = byKey[reply.key]
            if (prev == null) {
                byKey[reply.key] = 1 to reply
            } else {
                val best = if (replyScore(reply) > replyScore(prev.second)) reply else prev.second
                byKey[reply.key] = (prev.first + 1) to best
            }
        }
    }
    return byKey.entries
        .map { (k, v) -> SurveyRepeaterRow(key = k, count = v.first, best = v.second) }
        .sortedWith(
            compareByDescending<SurveyRepeaterRow> { it.count }
                .thenByDescending { replyScore(it.best) }
        )
}

fun surveyNodeName(
    key: String,
    contactsByKey: Map<String, ContactRecord>,
    survey: SurveyRecord? = null
): String {
    val lc = key.lowercase()
    val live = contactsByKey[lc]?.name?.takeIf { it.isNotBlank() }
        ?: contactsByKey.values.firstOrNull { it.publicKey.lowercase().startsWith(lc) }?.name?.takeIf { it.isNotBlank() }
    if (live != null) return live
    val kept = survey?.nodes?.get(lc)?.name?.takeIf { it.isNotBlank() }
        ?: survey?.nodes?.entries?.firstOrNull { it.key.lowercase().startsWith(lc) }?.value?.name?.takeIf { it.isNotBlank() }
    if (kept != null) return kept
    return OmmeshI18n.t("tools.hears.repeater", "id" to key.take(8))
}

fun withSurveyPoints(
    survey: SurveyRecord,
    points: List<SurveyPoint>,
    contactsByKey: Map<String, ContactRecord>
): SurveyRecord {
    if (points.isEmpty()) return survey
    val nodes = HashMap(survey.nodes)
    for (point in points) {
        for (reply in point.replies) {
            val lc = reply.key.lowercase()
            val c = contactsByKey[lc]
                ?: contactsByKey.values.firstOrNull { it.publicKey.lowercase().startsWith(lc) }
            if (c != null) {
                nodes[lc] = SurveyNode(
                    name = c.name,
                    lat = c.lat.takeIf { hasValidCoords(c.lat, c.lon) },
                    lon = c.lon.takeIf { hasValidCoords(c.lat, c.lon) }
                )
            } else if (!nodes.containsKey(lc)) {
                nodes[lc] = SurveyNode(name = "", lat = null, lon = null)
            }
        }
    }
    return survey.copy(points = survey.points + points, nodes = nodes)
}

/** Rust-backed UTM honeycomb grid helpers matching `apps/web/src/lib/coverage/tiles.ts`. */
object SurveyHexGrid {
    private val CELL_LEVELS = doubleArrayOf(200.0, 400.0, 800.0, 1600.0, 3200.0, 6400.0)
    private const val MIN_CELL_DP = 24.0
    private const val EQUATOR_M_PER_PX = 156_543.03392

    /** Zero-FFI equivalent of `domainCoverageLevelAt(mapZoom, lat)` for 120fps draw loops. */
    fun levelAt(mapZoom: Double, lat: Double): Double {
        val mPerDp = (EQUATOR_M_PER_PX * abs(cos(Math.toRadians(lat))).coerceAtLeast(0.05)) / 2.0.pow(mapZoom)
        val minM = MIN_CELL_DP * mPerDp
        for (size in CELL_LEVELS) {
            if (size >= minM) return size
        }
        return CELL_LEVELS.last()
    }

    fun cellOf(lat: Double, lon: Double, sizeM: Double): SurveyHexCell? {
        val raw = domainCoverageCellOfJson(lat, lon, sizeM)
        return runCatching {
            val o = JSONObject(raw)
            SurveyHexCell(
                key = o.getString("key"),
                r = o.getLong("r"),
                c = o.getLong("c"),
                lat = o.getDouble("lat"),
                lon = o.getDouble("lon")
            )
        }.getOrNull()
    }

    fun tilesAt(points: List<SurveyPoint>, only: String?, sizeM: Double): List<SurveyHexTile> {
        if (points.isEmpty()) return emptyList()
        val arr = JSONArray()
        for (p in points) {
            val tone = toneFor(p, only) ?: continue
            arr.put(
                JSONObject()
                    .put("lat", p.lat)
                    .put("lon", p.lon)
                    .put(
                        "tone",
                        when (tone) {
                            CoverageTone.GOOD -> "good"
                            CoverageTone.FAIR -> "fair"
                            CoverageTone.WEAK -> "weak"
                            CoverageTone.NONE -> "none"
                        }
                    )
            )
        }
        if (arr.length() == 0) return emptyList()
        val raw = domainCoverageTilesAtJson(arr.toString(), sizeM)
        return runCatching {
            val outArr = JSONArray(raw)
            val list = ArrayList<SurveyHexTile>(outArr.length())
            for (i in 0 until outArr.length()) {
                val o = outArr.optJSONObject(i) ?: continue
                val tone = when (o.optString("tone")) {
                    "good" -> CoverageTone.GOOD
                    "fair" -> CoverageTone.FAIR
                    "weak" -> CoverageTone.WEAK
                    "none" -> CoverageTone.NONE
                    else -> continue
                }
                list.add(
                    SurveyHexTile(
                        key = o.getString("key"),
                        r = o.getLong("r"),
                        c = o.getLong("c"),
                        lat = o.getDouble("lat"),
                        lon = o.getDouble("lon"),
                        tone = tone
                    )
                )
            }
            list
        }.getOrDefault(emptyList())
    }
}

/** Russian plural helper matching `i18n/ru/tools.json`. */
fun ruPlural(n: Int, one: String, few: String, many: String): String {
    val mod100 = abs(n) % 100
    val mod10 = abs(n) % 10
    return when {
        mod100 in 11..14 -> many
        mod10 == 1 -> one
        mod10 in 2..4 -> few
        else -> many
    }
}

fun formatSurveyPointsRu(count: Int): String =
    OmmeshI18n.t("tools.survey.points", count = count)

fun formatSignedSnrRu(snr: Double): String {
    val raw = String.format(Locale.US, "%.2f", abs(snr))
    val trimmed = if (raw.endsWith("0")) raw.dropLast(1) else raw
    val sign = when {
        snr > 0.0 -> "+"
        snr < 0.0 -> "−"
        else -> ""
    }
    return "$sign$trimmed"
}

/** Builds foreground notification title & line matching `crates/meshcore-core/src/survey.rs#said`. */
fun surveyNotificationText(
    survey: SurveyRecord,
    phase: SurveyPhase,
    contactsByKey: Map<String, ContactRecord>
): Pair<String, String> {
    val title = "${OmmeshI18n.t("tools.survey.nowTitle")} · ${formatSurveyPointsRu(survey.points.size)}"
    val last = lastAsk(survey.points)
    val line = when {
        phase == SurveyPhase.OFFLINE -> OmmeshI18n.t("tools.survey.offline")
        phase == SurveyPhase.GPS -> OmmeshI18n.t("tools.survey.gps")
        phase == SurveyPhase.STILL -> OmmeshI18n.t("tools.survey.still", "m" to SURVEY_MOVE_M.toInt())
        phase == SurveyPhase.LISTENING && last == null -> OmmeshI18n.t("tools.survey.listening")
        phase == SurveyPhase.WAIT && last == null -> OmmeshI18n.t("tools.survey.gps")
        last != null -> {
            val best = bestReply(last)
            if (best == null) {
                OmmeshI18n.t("tools.survey.nobody")
            } else {
                val name = surveyNodeName(best.key, contactsByKey, survey)
                val snr = formatSignedSnrRu(replyScore(best))
                OmmeshI18n.t(
                    "tools.survey.heard",
                    count = last.replies.size,
                    params = arrayOf("name" to name, "snr" to snr)
                )
            }
        }
        else -> OmmeshI18n.t("tools.survey.gps")
    }
    return title to line
}

/** Plays signal_heard / signal_unheard cues respecting ringer mode and Do Not Disturb. */
object SurveyCuePlayer {
    fun play(context: Context, heard: Boolean) {
        val app = context.applicationContext
        val am = app.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (am != null && am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (nm != null) {
            val filter = nm.currentInterruptionFilter
            if (filter == NotificationManager.INTERRUPTION_FILTER_NONE ||
                filter == NotificationManager.INTERRUPTION_FILTER_ALARMS ||
                filter == NotificationManager.INTERRUPTION_FILTER_PRIORITY
            ) {
                return
            }
        }
        val resId = if (heard) R.raw.signal_heard else R.raw.signal_unheard
        runCatching {
            val afd = app.resources.openRawResourceFd(resId) ?: return
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()
            mp.setOnCompletionListener { player ->
                runCatching { player.release() }
            }
            mp.setOnErrorListener { player, _, _ ->
                runCatching { player.release() }
                true
            }
            mp.setOnPreparedListener { player ->
                runCatching { player.start() }
            }
            mp.prepareAsync()
        }
    }
}

/**
 * Process-scoped survey store and live survey runner matching `apps/web/src/lib/survey.ts`.
 * Persists surveys per radio (`surveys_<radio>.json`) and keeps a running survey alive
 * across screens, tabs, and lockscreen via [MeshRelayService].
 */
object SurveyStore {
    private const val PREFS_NAME = "ommesh_survey_prefs"
    private const val KEY_SOUND = "survey_sound"
    private const val KEY_SIGN = "survey_sign"
    private const val KEY_HOLD_USED = "survey_hold_used"

    private val _state = MutableStateFlow(SurveyState())
    val state: StateFlow<SurveyState> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var controller: OmmeshController? = null
    @Volatile
    private var attached = false
    @Volatile
    private var prefsLoaded = false

    private var releasePhone: (() -> Unit)? = null
    private var tickRunnable: Runnable? = null
    private var turn: List<String> = emptyList()
    private var nextCheckAt: Long? = null
    private var pendingAsk: PendingSpot? = null
    private var pendingCheck: PendingCheckSpot? = null
    private var lastNotifKey: String? = null

    private data class PendingSpot(
        val surveyId: String,
        val sentAt: Long,
        val lat: Double,
        val lon: Double,
        val accuracy: Double
    )

    private data class PendingCheckSpot(
        val surveyId: String,
        val key: String,
        val sentAt: Long,
        val lat: Double,
        val lon: Double,
        val accuracy: Double
    )

    /**
     * Multi-radio attachment: tracks the active radio for browsing past surveys while keeping
     * any running coverage survey bound to its originating radio slot even if the user views
     * another connected radio.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun attachManager(context: Context, manager: RadioSessionManager) {
        val ctx = context.applicationContext
        appContext = ctx
        controller = manager.currentController
        ensurePrefs(ctx)
        if (attached) return
        attached = true

        scope.launch {
            manager.activeController.collect { activeCtrl ->
                val running = runningSurvey()
                // Only retarget SurveyStore.controller when no survey is actively running,
                // or when the user is viewing the survey's own radio.
                if (running == null || activeCtrl.currentRadioKey()?.equals(running.radio, ignoreCase = true) == true) {
                    controller = activeCtrl
                }
            }
        }
        scope.launch {
            manager.activeController.flatMapLatest { ctrl ->
                ctrl.snapshot
            }.collect { snap ->
                val radio = snap.selfInfo?.publicKey?.lowercase()
                val running = runningSurvey()
                if (!radio.isNullOrBlank() && (running == null || running.radio == radio)) {
                    loadForRadio(ctx, radio)
                }
                if (running != null) {
                    val ownerSlot = manager.slotForRadioKey(running.radio)
                    if (ownerSlot == null) {
                        stopSurvey(ctx, controller)
                    } else {
                        controller = ownerSlot
                        val ownerSnap = ownerSlot.snapshot.value
                        if (ownerSnap.status != SessionStatus.READY) {
                            updateRunPhase(SurveyPhase.OFFLINE)
                            syncNotification(ctx, ownerSnap)
                        }
                    }
                }
            }
        }
        scope.launch {
            manager.activeController.flatMapLatest { ctrl ->
                ctrl.surveyAskResults.let { flow ->
                    kotlinx.coroutines.flow.flow {
                        flow.collect { emit(ctrl to it) }
                    }
                }
            }.collect { (ctrl, outcome) ->
                val running = runningSurvey()
                val owner = running?.let { manager.slotForRadioKey(it.radio) } ?: ctrl
                if (owner === ctrl) {
                    onAskOutcome(ctx, owner, outcome)
                }
            }
        }
        scope.launch {
            manager.activeController.flatMapLatest { ctrl ->
                ctrl.surveyCheckResults.let { flow ->
                    kotlinx.coroutines.flow.flow {
                        flow.collect { emit(ctrl to it) }
                    }
                }
            }.collect { (ctrl, outcome) ->
                val running = runningSurvey()
                val owner = running?.let { manager.slotForRadioKey(it.radio) } ?: ctrl
                if (owner === ctrl) {
                    onCheckOutcome(ctx, owner, outcome)
                }
            }
        }
    }

    fun attach(context: Context, ctrl: OmmeshController) {
        val ctx = context.applicationContext
        appContext = ctx
        controller = ctrl
        ensurePrefs(ctx)
        if (attached) return
        attached = true

        scope.launch {
            ctrl.snapshot.collect { snap ->
                val radio = snap.selfInfo?.publicKey?.lowercase()
                if (!radio.isNullOrBlank()) {
                    loadForRadio(ctx, radio)
                }
                val running = runningSurvey()
                if (running != null && !radio.isNullOrBlank() && radio != running.radio) {
                    stopSurvey(ctx, ctrl)
                } else if (running != null && snap.status != SessionStatus.READY) {
                    updateRunPhase(SurveyPhase.OFFLINE)
                    syncNotification(ctx, snap)
                }
            }
        }
        scope.launch {
            ctrl.surveyAskResults.collect { outcome ->
                onAskOutcome(ctx, ctrl, outcome)
            }
        }
        scope.launch {
            ctrl.surveyCheckResults.collect { outcome ->
                onCheckOutcome(ctx, ctrl, outcome)
            }
        }
    }

    private fun ensurePrefs(context: Context) {
        if (prefsLoaded) return
        val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _state.value = _state.value.copy(
            soundEnabled = p.getBoolean(KEY_SOUND, true),
            signEnabled = p.getBoolean(KEY_SIGN, false),
            holdUsed = p.getBoolean(KEY_HOLD_USED, false)
        )
        prefsLoaded = true
    }

    fun setSoundEnabled(context: Context, enabled: Boolean) {
        ensurePrefs(context)
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SOUND, enabled).apply()
        _state.value = _state.value.copy(soundEnabled = enabled)
    }

    fun setSignEnabled(context: Context, enabled: Boolean) {
        ensurePrefs(context)
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SIGN, enabled).apply()
        _state.value = _state.value.copy(signEnabled = enabled)
    }

    fun markHoldUsed(context: Context) {
        ensurePrefs(context)
        if (_state.value.holdUsed) return
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_HOLD_USED, true).apply()
        _state.value = _state.value.copy(holdUsed = true)
    }

    fun loadForRadio(context: Context, radioKey: String) {
        ensurePrefs(context)
        val normalized = radioKey.lowercase()
        if (_state.value.radio == normalized) return
        val loaded = readSurveysFile(context, normalized)
        val existingRun = _state.value.run
        val activeSurvey = existingRun?.let { r -> _state.value.list.firstOrNull { it.id == r.id && it.radio == normalized } }
        val merged = if (activeSurvey != null && loaded.none { it.id == activeSurvey.id }) {
            listOf(activeSurvey) + loaded
        } else {
            loaded
        }
        _state.value = _state.value.copy(radio = normalized, list = merged)
    }

    fun runningSurvey(): SurveyRecord? {
        val runId = _state.value.run?.id ?: return null
        return _state.value.list.firstOrNull { it.id == runId }
    }

    fun findSurvey(id: String?): SurveyRecord? {
        if (id.isNullOrBlank()) return null
        return _state.value.list.firstOrNull { it.id == id }
    }

    /** Starts a coverage survey on the connected radio; returns survey ID or null with toast error. */
    fun startSurvey(
        context: Context,
        ctrl: OmmeshController,
        onToast: (title: String, detail: String?) -> Unit = { _, _ -> }
    ): String? {
        attach(context, ctrl)
        val snap = ctrl.snapshot.value
        val radio = snap.selfInfo?.publicKey?.lowercase()
        val already = _state.value.run
        if (already != null) return already.id
        if (radio.isNullOrBlank() || snap.status != SessionStatus.READY) {
            onToast(OmmeshI18n.t("tools.survey.needRadio"), null)
            return null
        }
        loadForRadio(context, radio)
        val now = System.currentTimeMillis()
        val survey = SurveyRecord(
            id = now.toString(36),
            radio = radio,
            startedAt = now,
            endedAt = null,
            points = emptyList(),
            nodes = emptyMap(),
            sent = emptyMap()
        )
        _state.value = _state.value.copy(
            radio = radio,
            list = listOf(survey) + _state.value.list,
            run = SurveyRun(id = survey.id, phase = SurveyPhase.GPS, lastPingAt = null, paused = null, unattended = true)
        )
        turn = emptyList()
        nextCheckAt = null
        pendingAsk = null
        pendingCheck = null
        lastNotifKey = null

        startTicker(context, ctrl)
        syncNotification(context, snap)

        // Acquire location permission / first fix and start high-frequency GPS watch.
        val surveyId = survey.id
        scope.launch {
            val res = PhoneLocationStore.locateOnce(context)
            res.onFailure { err ->
                val problem = runCatching { LocateProblem.valueOf(err.message ?: "") }.getOrNull()
                if (problem == LocateProblem.DENIED || problem == LocateProblem.OFF) {
                    if (_state.value.run?.id != surveyId) return@launch
                    val msgKey = if (problem == LocateProblem.DENIED) "radio.locate.denied" else "radio.locate.off"
                    onToast(OmmeshI18n.t(msgKey), null)
                    stopSurvey(context, ctrl)
                    return@launch
                }
            }
            if (_state.value.run?.id != surveyId) return@launch
            releasePhone?.invoke()
            releasePhone = PhoneLocationStore.startWatch(context, highFrequency = true)
            tick(context, ctrl)
        }
        return survey.id
    }

    /** Stops the running survey. Drops empty (0-point) surveys; returns the saved survey or null if dropped. */
    fun stopSurvey(context: Context, ctrl: OmmeshController? = controller): SurveyRecord? {
        val run = _state.value.run ?: return null
        val survey = runningSurvey()
        stopTicker()
        releasePhone?.invoke()
        releasePhone = null
        if (pendingAsk != null) {
            ctrl?.stopNodeDiscover()
        }
        pendingAsk = null
        pendingCheck = null
        turn = emptyList()
        nextCheckAt = null
        lastNotifKey = null

        val snap = ctrl?.snapshot?.value
        val connected = snap?.status == SessionStatus.READY || snap?.status == SessionStatus.SYNCING
        MeshRelayService.clearSurvey(context, ctrl?.transportLabel?.value, connected)

        if (survey == null) {
            _state.value = _state.value.copy(run = null)
            return null
        }
        if (survey.points.isEmpty()) {
            _state.value = _state.value.copy(
                run = null,
                list = _state.value.list.filterNot { it.id == survey.id }
            )
            persistCurrent(context)
            return null
        }
        val ended = survey.copy(endedAt = System.currentTimeMillis())
        _state.value = _state.value.copy(
            run = null,
            list = _state.value.list.map { if (it.id == ended.id) ended else it }
        )
        persistCurrent(context)
        return ended
    }

    fun deleteSurvey(context: Context, id: String): SurveyRecord? {
        val existing = _state.value.list.firstOrNull { it.id == id } ?: return null
        if (_state.value.run?.id == id) return null
        _state.value = _state.value.copy(list = _state.value.list.filterNot { it.id == id })
        persistCurrent(context)
        return existing
    }

    fun restoreSurvey(context: Context, survey: SurveyRecord) {
        if (_state.value.list.any { it.id == survey.id }) return
        val next = (_state.value.list + survey).sortedByDescending { it.startedAt }
        _state.value = _state.value.copy(list = next)
        persistCurrent(context)
    }

    fun markSurveySent(context: Context, surveyId: String, mapId: String, sent: SurveySent) {
        val cur = _state.value.list.firstOrNull { it.id == surveyId } ?: return
        val updated = cur.copy(sent = cur.sent + (mapId to sent))
        replaceSurvey(updated)
        persistCurrent(context)
    }

    private fun startTicker(context: Context, ctrl: OmmeshController) {
        stopTicker()
        val r = object : Runnable {
            override fun run() {
                if (_state.value.run == null) return
                tick(context, ctrl)
                mainHandler.postDelayed(this, 1_000L)
            }
        }
        tickRunnable = r
        mainHandler.postDelayed(r, 1_000L)
    }

    private fun stopTicker() {
        tickRunnable?.let { mainHandler.removeCallbacks(it) }
        tickRunnable = null
    }

    private fun tick(context: Context, ctrl: OmmeshController) {
        val run = _state.value.run ?: return
        val survey = runningSurvey() ?: return
        if (run.phase == SurveyPhase.LISTENING || pendingAsk != null || pendingCheck != null) return

        val now = System.currentTimeMillis()
        val snap = ctrl.snapshot.value
        val radio = snap.selfInfo?.publicKey?.lowercase()
        if (!radio.isNullOrBlank() && radio != survey.radio) {
            stopSurvey(context, ctrl)
            return
        }

        val paused = run.paused?.takeIf { it.until >= now }
        val nextPhase: SurveyPhase
        if (snap.status != SessionStatus.READY) {
            nextPhase = SurveyPhase.OFFLINE
        } else {
            val fix = PhoneLocationStore.state.value.fix
            val last = survey.points.lastOrNull()
            val step = surveyStep(now, fix, run.lastPingAt, last)
            val recentAsks = snap.whoHears.asks.count { now - it < SURVEY_ASK_WINDOW_MS }
            val asksLeft = max(0, SURVEY_ASK_LIMIT - recentAsks)
            val listening = snap.whoHears.listening

            if (step == SurveyStep.PING && fix != null && asksLeft > 0 && !listening) {
                triggerAsk(context, ctrl, run.id, fix, now)
                return
            }
            if (step == SurveyStep.WAIT && fix != null && turn.isNotEmpty() && !listening &&
                checkDue(now, fix, run.lastPingAt, last, nextCheckAt)
            ) {
                triggerCheck(ctrl, run.id, turn.first(), fix, now, snap)
                return
            }
            nextPhase = when (step) {
                SurveyStep.GPS -> SurveyPhase.GPS
                SurveyStep.WAIT, SurveyStep.PING -> SurveyPhase.WAIT
                SurveyStep.STILL -> SurveyPhase.STILL
            }
        }
        if (nextPhase != run.phase || paused != run.paused) {
            _state.value = _state.value.copy(run = run.copy(phase = nextPhase, paused = paused))
        }
        syncNotification(context, snap)
    }

    private fun triggerAsk(
        context: Context,
        ctrl: OmmeshController,
        surveyId: String,
        fix: PhoneFix,
        now: Long
    ) {
        val run = _state.value.run ?: return
        pendingAsk = PendingSpot(
            surveyId = surveyId,
            sentAt = now,
            lat = fix.lat,
            lon = fix.lon,
            accuracy = fix.accuracy.toDouble()
        )
        turn = emptyList()
        _state.value = _state.value.copy(
            run = run.copy(phase = SurveyPhase.LISTENING, lastPingAt = now)
        )
        syncNotification(context, ctrl.snapshot.value)
        ctrl.sendSurveyAsk()
    }

    private fun onAskOutcome(
        context: Context,
        ctrl: OmmeshController,
        outcome: SurveyAskOutcome
    ) {
        val spot = pendingAsk ?: return
        pendingAsk = null
        val run = _state.value.run
        val survey = runningSurvey()
        if (run == null || run.id != spot.surveyId || survey == null) return
        val snap = ctrl.snapshot.value
        if (!outcome.ok || snap.status != SessionStatus.READY) {
            updateRunPhase(if (snap.status == SessionStatus.READY) SurveyPhase.WAIT else SurveyPhase.OFFLINE)
            syncNotification(context, snap)
            return
        }
        val contactsByKey = snap.contacts.associateBy { it.publicKey.lowercase() }
        val replies = outcome.replies
            .filter { it.nodeType == 2 }
            .map { h ->
                val resolvedKey = resolveContactKey(h.keyHex, contactsByKey)
                SurveyReply(key = resolvedKey, us = h.snrIn, them = h.snrOut, rssi = h.rssi)
            }
        val point = SurveyPoint(
            at = spot.sentAt,
            lat = spot.lat,
            lon = spot.lon,
            accuracy = spot.accuracy,
            replies = replies,
            check = false
        )
        val updated = withSurveyPoints(survey, listOf(point), contactsByKey)
        replaceSurvey(updated)
        updateRunPhase(SurveyPhase.WAIT)
        persistCurrent(context)
        turn = checkTurn(point)
        nextCheckAt = spot.sentAt + SURVEY_CHECK_EVERY_MS
        syncNotification(context, snap)
        if (_state.value.soundEnabled) {
            SurveyCuePlayer.play(context, heard = replies.isNotEmpty())
        }
    }

    private fun triggerCheck(
        ctrl: OmmeshController,
        surveyId: String,
        repeaterKey: String,
        fix: PhoneFix,
        now: Long,
        snap: SessionSnapshot
    ) {
        val hashBytes = (snap.deviceInfo?.pathHashMode ?: 0) + 1
        pendingCheck = PendingCheckSpot(
            surveyId = surveyId,
            key = repeaterKey,
            sentAt = now,
            lat = fix.lat,
            lon = fix.lon,
            accuracy = fix.accuracy.toDouble()
        )
        ctrl.sendSurveyCheck(repeaterKey, hashBytes)
    }

    private fun onCheckOutcome(
        context: Context,
        ctrl: OmmeshController,
        outcome: SurveyCheckOutcome
    ) {
        val spot = pendingCheck ?: return
        pendingCheck = null
        val run = _state.value.run
        val survey = runningSurvey()
        if (run == null || run.id != spot.surveyId || survey == null) return
        val snap = ctrl.snapshot.value

        if (outcome.ok && outcome.snrs.size >= 2) {
            val us = outcome.snrs.first()
            val them = outcome.snrs.last()
            val contactsByKey = snap.contacts.associateBy { it.publicKey.lowercase() }
            val point = SurveyPoint(
                at = spot.sentAt,
                lat = spot.lat,
                lon = spot.lon,
                accuracy = spot.accuracy,
                replies = listOf(SurveyReply(key = spot.key, us = us, them = them, rssi = null)),
                check = true
            )
            replaceSurvey(withSurveyPoints(survey, listOf(point), contactsByKey))
            persistCurrent(context)
            nextCheckAt = spot.sentAt + SURVEY_CHECK_EVERY_MS
            syncNotification(context, snap)
            return
        }
        if (!outcome.refused && turn.firstOrNull()?.equals(spot.key, ignoreCase = true) == true) {
            turn = turn.drop(1)
        }
        nextCheckAt = System.currentTimeMillis() + SURVEY_CHECK_RETRY_MS
    }

    private fun resolveContactKey(rawKey: String, contactsByKey: Map<String, ContactRecord>): String {
        val lc = rawKey.lowercase()
        if (contactsByKey.containsKey(lc)) return lc
        return contactsByKey.keys.firstOrNull { it.startsWith(lc) } ?: lc
    }

    private fun updateRunPhase(phase: SurveyPhase) {
        val run = _state.value.run ?: return
        if (run.phase != phase) {
            _state.value = _state.value.copy(run = run.copy(phase = phase))
        }
    }

    private fun replaceSurvey(updated: SurveyRecord) {
        _state.value = _state.value.copy(
            list = _state.value.list.map { if (it.id == updated.id) updated else it }
        )
    }

    private fun syncNotification(context: Context, snap: SessionSnapshot) {
        val run = _state.value.run ?: return
        val survey = runningSurvey() ?: return
        val contactsByKey = snap.contacts.associateBy { it.publicKey.lowercase() }
        val (title, line) = surveyNotificationText(survey, run.phase, contactsByKey)
        val key = "$title|$line|${survey.startedAt}"
        if (key == lastNotifKey) return
        lastNotifKey = key
        MeshRelayService.updateSurvey(
            context = context,
            radioLabel = controller?.transportLabel?.value,
            title = title,
            line = line,
            startedAtMs = survey.startedAt
        )
    }

    // ---- Per-radio JSON persistence ----

    private fun surveysFile(context: Context, radioKey: String): File {
        val safe = radioKey.lowercase().filter { it in '0'..'9' || it in 'a'..'f' }.ifEmpty { "default" }
        return File(context.applicationContext.filesDir, "surveys_$safe.json")
    }

    private fun persistCurrent(context: Context) {
        val radio = _state.value.radio ?: return
        val list = _state.value.list.filter { it.radio == radio }
        runCatching {
            surveysFile(context, radio).writeText(encodeSurveysJson(list), Charsets.UTF_8)
        }
    }

    private fun readSurveysFile(context: Context, radioKey: String): List<SurveyRecord> {
        val f = surveysFile(context, radioKey)
        if (!f.isFile || f.length() < 2) return emptyList()
        return runCatching { decodeSurveysJson(f.readText(Charsets.UTF_8)) }.getOrDefault(emptyList())
    }

    internal fun encodeSurveysJson(list: List<SurveyRecord>): String {
        val arr = JSONArray()
        for (s in list) {
            val pts = JSONArray()
            for (p in s.points) {
                val reps = JSONArray()
                for (r in p.replies) {
                    reps.put(
                        JSONObject()
                            .put("key", r.key)
                            .put("us", r.us)
                            .put("them", r.them)
                            .put("rssi", r.rssi ?: JSONObject.NULL)
                    )
                }
                val po = JSONObject()
                    .put("at", p.at)
                    .put("lat", p.lat)
                    .put("lon", p.lon)
                    .put("accuracy", p.accuracy)
                    .put("replies", reps)
                if (p.check) po.put("check", true)
                pts.put(po)
            }
            val nodesObj = JSONObject()
            for ((k, n) in s.nodes) {
                nodesObj.put(
                    k,
                    JSONObject()
                        .put("name", n.name)
                        .put("lat", n.lat ?: JSONObject.NULL)
                        .put("lon", n.lon ?: JSONObject.NULL)
                )
            }
            val sentObj = JSONObject()
            for ((mapId, info) in s.sent) {
                val so = JSONObject()
                    .put("at", info.at)
                    .put("points", info.points)
                if (!info.by.isNullOrEmpty()) so.put("by", info.by)
                sentObj.put(mapId, so)
            }
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("radio", s.radio)
                    .put("startedAt", s.startedAt)
                    .put("endedAt", s.endedAt ?: JSONObject.NULL)
                    .put("points", pts)
                    .put("nodes", nodesObj)
                    .put("sent", sentObj)
            )
        }
        return arr.toString()
    }

    internal fun decodeSurveysJson(raw: String): List<SurveyRecord> {
        val arr = JSONArray(raw)
        val out = ArrayList<SurveyRecord>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id", "").ifBlank { continue }
            val radio = o.optString("radio", "").lowercase()
            val startedAt = o.optLong("startedAt", 0L)
            val endedAt = if (o.isNull("endedAt")) null else o.optLong("endedAt", 0L).takeIf { it > 0L }
            val ptsArr = o.optJSONArray("points") ?: JSONArray()
            val pts = ArrayList<SurveyPoint>(ptsArr.length())
            for (j in 0 until ptsArr.length()) {
                val po = ptsArr.optJSONObject(j) ?: continue
                val repsArr = po.optJSONArray("replies") ?: JSONArray()
                val reps = ArrayList<SurveyReply>(repsArr.length())
                for (k in 0 until repsArr.length()) {
                    val ro = repsArr.optJSONObject(k) ?: continue
                    val key = ro.optString("key", "").lowercase()
                    if (key.isEmpty()) continue
                    reps.add(
                        SurveyReply(
                            key = key,
                            us = ro.optDouble("us", 0.0),
                            them = ro.optDouble("them", 0.0),
                            rssi = if (ro.isNull("rssi")) null else ro.optInt("rssi")
                        )
                    )
                }
                pts.add(
                    SurveyPoint(
                        at = po.optLong("at", 0L),
                        lat = po.optDouble("lat", 0.0),
                        lon = po.optDouble("lon", 0.0),
                        accuracy = po.optDouble("accuracy", 0.0),
                        replies = reps,
                        check = po.optBoolean("check", false)
                    )
                )
            }
            val nodes = LinkedHashMap<String, SurveyNode>()
            o.optJSONObject("nodes")?.let { no ->
                for (k in no.keys()) {
                    val item = no.optJSONObject(k) ?: continue
                    nodes[k.lowercase()] = SurveyNode(
                        name = item.optString("name", ""),
                        lat = if (item.isNull("lat")) null else item.optDouble("lat"),
                        lon = if (item.isNull("lon")) null else item.optDouble("lon")
                    )
                }
            }
            val sent = LinkedHashMap<String, SurveySent>()
            o.optJSONObject("sent")?.let { so ->
                for (mapId in so.keys()) {
                    val item = so.optJSONObject(mapId) ?: continue
                    sent[mapId] = SurveySent(
                        at = item.optLong("at", 0L),
                        points = item.optInt("points", 0),
                        by = if (item.isNull("by")) null else item.optString("by", "").ifBlank { null }
                    )
                }
            }
            out.add(
                SurveyRecord(
                    id = id,
                    radio = radio,
                    startedAt = startedAt,
                    endedAt = endedAt,
                    points = pts,
                    nodes = nodes,
                    sent = sent
                )
            )
        }
        return out.sortedByDescending { it.startedAt }
    }
}
