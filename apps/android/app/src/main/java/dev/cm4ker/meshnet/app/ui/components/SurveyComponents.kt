package dev.cm4ker.meshnet.app.ui.components

import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.location.COVERAGE_MAPS
import dev.cm4ker.meshnet.app.location.CommunityCoverageStore
import dev.cm4ker.meshnet.app.location.CoverageMapSpec
import dev.cm4ker.meshnet.app.location.CoverageTone
import dev.cm4ker.meshnet.app.location.PhoneFix
import dev.cm4ker.meshnet.app.location.SURVEY_FIX_M
import dev.cm4ker.meshnet.app.location.SURVEY_LISTEN_MS
import dev.cm4ker.meshnet.app.location.SURVEY_MOVE_M
import dev.cm4ker.meshnet.app.location.SURVEY_PING_EVERY_MS
import dev.cm4ker.meshnet.app.location.SurveyCuePlayer
import dev.cm4ker.meshnet.app.location.SurveyFormat
import dev.cm4ker.meshnet.app.location.SurveyPhase
import dev.cm4ker.meshnet.app.location.SurveyPoint
import dev.cm4ker.meshnet.app.location.SurveyRecord
import dev.cm4ker.meshnet.app.location.SurveyRun
import dev.cm4ker.meshnet.app.location.SurveySent
import dev.cm4ker.meshnet.app.location.SurveySigner
import dev.cm4ker.meshnet.app.location.SurveyState
import dev.cm4ker.meshnet.app.location.SurveyStore
import dev.cm4ker.meshnet.app.location.SurveyToolState
import dev.cm4ker.meshnet.app.location.SurveyView
import dev.cm4ker.meshnet.app.location.bestReply
import dev.cm4ker.meshnet.app.location.formatSurveyPointsRu
import dev.cm4ker.meshnet.app.location.lastAsk
import dev.cm4ker.meshnet.app.location.metresToGo
import dev.cm4ker.meshnet.app.location.pointTone
import dev.cm4ker.meshnet.app.location.replyScore
import dev.cm4ker.meshnet.app.location.sendSurveyToMap
import dev.cm4ker.meshnet.app.location.shareSurveyFile
import dev.cm4ker.meshnet.app.location.shortId
import dev.cm4ker.meshnet.app.location.surveyNodeName
import dev.cm4ker.meshnet.app.location.surveyOnMap
import dev.cm4ker.meshnet.app.location.surveyRepeaterRows
import dev.cm4ker.meshnet.app.location.surveyStats
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.routing.formatSnrRu
import dev.cm4ker.meshnet.app.session.OmmeshController
import dev.cm4ker.meshnet.app.text.LocalOmmeshLang
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.app.text.i18n
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 1-to-1 Compose port of `apps/web/src/components/tools/Survey.tsx` and `styles/survey.css`:
 * - [SurveyStrip]: top recording strip across all tabs/screens while surveying.
 * - [SurveyBadge]: 80dp circular HUD on the map with progress/spinner ring and count disc.
 * - [SurveySheetPanel]: all 5 views (`RunView`, `SummaryView`, `SurveyList`, `PointView`, `ExportView`).
 */

fun formatSurveyClock(ms: Long): String {
    val s = (ms / 1000L).coerceAtLeast(0L)
    val m = s / 60L
    val rem = s % 60L
    return String.format(Locale.US, "%02d:%02d", m, rem)
}

fun formatSurveyDurationRu(ms: Long): String {
    val minutes = (ms / 60_000.0).roundToInt().coerceAtLeast(0)
    if (minutes < 60) return OmmeshI18n.t("common.minutes", "count" to minutes)
    val h = minutes / 60
    val rem = minutes % 60
    return if (rem > 0) {
        "${OmmeshI18n.t("common.hours", "count" to h)} ${OmmeshI18n.t("common.minutes", "count" to rem)}"
    } else {
        OmmeshI18n.t("common.hours", "count" to h)
    }
}

private fun isToday(epochMs: Long): Boolean {
    val calNow = Calendar.getInstance()
    val calTarget = Calendar.getInstance().apply { timeInMillis = epochMs }
    return calNow.get(Calendar.YEAR) == calTarget.get(Calendar.YEAR) &&
        calNow.get(Calendar.DAY_OF_YEAR) == calTarget.get(Calendar.DAY_OF_YEAR)
}

private fun dayLabel(epochMs: Long, lang: String = OmmeshI18n.currentLang): String {
    val calNow = Calendar.getInstance()
    val calTarget = Calendar.getInstance().apply { timeInMillis = epochMs }
    val sameYear = calNow.get(Calendar.YEAR) == calTarget.get(Calendar.YEAR)
    val dayDiff = calNow.get(Calendar.DAY_OF_YEAR) - calTarget.get(Calendar.DAY_OF_YEAR)
    val locale = if (lang == OmmeshI18n.LANG_RU) Locale.forLanguageTag("ru") else Locale.US
    return when {
        sameYear && dayDiff == 0 -> OmmeshI18n.t("common.today", lang = lang)
        sameYear && dayDiff == 1 -> OmmeshI18n.t("common.yesterday", lang = lang)
        else -> SimpleDateFormat("d MMM", locale).format(Date(epochMs))
    }
}

