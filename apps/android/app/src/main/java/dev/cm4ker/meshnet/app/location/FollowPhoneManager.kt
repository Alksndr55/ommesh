package dev.cm4ker.meshnet.app.location

import android.content.Context
import dev.cm4ker.meshnet.app.model.McepFeatures
import dev.cm4ker.meshnet.app.model.McrsInfo
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.session.AppSettingsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class FollowStep {
    WRITE,
    NEAR,
    WAIT,
    ROUGH
}

data class FollowWriteRecord(
    val atMs: Long,
    val accuracyM: Int
)

data class FollowStatus(
    val on: Boolean = false,
    /** Whether the radio's own GPS is enabled (`customVars["gps"] == "1"`); `null` until checked. */
    val gps: Boolean? = null,
    val wrote: FollowWriteRecord? = null,
    /** Latest phone fix accuracy (m) when rejected as too rough (> 100 m), else `null`. */
    val roughM: Int? = null
)

/**
 * 1-to-1 port of `apps/web/src/lib/followPhone.ts`:
 * Moves a connected radio's advertised position after the phone's location while enabled:
 * - Skips fixes rougher than [FOLLOW_ACCURACY_M] (100 m).
 * - Skips moves within [FOLLOW_MOVE_M] (50 m) of the radio's current coordinates.
 * - Writes to flash at most once every [FOLLOW_EVERY_MS] (5 minutes).
 * - Retries failed writes after [RETRY_MS] (30 seconds).
 * - Skips radios whose own GPS is enabled (`customVars["gps"] == "1"`).
 */
object FollowPhoneManager {
    const val FOLLOW_MOVE_M = 50.0
    const val FOLLOW_EVERY_MS = 5L * 60_000L
    const val FOLLOW_ACCURACY_M = 100.0
    const val RETRY_MS = 30_000L
    const val FOLLOW_FIX_MAX_AGE_MS = 30_000L

    /** Pure port of `followStep` in `apps/web/src/lib/followPhone.ts`. */
    fun followStep(
        fix: PhoneFix,
        radioLat: Double?,
        radioLon: Double?,
        lastWriteMs: Long?,
        nowMs: Long
    ): FollowStep {
        if (!isFollowFixFresh(fix.atMs, nowMs, FOLLOW_FIX_MAX_AGE_MS)) return FollowStep.WAIT
        if (!fix.accuracy.isFinite() || fix.accuracy < 0f ||
            fix.accuracy.toDouble() > FOLLOW_ACCURACY_M
        ) return FollowStep.ROUGH
        if (radioLat != null &&
            radioLon != null &&
            hasValidCoords(radioLat, radioLon) &&
            geoDistanceMeters(fix.lat, fix.lon, radioLat, radioLon) <= FOLLOW_MOVE_M
        ) {
            return FollowStep.NEAR
        }
        if (lastWriteMs != null && nowMs - lastWriteMs < FOLLOW_EVERY_MS) return FollowStep.WAIT
        return FollowStep.WRITE
    }

    /** Rounds a coordinate to 6 decimal places (~0.11 m), matching `Number(v.toFixed(6))`. */
    fun roundCoord6(value: Double): Double = (value * 1_000_000.0).roundToLong() / 1_000_000.0

    private val lock = Any()
    private val gpsByRadio = HashMap<String, Boolean>()
    private val wroteByRadio = HashMap<String, FollowWriteRecord>()
    private val failedAtByRadio = HashMap<String, Long>()
    private val roughByRadio = HashMap<String, Int>()
    private val writingRadios = HashSet<String>()

    private val _statusByRadio = MutableStateFlow<Map<String, FollowStatus>>(emptyMap())
    val statusByRadio: StateFlow<Map<String, FollowStatus>> = _statusByRadio.asStateFlow()

    fun isEnabled(radioKey: String?): Boolean =
        !radioKey.isNullOrEmpty() && AppSettingsStore.current.followPhone(radioKey)

    fun radioHasGps(radioKey: String?): Boolean? =
        if (radioKey.isNullOrEmpty()) null else synchronized(lock) { gpsByRadio[radioKey] }

    fun statusOf(radioKey: String?): FollowStatus {
        if (radioKey.isNullOrEmpty()) return FollowStatus()
        synchronized(lock) {
            return FollowStatus(
                on = AppSettingsStore.current.followPhone(radioKey),
                gps = gpsByRadio[radioKey],
                wrote = wroteByRadio[radioKey],
                roughM = roughByRadio[radioKey]
            )
        }
    }

    /**
     * Returns whether the connected radio actually has an active onboard GPS receiver (#198).
     * When MCEP/MCRS capabilities are known and report no GPS hardware, a stale `gps=1` custom var
     * carried over from another build must not block phone GPS.
     */
    fun radioGpsActive(customVars: Map<String, String>, mcrs: McrsInfo?): Boolean {
        if (mcrs != null && !mcrs.hasFeature(McepFeatures.GPS)) return false
        return customVars["gps"] == "1"
    }

    /** Records whether the connected radio's own GPS is enabled. */
    fun updateCustomVars(
        radioKey: String,
        customVars: Map<String, String>,
        mcrs: McrsInfo? = null
    ) {
        if (radioKey.isEmpty()) return
        synchronized(lock) {
            gpsByRadio[radioKey] = radioGpsActive(customVars, mcrs)
            publishLocked(radioKey)
        }
    }

    fun setEnabled(radioKey: String, enabled: Boolean) {
        if (radioKey.isEmpty()) return
        AppSettingsStore.setFollowPhone(radioKey, enabled)
        synchronized(lock) {
            // Turned on: the first write goes at once (`followPhone.ts`).
            if (enabled) wroteByRadio.remove(radioKey)
            roughByRadio.remove(radioKey)
            publishLocked(radioKey)
        }
    }