private fun timeOfDay(epochMs: Long): String =
    SimpleDateFormat("HH:mm", Locale.US).format(Date(epochMs))

fun formatSurveyWhenRu(survey: SurveyRecord, nowMs: Long = System.currentTimeMillis()): String {
    val from = survey.startedAt
    val to = survey.endedAt ?: nowMs
    return "${dayLabel(from)}, ${timeOfDay(from)}–${timeOfDay(to)}"
}

@Composable
private fun rememberNowTick(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000L)
            now = System.currentTimeMillis()
        }
    }
    return now
}

/**
 * Ringed/hollow coverage tone dot matching `.survey-dot` in `apps/web/src/styles/survey.css`:
 * - `GOOD`/`FAIR`/`WEAK`: `size` inner circle (`2.dp` `c.bg` ring + tone fill) with `1.dp` `c.borderStrong` outer ring.
 * - `NONE`: hollow `size` circle (`2.dp` `c.textFaint` stroke on `c.bg`).
 */
@Composable
internal fun SurveyToneDot(
    tone: CoverageTone,
    size: Dp = 12.dp,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    val dotShape = c.shape(999.dp)
    if (tone == CoverageTone.NONE) {
        Box(
            modifier = modifier
                .size(size)
                .clip(dotShape)
                .background(c.bg)
                .border(2.dp, c.textFaint, dotShape)
        )
    } else {
        val fill = when (tone) {
            CoverageTone.GOOD -> c.success
            CoverageTone.FAIR -> c.warning
            CoverageTone.WEAK -> c.danger
            CoverageTone.NONE -> c.textFaint
        }
        Box(
            modifier = modifier
                .size(size + 2.dp)
                .clip(dotShape)
                .background(c.borderStrong)
                .padding(1.dp)
                .clip(dotShape)
                .background(c.bg)
                .padding(2.dp)
                .clip(dotShape)
                .background(fill)
        )
    }
}

private enum class RunStatusMark { PAUSE, OFFLINE, LOCATE, DOT }

private data class RunStatusUi(
    val mark: RunStatusMark,
    val dotTone: CoverageTone = CoverageTone.NONE,
    val line: String
)

private fun computeRunStatus(
    survey: SurveyRecord,
    run: SurveyRun,
    nowMs: Long,
    fix: PhoneFix?,
    contactsByKey: Map<String, ContactRecord>,
    lang: String
): RunStatusUi {
    val last = lastAsk(survey.points)
    if (run.paused != null && run.paused.until > nowMs) {
        return RunStatusUi(
            mark = RunStatusMark.PAUSE,
            line = OmmeshI18n.t("tools.survey.paused", "time" to formatSurveyDurationRu(run.paused.ms), lang = lang)
        )
    }
    if (run.phase == SurveyPhase.OFFLINE) {
        return RunStatusUi(RunStatusMark.OFFLINE, line = OmmeshI18n.t("tools.survey.offline", lang = lang))
    }
    if (run.phase == SurveyPhase.GPS) {
        val line = if (fix != null && fix.accuracy > SURVEY_FIX_M) {
            OmmeshI18n.t(
                "tools.survey.gpsVague",
                "m" to fix.accuracy.roundToInt(),
                "need" to SURVEY_FIX_M.toInt(),
                lang = lang
            )
        } else {
            OmmeshI18n.t("tools.survey.gps", lang = lang)
        }
        return RunStatusUi(RunStatusMark.LOCATE, line = line)
    }
    if (run.phase == SurveyPhase.STILL) {
        return RunStatusUi(
            RunStatusMark.PAUSE,
            line = OmmeshI18n.t("tools.survey.still", "m" to SURVEY_MOVE_M.toInt(), lang = lang)
        )
    }
    if (run.phase == SurveyPhase.LISTENING) {
        return RunStatusUi(
            RunStatusMark.DOT,
            dotTone = if (last != null) pointTone(last) else CoverageTone.NONE,
            line = OmmeshI18n.t("tools.survey.listening", lang = lang)
        )
    }
    if (last != null && last.replies.isNotEmpty()) {
        val best = bestReply(last)!!
        val name = surveyNodeName(best.key, contactsByKey, survey)
        return RunStatusUi(
            RunStatusMark.DOT,
            dotTone = pointTone(last),
            line = OmmeshI18n.t(
                "tools.survey.heard",
                count = last.replies.size,
                params = arrayOf("name" to name, "snr" to formatSnrRu(replyScore(best))),
                lang = lang
            )
        )
    }
    return RunStatusUi(
        RunStatusMark.DOT,
        dotTone = CoverageTone.NONE,
        line = if (last != null) OmmeshI18n.t("tools.survey.nobody", lang = lang) else OmmeshI18n.t("tools.survey.gps", lang = lang)
    )
}

/**
 * Global top strip shown over any screen while a coverage survey is running (except when
 * its own [RunView] card is open on the Mesh tab). Matches `SurveyStrip` in `Survey.tsx`.
 */