    /** Pure evaluation helper checking whether a radio should currently follow the phone. */
    fun shouldFollow(snapshot: SessionSnapshot): String? {
        if (snapshot.status != SessionStatus.READY) return null
        val key = snapshot.selfInfo?.publicKey?.takeIf { it.isNotEmpty() } ?: return null
        if (!AppSettingsStore.current.followPhone(key)) return null
        if (snapshot.mcrs != null && !snapshot.mcrs.hasFeature(McepFeatures.GPS)) return key
        val hasGps = synchronized(lock) { gpsByRadio[key] == true }
        if (hasGps) return null
        return key
    }

    /**
     * Attaches the live follow-phone loop to [snapshotFlow] and [PhoneLocationStore].
     * Returns a stop lambda that cancels subscriptions and releases the GPS watch.
     */
    fun attach(
        context: Context,
        snapshotFlow: StateFlow<SessionSnapshot>,
        foregroundFlow: StateFlow<Boolean>,
        onWriteLocation: suspend (radioKey: String, lat: Double, lon: Double) -> Boolean,
        onFetchCustomVars: (suspend () -> Map<String, String>?)? = null,
        onPermissionDenied: (() -> Unit)? = null,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    ): () -> Unit {
        val appCtx = context.applicationContext
        var releaseWatch: (() -> Unit)? = null
        var askedGpsKey: String? = null

        val job: Job = scope.launch {
            combine(snapshotFlow, PhoneLocationStore.state, AppSettingsStore.prefs, foregroundFlow) { snap, loc, _, visible ->
                Triple(snap, loc, visible)
            }.collect { (snap, loc, visible) ->
                val connectedKey = if (visible && snap.status == SessionStatus.READY) snap.selfInfo?.publicKey?.takeIf { it.isNotEmpty() } else null
                if (connectedKey != askedGpsKey) {
                    askedGpsKey = connectedKey
                    if (connectedKey != null && onFetchCustomVars != null) {
                        launch {
                            val vars = runCatching { onFetchCustomVars() }.getOrNull()
                            if (vars != null) {
                                updateCustomVars(connectedKey, vars, snap.mcrs)
                            }
                        }
                    }
                }

                val followerKey = if (visible) shouldFollow(snap) else null
                if (followerKey != null && releaseWatch == null) {
                    releaseWatch = PhoneLocationStore.startWatch(appCtx, highFrequency = false)
                } else if (followerKey == null && releaseWatch != null) {
                    releaseWatch?.invoke()
                    releaseWatch = null
                }

                if (followerKey == null) return@collect

                if (loc.problem == LocateProblem.DENIED) {
                    setEnabled(followerKey, false)
                    onPermissionDenied?.invoke()
                    return@collect
                }

                if (loc.problem != null) return@collect
                val fix = loc.fix ?: return@collect
                val self = snap.selfInfo ?: return@collect
                val nowMs = System.currentTimeMillis()
                val shouldAttempt = synchronized(lock) {
                    if (followerKey in writingRadios) return@synchronized false
                    val step = followStep(
                        fix = fix,
                        radioLat = self.lat,
                        radioLon = self.lon,
                        lastWriteMs = wroteByRadio[followerKey]?.atMs,
                        nowMs = nowMs
                    )
                    val isRough = if (step == FollowStep.ROUGH && fix.accuracy.isFinite()) fix.accuracy.roundToInt() else null
                    if (roughByRadio[followerKey] != isRough) {
                        if (isRough == null) roughByRadio.remove(followerKey) else roughByRadio[followerKey] = isRough
                        publishLocked(followerKey)
                    }
                    if (step != FollowStep.WRITE) return@synchronized false
                    val lastFailed = failedAtByRadio[followerKey] ?: 0L
                    if (nowMs - lastFailed < RETRY_MS) return@synchronized false
                    writingRadios.add(followerKey)
                    true
                }

                if (shouldAttempt) {
                    launch {
                        val lat = roundCoord6(fix.lat)
                        val lon = roundCoord6(fix.lon)
                        try {
                            val ok = onWriteLocation(followerKey, lat, lon)
                            val resultAt = System.currentTimeMillis()
                            synchronized(lock) {
                                if (ok) {
                                    wroteByRadio[followerKey] = FollowWriteRecord(resultAt, fix.accuracy.roundToInt())
                                    failedAtByRadio.remove(followerKey)
                                    publishLocked(followerKey)
                                } else {
                                    failedAtByRadio[followerKey] = resultAt
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            synchronized(lock) { failedAtByRadio[followerKey] = System.currentTimeMillis() }
                        } finally {
                            synchronized(lock) { writingRadios.remove(followerKey) }
                        }
                    }
                }
            }
        }

        return {
            job.cancel()
            releaseWatch?.invoke()
            releaseWatch = null
        }
    }

    internal fun resetForTest() {
        synchronized(lock) {
            gpsByRadio.clear()
            wroteByRadio.clear()
            failedAtByRadio.clear()
            roughByRadio.clear()
            writingRadios.clear()
            _statusByRadio.value = emptyMap()
        }
    }

    private fun publishLocked(radioKey: String) {
        val next = HashMap(_statusByRadio.value)
        next[radioKey] = FollowStatus(
            on = AppSettingsStore.current.followPhone(radioKey),
            gps = gpsByRadio[radioKey],
            wrote = wroteByRadio[radioKey],
            roughM = roughByRadio[radioKey]
        )
        _statusByRadio.value = next
    }
}