@Composable
fun SurveyStrip(
    survey: SurveyRecord,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val topBannerPresent = LocalTopBannerPresent.current
    val now = rememberNowTick()
    val last = lastAsk(survey.points)
    val recAlpha by rememberInfiniteTransition(label = "stripRec").animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(tween(1_000), RepeatMode.Reverse),
        label = "stripRecAlpha"
    )
    val elapsed = surveyStats(survey, now).ms
    val text = OmmeshI18n.t(
        "tools.survey.strip",
        "time" to formatSurveyClock(elapsed),
        "points" to OmmeshI18n.t("tools.survey.points", count = survey.points.size, lang = lang),
        lang = lang
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(c.dangerSubtle)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .let { m -> if (!topBannerPresent) m.statusBarsPadding() else m }
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .alpha(recAlpha)
                    .clip(c.shape(999.dp))
                    .background(c.danger)
            )
            if (last != null) {
                val tone = pointTone(last)
                val pillBg = when (tone) {
                    CoverageTone.GOOD -> c.success
                    CoverageTone.FAIR -> c.warning
                    CoverageTone.WEAK -> c.danger
                    CoverageTone.NONE -> c.bg
                }
                val pillFg = if (tone == CoverageTone.NONE) c.textMuted else c.accentContrast
                Box(
                    modifier = Modifier
                        .widthIn(min = 20.dp)
                        .heightIn(min = 20.dp)
                        .clip(c.shape(10.dp))
                        .background(pillBg)
                        .padding(horizontal = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = last.replies.size.toString(),
                        color = pillFg,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
            }
            Text(
                text = text,
                color = c.text,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            OmmeshIcon(OmmeshIcons.ChevronRight, tint = c.textFaint, size = 16.dp)
        }
        HorizontalDivider(color = c.border, thickness = 1.dp)
    }
}

/**
 * Circular 80dp floating HUD over the map while a survey runs (`SurveyBadge` in `Survey.tsx`).
 * Displays repeater count on a tone-coloured disc with a progress/spinner ring and "N m to go" pill.
 */
@Composable
fun SurveyBadge(
    survey: SurveyRecord,
    run: SurveyRun,
    phoneFix: PhoneFix?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    val now = rememberNowTick()
    val last = lastAsk(survey.points)
    val idle = run.phase == SurveyPhase.GPS || run.phase == SurveyPhase.OFFLINE
    val listening = run.phase == SurveyPhase.LISTENING
    val toGo = if (run.phase == SurveyPhase.STILL) metresToGo(phoneFix, survey.points.lastOrNull()) else null
    val waited = if (run.phase == SurveyPhase.WAIT && run.lastPingAt != null) {
        min(1.0, max(0.0, (now - run.lastPingAt).toDouble() / SURVEY_PING_EVERY_MS.toDouble())).toFloat()
    } else 0f
    val filled = if (run.phase == SurveyPhase.STILL) {
        if (toGo == null) 1f else (1.0 - toGo.toDouble() / SURVEY_MOVE_M).toFloat().coerceIn(0f, 1f)
    } else waited

    val tone = if (idle || last == null) CoverageTone.NONE else pointTone(last)
    val discColor = when (tone) {
        CoverageTone.GOOD -> c.success
        CoverageTone.FAIR -> c.warning
        CoverageTone.WEAK -> c.danger
        CoverageTone.NONE -> c.bg
    }
    val discInk = if (tone == CoverageTone.NONE) c.textMuted else c.accentContrast
    val discBorder = if (tone == CoverageTone.NONE) BorderStroke(2.dp, c.textFaint) else null
    val countFontSize = with(LocalDensity.current) { 36.dp.toSp() }

    val spinDeg by rememberInfiniteTransition(label = "badgeSpin").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1_100, easing = LinearEasing), RepeatMode.Restart),
        label = "badgeSpinDeg"
    )

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Box(
            modifier = Modifier
                .size(80.dp)
                .clip(CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(80.dp)) {
                val strokeW = 4.5.dp.toPx()
                val pad = 3.6.dp.toPx()
                val arcSize = Size(size.width - pad * 2f, size.height - pad * 2f)
                val topLeft = Offset(pad, pad)
                drawArc(
                    color = c.bg.copy(alpha = 0.85f),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokeW)
                )
                if (!idle) {
                    if (listening) {
                        drawArc(
                            color = c.text,
                            startAngle = spinDeg - 90f,
                            sweepAngle = 86.4f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokeW, cap = StrokeCap.Round)
                        )
                    } else if (filled > 0.005f) {
                        drawArc(
                            color = c.text,
                            startAngle = -90f,
                            sweepAngle = 360f * filled,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(width = strokeW, cap = StrokeCap.Round)
                        )
                    }
                }
            }
            Surface(
                color = discColor,
                shape = CircleShape,
                border = discBorder,
                shadowElevation = if (c.look != null) 0.dp else 4.dp,
                modifier = Modifier
                    .size(62.dp)
                    .alpha(if (listening) 0.6f else 1f)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    when {
                        run.phase == SurveyPhase.OFFLINE ->
                            OmmeshIcon(OmmeshIcons.LinkOff, tint = c.danger, size = 26.dp)
                        run.phase == SurveyPhase.GPS ->
                            OmmeshIcon(OmmeshIcons.Locate, tint = c.textMuted, size = 26.dp)
                        last != null -> Text(
                            text = last.replies.size.toString(),
                            color = discInk,
                            fontSize = countFontSize,
                            lineHeight = countFontSize,
                            fontWeight = FontWeight.Bold,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
        if (toGo != null && toGo > 0) {
            Surface(
                color = c.bg.copy(alpha = 0.92f),
                shape = c.shape(10.dp),
                border = BorderStroke(1.dp, c.borderStrong),
                shadowElevation = if (c.look != null) 0.dp else 2.dp
            ) {
                Text(
                    text = i18n("tools.survey.toGo", "m" to toGo),
                    color = c.text,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }
    }
}

/**
 * Full 5-view coverage survey sheet (`RunView`, `SummaryView`, `SurveyList`, `PointView`, `ExportView`)
 * matching `apps/web/src/components/tools/Survey.tsx`.
 */
@Composable
fun SurveySheetPanel(
    tool: SurveyToolState,
    surveyState: SurveyState,
    snapshot: SessionSnapshot,
    controller: OmmeshController?,
    phoneFix: PhoneFix?,
    onToolChange: (SurveyToolState?) -> Unit,
    onBack: () -> Unit,
    onCloseAll: () -> Unit,
    onStopSurvey: () -> Unit,
    onDeleteSurvey: (SurveyRecord) -> Unit,
    onToast: (title: String, detail: String?, actionLabel: String?, action: (() -> Unit)?) -> Unit
) {
    val survey = remember(tool.view, tool.id, surveyState.run?.id, surveyState.list) {
        if (tool.view == SurveyView.RUN && surveyState.run != null) {
            surveyState.list.firstOrNull { it.id == surveyState.run.id }
        } else {
            surveyState.list.firstOrNull { it.id == tool.id }
        }
    }

    LaunchedEffect(tool.view, survey, surveyState.list) {
        if (tool.view != SurveyView.LIST && survey == null) {
            onToolChange(null)
        }
    }

    if (tool.view == SurveyView.LIST) {
        SurveyListView(
            list = surveyState.list,
            run = surveyState.run,
            onOpen = { s ->
                val running = surveyState.run?.id == s.id
                onToolChange(
                    SurveyToolState(
                        view = if (running) SurveyView.RUN else SurveyView.SUMMARY,
                        id = s.id
                    )
                )
            },
            onBack = onBack,
            onCloseAll = onCloseAll
        )
        return
    }
    if (survey == null) return

    val pickedPoint = tool.point?.let { idx -> survey.points.getOrNull(idx) }
    if (pickedPoint != null) {
        SurveyPointView(
            survey = survey,
            point = pickedPoint,
            contacts = snapshot.contacts,
            onBack = onBack,
            onCloseAll = onCloseAll
        )
        return
    }

    if (tool.view == SurveyView.RUN && surveyState.run != null) {
        SurveyRunView(
            survey = survey,
            run = surveyState.run,
            soundEnabled = surveyState.soundEnabled,
            phoneFix = phoneFix,
            contacts = snapshot.contacts,
            onStop = onStopSurvey,
            onCollapse = onBack
        )
        return
    }

    if (tool.view == SurveyView.EXPORT) {
        SurveyExportView(
            survey = survey,
            signEnabled = surveyState.signEnabled,
            snapshot = snapshot,
            controller = controller,
            onBack = onBack,
            onCloseAll = onCloseAll,
            onToast = onToast
        )
        return
    }

    SurveySummaryView(
        tool = tool,
        survey = survey,
        contacts = snapshot.contacts,
        onToggleRepeater = { key ->
            onToolChange(tool.copy(only = if (tool.only == key) null else key))
        },
        onOpenExport = {
            onToolChange(tool.copy(view = SurveyView.EXPORT, point = null))
        },
        onDelete = { onDeleteSurvey(survey) },
        onBack = onBack,
        onCloseAll = onCloseAll
    )
}

@Composable
private fun SurveyRunView(
    survey: SurveyRecord,
    run: SurveyRun,
    soundEnabled: Boolean,
    phoneFix: PhoneFix?,
    contacts: List<ContactRecord>,
    onStop: () -> Unit,
    onCollapse: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val context = LocalContext.current
    val now = rememberNowTick()
    val contactsByKey = remember(contacts) { contacts.associateBy { it.publicKey.lowercase(Locale.US) } }
    val stats = surveyStats(survey, now)
    val status = computeRunStatus(survey, run, now, phoneFix, contactsByKey, lang)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Primary run bar (.survey-bar): 18dp leading mark beside [title + actions] + [indented status.line]
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(18.dp)
                    .height(34.dp),
                contentAlignment = Alignment.Center
            ) {
                when (status.mark) {
                    RunStatusMark.PAUSE -> OmmeshIcon(OmmeshIcons.Pause, tint = c.textMuted, size = 16.dp)
                    RunStatusMark.OFFLINE -> OmmeshIcon(OmmeshIcons.LinkOff, tint = c.danger, size = 16.dp)
                    RunStatusMark.LOCATE -> OmmeshIcon(OmmeshIcons.Locate, tint = c.textMuted, size = 16.dp)
                    RunStatusMark.DOT -> SurveyToneDot(tone = status.dotTone, size = 12.dp)
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = OmmeshI18n.t(
                            "tools.survey.running",
                            "time" to formatSurveyClock(stats.ms),
                            "points" to OmmeshI18n.t("tools.survey.points", count = stats.points, lang = lang),
                            lang = lang
                        ),
                        color = c.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    OmmeshIconButton(
                        onClick = {
                            val next = !soundEnabled
                            SurveyStore.setSoundEnabled(context, next)
                            if (next) SurveyCuePlayer.play(context, heard = true)
                        },
                        active = soundEnabled,
                        size = 32.dp
                    ) {
                        OmmeshIcon(
                            if (soundEnabled) OmmeshIcons.Sound else OmmeshIcons.SoundOff,
                            tint = if (soundEnabled) c.accent else c.textMuted,
                            size = 18.dp
                        )
                    }
                    OmmeshButton(
                        onClick = onStop,
                        variant = OmmeshButtonVariant.DANGER,
                        size = OmmeshButtonSize.SM
                    ) {
                        OmmeshIcon(OmmeshIcons.Stop, tint = c.danger, size = 14.dp)
                        Text(i18n("tools.survey.stop"), color = c.danger, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                    OmmeshIconButton(onClick = onCollapse, size = 32.dp) {
                        OmmeshIcon(OmmeshIcons.ChevronDown, tint = c.textMuted, size = 18.dp)
                    }
                }
                Text(
                    text = status.line,
                    color = c.textMuted,
                    fontSize = 12.5.sp,
                    lineHeight = 16.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = 8.dp)
                )
            }
        }

        // 10 s listening progress bar
        if (run.phase == SurveyPhase.LISTENING && run.lastPingAt != null) {
            val startedAt = run.lastPingAt
            val progress = remember(startedAt) { Animatable(0f) }
            LaunchedEffect(startedAt) {
                val elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(0L)
                val startFrac = (elapsed.toFloat() / SURVEY_LISTEN_MS.toFloat()).coerceIn(0f, 1f)
                val remainingMs = (SURVEY_LISTEN_MS - elapsed).coerceAtLeast(0L)
                progress.snapTo(startFrac)
                if (remainingMs > 0L) {
                    progress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = remainingMs.toInt(), easing = LinearEasing)
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(4.dp)
                    .clip(c.shape(2.dp))
                    .background(c.panel)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                        .background(c.accent)
                )
            }
        }

        if (stats.points > 0) {
            Text(
                text = "${formatDistanceRu(stats.km)} · ${OmmeshI18n.t("tools.survey.answered", "answered" to stats.answered, "count" to stats.points, lang = lang)}",
                color = c.textMuted,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
        ) {
            OmmeshIcon(OmmeshIcons.Survey, tint = c.warning, size = 13.dp)
            Text(
                text = if (run.unattended) i18n("tools.survey.costLocked") else i18n("tools.survey.cost"),
                color = c.textFaint,
                fontSize = 11.sp,
                lineHeight = 14.5.sp,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun SurveySummaryView(
    tool: SurveyToolState,
    survey: SurveyRecord,
    contacts: List<ContactRecord>,
    onToggleRepeater: (String) -> Unit,
    onOpenExport: () -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
    onCloseAll: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val contactsByKey = remember(contacts) { contacts.associateBy { it.publicKey.lowercase(Locale.US) } }
    val stats = remember(survey) { surveyStats(survey) }
    val rows = remember(survey) { surveyRepeaterRows(survey) }
    val locale = remember(lang) { OmmeshI18n.currentLocale }
    val kmStr = remember(stats.km, locale) {
        if (stats.km < 10.0) String.format(locale, "%.1f", stats.km)
        else stats.km.roundToInt().toString()
    }
    val pct = if (stats.points > 0) ((stats.answered.toDouble() / stats.points.toDouble()) * 100.0).roundToInt() else 0

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            OmmeshIconButton(onClick = onBack) {
                OmmeshIcon(OmmeshIcons.Back, tint = c.textMuted, size = 18.dp)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = i18n("tools.survey.title"),
                    color = c.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = formatSurveyWhenRu(survey),
                        color = c.textMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (surveyOnMap(survey)) {
                        Text("·", color = c.textMuted, fontSize = 12.sp, maxLines = 1, softWrap = false)
                        OmmeshIcon(OmmeshIcons.CloudCheck, tint = c.success, size = 13.dp)
                        Text(
                            text = i18n("tools.survey.onMap"),
                            color = c.success,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
            OmmeshIconButton(onClick = onCloseAll) {
                OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
            }
        }

        // 4 separate stat tiles (.survey-stats)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SurveyStatTile(max(1, (stats.ms / 60_000.0).roundToInt()).toString(), i18n("tools.survey.stat.minutes"), Modifier.weight(1f))
            SurveyStatTile(kmStr, i18n("tools.survey.stat.km"), Modifier.weight(1f))
            SurveyStatTile(stats.points.toString(), OmmeshI18n.t("tools.survey.stat.points", count = stats.points, lang = lang), Modifier.weight(1f))
            SurveyStatTile("$pct %", i18n("tools.survey.stat.answered"), Modifier.weight(1f))
        }

        // Actions row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OmmeshButton(
                onClick = onOpenExport,
                variant = OmmeshButtonVariant.PRIMARY,
                size = OmmeshButtonSize.LG,
                modifier = Modifier.weight(1f)
            ) {
                OmmeshIcon(OmmeshIcons.Share, tint = c.accentContrast, size = 18.dp)
                Text(i18n("tools.survey.export"), color = c.accentContrast, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
            }
            OmmeshButton(
                onClick = onDelete,
                variant = OmmeshButtonVariant.GHOST,
                size = OmmeshButtonSize.LG
            ) {
                OmmeshIcon(OmmeshIcons.Trash, tint = c.danger, size = 18.dp)
                Text(i18n("tools.survey.delete"), color = c.danger, fontSize = 14.5.sp)
            }
        }

        if (rows.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = buildAnnotatedString {
                        withStyle(SpanStyle(letterSpacing = 0.44.sp)) {
                            append(i18n("tools.survey.repeaters").uppercase())
                        }
                        append(" · ")
                        append(i18n("tools.survey.repeatersHint"))
                    },
                    color = c.textFaint,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.Medium,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                Column(modifier = Modifier.fillMaxWidth()) {
                    rows.forEach { row ->
                        val selected = tool.only == row.key
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .background(if (selected) c.accentSubtle else Color.Transparent)
                                .clickable { onToggleRepeater(row.key) }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            OmmeshIcon(
                                OmmeshIcons.Radio,
                                tint = if (selected) c.accent else c.text,
                                size = 18.dp
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(1.dp)
                            ) {
                                Text(
                                    text = surveyNodeName(row.key, contactsByKey, survey),
                                    color = c.text,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = OmmeshI18n.t("tools.survey.atPoints", count = row.count, lang = lang),
                                    color = c.textMuted,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp
                                )
                            }
                            QualityChip(snr = replyScore(row.best))
                        }
                    }
                }
            }
        } else {
            Text(
                text = i18n("tools.survey.noneAnswered"),
                color = c.textMuted,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
    }
}

@Composable
private fun SurveyListView(
    list: List<SurveyRecord>,
    run: SurveyRun?,
    onOpen: (SurveyRecord) -> Unit,
    onBack: () -> Unit,
    onCloseAll: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val countText = OmmeshI18n.t("tools.survey.count", count = list.size, lang = lang)
    val sentCount = list.count { surveyOnMap(it) }
    val subText = if (sentCount > 0) {
        OmmeshI18n.t("tools.survey.countOnMap", "surveys" to countText, "sent" to sentCount, lang = lang)
    } else countText

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            OmmeshIconButton(onClick = onBack) {
                OmmeshIcon(OmmeshIcons.Back, tint = c.textMuted, size = 18.dp)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(i18n("tools.survey.list"), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(subText, color = c.textMuted, fontSize = 12.sp)
            }
            OmmeshIconButton(onClick = onCloseAll) {
                OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
            }
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            list.forEach { survey ->
                val stats = surveyStats(survey)
                val running = run?.id == survey.id
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clickable { onOpen(survey) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OmmeshIcon(OmmeshIcons.Survey, tint = if (running) c.danger else c.text, size = 18.dp)
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        Text(
                            text = formatSurveyWhenRu(survey),
                            color = c.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = buildString {
                                if (running) {
                                    append(OmmeshI18n.t("tools.survey.now", lang = lang))
                                    append(" · ")
                                }
                                append(formatSurveyDurationRu(stats.ms))
                                append(" · ")
                                append(formatDistanceRu(stats.km))
                                append(" · ")
                                append(OmmeshI18n.t("tools.survey.points", count = stats.points, lang = lang))
                            },
                            color = c.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (surveyOnMap(survey)) {
                        OmmeshIcon(OmmeshIcons.CloudCheck, tint = c.success, size = 18.dp)
                    }
                    OmmeshIcon(OmmeshIcons.ChevronRight, tint = c.textMuted, size = 16.dp)
                }
            }
        }
    }
}

@Composable
private fun SurveyPointView(
    survey: SurveyRecord,
    point: SurveyPoint,
    contacts: List<ContactRecord>,
    onBack: () -> Unit,
    onCloseAll: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val contactsByKey = remember(contacts) { contacts.associateBy { it.publicKey.lowercase(Locale.US) } }
    val replies = remember(point) { point.replies.sortedByDescending { replyScore(it) } }
    val timeText = remember(point.at) { SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(point.at)) }
    val dayPrefix = remember(point.at, lang) {
        if (isToday(point.at)) "" else "${dayLabel(point.at, lang)} · "
    }
    val title = if (point.check) {
        i18n("tools.survey.checkPoint", "time" to timeText)
    } else {
        i18n("tools.survey.point", "time" to timeText)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            OmmeshIconButton(onClick = onBack) {
                OmmeshIcon(OmmeshIcons.Back, tint = c.textMuted, size = 18.dp)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "${dayPrefix}${i18n("tools.survey.pointSub", "m" to point.accuracy.roundToInt())}",
                    color = c.textMuted,
                    fontSize = 12.sp
                )
            }
            OmmeshIconButton(onClick = onCloseAll) {
                OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
            }
        }

        if (replies.isNotEmpty()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                replies.forEach { r ->
                    val known = contactsByKey.containsKey(r.key.lowercase(Locale.US)) ||
                        !survey.nodes[r.key.lowercase(Locale.US)]?.name.isNullOrBlank()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OmmeshIcon(OmmeshIcons.Radio, tint = c.text, size = 18.dp)
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            Text(
                                text = surveyNodeName(r.key, contactsByKey, survey),
                                color = c.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (known) {
                                    i18n("tools.hears.youHear", "snr" to formatSnrRu(r.them))
                                } else {
                                    i18n("tools.hears.notContact")
                                },
                                color = c.textMuted,
                                fontSize = 12.sp,
                                lineHeight = 16.sp
                            )
                        }
                        QualityChip(snr = r.us)
                    }
                }
            }
        } else {
            Text(
                text = i18n("tools.survey.pointNone"),
                color = c.textMuted,
                fontSize = 12.5.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)
        ) {
            SurveyToneDot(tone = pointTone(point), size = 10.dp)
            Text(
                text = i18n("tools.survey.colour"),
                color = c.textFaint,
                fontSize = 11.sp,
                lineHeight = 14.5.sp,
                fontFamily = FontFamily.Monospace,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun SurveyExportView(
    survey: SurveyRecord,
    signEnabled: Boolean,
    snapshot: SessionSnapshot,
    controller: OmmeshController?,
    onBack: () -> Unit,
    onCloseAll: () -> Unit,
    onToast: (title: String, detail: String?, actionLabel: String?, action: (() -> Unit)?) -> Unit
) {
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val context = LocalContext.current
    val contactsByKey = remember(snapshot.contacts) { snapshot.contacts.associateBy { it.publicKey.lowercase(Locale.US) } }
    var busyFormat by remember { mutableStateOf<SurveyFormat?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            OmmeshIconButton(onClick = onBack) {
                OmmeshIcon(OmmeshIcons.Back, tint = c.textMuted, size = 18.dp)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(i18n("tools.survey.exportTitle"), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "${OmmeshI18n.t("tools.survey.points", count = survey.points.size, lang = lang)} · ${formatSurveyWhenRu(survey)}",
                    color = c.textMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            OmmeshIconButton(onClick = onCloseAll) {
                OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
            }
        }

        // Coverage maps first (matching Survey.tsx:440)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = OmmeshI18n.t("tools.survey.maps", count = COVERAGE_MAPS.size, lang = lang).uppercase(),
                color = c.textFaint,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 0.44.sp
            )
            COVERAGE_MAPS.forEachIndexed { idx, map ->
                SendToMapCard(
                    survey = survey,
                    map = map,
                    first = idx == 0,
                    signEnabled = signEnabled,
                    snapshot = snapshot,
                    controller = controller,
                    contactsByKey = contactsByKey,
                    onToast = onToast
                )
            }
        }

        // Export files section (.survey-label + full-bleed .list-rows.hears)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = i18n("tools.survey.files").uppercase(),
                color = c.textFaint,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 0.44.sp,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            Column(modifier = Modifier.fillMaxWidth()) {
                SurveyFormat.entries.forEach { fmt ->
                    val fmtTitle = i18n("tools.survey.format.${fmt.ext}")
                    val fmtHint = i18n("tools.survey.format.${fmt.ext}Hint")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clickable(enabled = busyFormat == null) {
                                busyFormat = fmt
                                val res = shareSurveyFile(context, survey, fmt) { key ->
                                    surveyNodeName(key, contactsByKey, survey)
                                }
                                busyFormat = null
                                res.onFailure { err ->
                                    onToast(OmmeshI18n.t("tools.survey.saveFailed", lang = lang), err.message, null, null)
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OmmeshIcon(OmmeshIcons.FileIcon, tint = c.text, size = 18.dp)
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            Text(fmtTitle, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(fmtHint, color = c.textMuted, fontSize = 12.sp, lineHeight = 16.sp)
                        }
                        OmmeshIcon(OmmeshIcons.ChevronRight, tint = c.textMuted, size = 16.dp)
                    }
                }
            }
        }

        Text(
            text = i18n("tools.survey.shareNote"),
            color = c.textFaint,
            fontSize = 11.sp,
            lineHeight = 14.5.sp,
            fontFamily = FontFamily.Monospace,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        )
    }
}

@Composable
private fun SendToMapCard(
    survey: SurveyRecord,
    map: CoverageMapSpec,
    first: Boolean,
    signEnabled: Boolean,
    snapshot: SessionSnapshot,
    controller: OmmeshController?,
    contactsByKey: Map<String, ContactRecord>,
    onToast: (title: String, detail: String?, actionLabel: String?, action: (() -> Unit)?) -> Unit
) {
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var asking by remember(map.id, survey.id) { mutableStateOf(false) }
    var busy by remember(map.id, survey.id) { mutableStateOf(false) }

    val sent = survey.sent[map.id]
    val label = if (map.ours) OmmeshI18n.t("tools.survey.ourMap", lang = lang) else map.name
    val self = snapshot.selfInfo
    val radio = if (snapshot.status == SessionStatus.READY && self != null && self.publicKey.equals(survey.radio, ignoreCase = true)) self else null
    val signing = map.authors && signEnabled && radio != null && controller != null

    fun doSend() {
        asking = false
        busy = true
        scope.launch {
            try {
                val signer: SurveySigner? = if (signing) {
                    val activeRadio = radio!!
                    val activeController = controller!!
                    object : SurveySigner {
                        override val key: String = activeRadio.publicKey.lowercase(Locale.US)
                        override val name: String = activeRadio.name
                        override suspend fun signHex(data: ByteArray): Result<String> = activeController.signData(data)
                    }
                } else null
                val reply = sendSurveyToMap(
                    map = map,
                    survey = survey,
                    nameOf = { key -> surveyNodeName(key, contactsByKey, survey) },
                    signer = signer
                )
                SurveyStore.markSurveySent(
                    context = context,
                    surveyId = survey.id,
                    mapId = map.id,
                    sent = SurveySent(
                        at = System.currentTimeMillis(),
                        points = survey.points.size,
                        by = signer?.name
                    )
                )
                if (map.coverageUrl != null) {
                    launch { CommunityCoverageStore.invalidateAndRefreshIfOn(context) }
                }
                onToast(
                    OmmeshI18n.t("tools.survey.sentTo", "map" to label, lang = lang),
                    OmmeshI18n.t(
                        "tools.survey.sentDetail",
                        "taken" to reply.processed,
                        "known" to reply.deduped,
                        "cells" to reply.cellsCreated,
                        lang = lang
                    ),
                    OmmeshI18n.t("common.open", lang = lang),
                    {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(map.siteUrl)))
                        }
                    }
                )
            } catch (err: Throwable) {
                onToast(OmmeshI18n.t("tools.survey.sendFailed", "map" to label, lang = lang), err.message, null, null)
            } finally {
                busy = false
            }
        }
    }

    if (asking) {
        val ptsText = OmmeshI18n.t("tools.survey.points", count = survey.points.size, lang = lang)
        val agreeText = when {
            signing -> OmmeshI18n.t("tools.survey.agreeOursSigned", "host" to map.host, "points" to ptsText, lang = lang)
            map.ours -> OmmeshI18n.t("tools.survey.agreeOurs", "host" to map.host, "points" to ptsText, lang = lang)
            else -> OmmeshI18n.t("tools.survey.agree", "host" to map.host, "points" to ptsText, lang = lang)
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(c.shape(8.dp))
                .background(c.warningSubtle)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(agreeText, color = c.text, fontSize = 12.5.sp, lineHeight = 17.sp)
            if (map.authors) {
                val canSign = radio != null && controller != null
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clip(c.shape(8.dp))
                        .toggleable(signing, enabled = canSign, role = Role.Switch) {
                            SurveyStore.setSignEnabled(context, it)
                        }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(i18n("tools.survey.sign"), color = if (canSign) c.text else c.textMuted, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = when {
                                !canSign -> i18n("tools.survey.signOffline")
                                signing -> "${radio!!.name} · ${shortId(radio.publicKey)}"
                                else -> i18n("tools.survey.signNoName")
                            },
                            color = c.textMuted,
                            fontSize = 11.5.sp,
                            lineHeight = 15.5.sp
                        )
                    }
                    OmmeshSwitch(
                        checked = signing,
                        onCheckedChange = null,
                        enabled = canSign
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OmmeshButton(
                    onClick = { doSend() },
                    variant = OmmeshButtonVariant.PRIMARY,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = i18n("tools.survey.agreeSend", "host" to map.host),
                        color = c.accentContrast,
                        fontSize = 13.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        maxLines = 3
                    )
                }
                OmmeshButton(
                    onClick = { asking = false },
                    variant = OmmeshButtonVariant.GHOST
                ) {
                    Text(
                        text = i18n("common.cancel"),
                        color = c.text,
                        fontSize = 13.sp,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
        return
    }

    if (sent != null && !busy) {
        val whenStr = "${dayLabel(sent.at, lang)}, ${timeOfDay(sent.at)}"
        val ptsStr = OmmeshI18n.t("tools.survey.points", count = sent.points, lang = lang)
        val subLine = when {
            map.authors && !sent.by.isNullOrBlank() -> OmmeshI18n.t(
                "tools.survey.sentBy",
                "when" to whenStr,
                "points" to ptsStr,
                "name" to sent.by,
                lang = lang
            )
            map.authors -> OmmeshI18n.t(
                "tools.survey.sentNoName",
                "when" to whenStr,
                "points" to ptsStr,
                lang = lang
            )
            else -> OmmeshI18n.t(
                "tools.survey.sentWhen",
                "when" to whenStr,
                "points" to ptsStr,
                lang = lang
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OmmeshIcon(OmmeshIcons.CloudCheck, tint = c.success, size = 18.dp)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                Text(i18n("tools.survey.sentTo", "map" to label), color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(subLine, color = c.textMuted, fontSize = 12.sp, lineHeight = 16.sp)
            }
            OmmeshButton(
                onClick = { asking = true },
                size = OmmeshButtonSize.SM
            ) {
                Text(i18n("tools.survey.sendAgain"), color = c.text, fontSize = 12.sp)
            }
        }
        return
    }

    val fg = if (first) c.accentContrast else c.text
    OmmeshButton(
        onClick = { asking = true },
        variant = if (first) OmmeshButtonVariant.PRIMARY else OmmeshButtonVariant.DEFAULT,
        size = OmmeshButtonSize.LG,
        busy = busy,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth()
    ) {
        OmmeshIcon(OmmeshIcons.CloudUp, tint = fg, size = 18.dp)
        Text(
            text = i18n("tools.survey.sendTo", "map" to label),
            color = fg,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun SurveyStatTile(value: String, label: String, modifier: Modifier = Modifier) {
    val c = LocalOmmeshColors.current
    Column(
        modifier = modifier
            .fillMaxHeight()
            .clip(c.shape(8.dp))
            .background(c.panel)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp)
    ) {
        Text(
            text = value,
            color = c.text,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = label,
            color = c.textMuted,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}
