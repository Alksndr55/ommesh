package dev.cm4ker.meshnet.app.ui.components

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.location.ElevationProfile
import dev.cm4ker.meshnet.app.location.LatLon
import dev.cm4ker.meshnet.app.location.LineOfSightResult
import dev.cm4ker.meshnet.app.location.LinkRadio
import dev.cm4ker.meshnet.app.location.LosEngine
import dev.cm4ker.meshnet.app.location.LosVerdict
import dev.cm4ker.meshnet.app.location.ProfilePoint
import dev.cm4ker.meshnet.app.routing.MeasuredLeg
import dev.cm4ker.meshnet.app.text.LocalOmmeshLang
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.app.text.i18n
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshTextScale
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val DEFAULT_SENTINEL_HEIGHT_M = 2.0
private const val ELEVATION_CREDIT_SOURCE = "Mapzen Terrarium (SRTM/ArcticDEM)"

data class LosEnd(
    val name: String,
    val lat: Double,
    val lon: Double,
    val key: String? = null,
    val defaultHeightM: Double = DEFAULT_SENTINEL_HEIGHT_M
)

internal val LOS_ANTENNA_HEIGHTS = listOf(1.0, 1.5, 2.0, 3.0, 5.0, 8.0, 10.0, 12.0, 15.0, 20.0, 25.0, 30.0, 40.0, 50.0, 60.0, 80.0, 100.0)

/**
 * Resolves default antenna height matching Web `defaultHeight` (`apps/web/src/lib/mapOverlay.ts`):
 * 1.5 m for `"self"` (handheld radio), 10 m for arbitrary map spot (`key == null`),
 * or the caller-specified `defaultHeightM` when explicitly set.
 */
internal fun resolveDefaultLosHeightM(end: LosEnd): Double = when {
    end.defaultHeightM != DEFAULT_SENTINEL_HEIGHT_M -> end.defaultHeightM
    end.key == "self" -> 1.5
    end.key == null -> 10.0
    else -> end.defaultHeightM
}

internal fun stepLosHeight(current: Double, delta: Int): Double {
    val idx = LOS_ANTENNA_HEIGHTS.indexOfFirst { it >= current }.let { if (it < 0) LOS_ANTENNA_HEIGHTS.lastIndex else it }
    return LOS_ANTENNA_HEIGHTS[(idx + delta).coerceIn(0, LOS_ANTENNA_HEIGHTS.lastIndex)]
}

internal fun formatSignedSnr(snr: Double): String {
    val rounded = (snr * 10.0).roundToInt() / 10.0
    val num = if (rounded % 1.0 == 0.0) rounded.toInt().toString() else String.format(Locale.US, "%.1f", rounded)
    return when {
        rounded > 0 -> "+$num"
        rounded < 0 -> num.replace("-", "−")
        else -> "0"
    }
}

private fun formatHeightNumber(h: Double): String =
    if (h % 1.0 == 0.0) h.toInt().toString() else formatNumberRu(h, 1, 0)

private fun boldTokensAnnotated(template: String, replacements: List<Pair<String, String>>): AnnotatedString =
    buildAnnotatedString {
        var idx = 0
        while (idx < template.length) {
            var bestPos = -1
            var bestPair: Pair<String, String>? = null
            for (pair in replacements) {
                val p = template.indexOf(pair.first, idx)
                if (p >= 0 && (bestPos < 0 || p < bestPos)) {
                    bestPos = p
                    bestPair = pair
                }
            }
            if (bestPos < 0 || bestPair == null) {
                append(template.substring(idx))
                break
            }
            if (bestPos > idx) {
                append(template.substring(idx, bestPos))
            }
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                append(bestPair.second)
            }
            idx = bestPos + bestPair.first.length
        }
    }

/**
 * 1-to-1 port of `apps/web/src/components/tools/LosView.tsx`:
 * Elevation profile + 1st Fresnel zone + 60% clearance + grazing/cutting terrain highlights +
 * worst-point callout pill + km X-axis ticks + top height labels + antenna height steppers +
 * link budget + measured SNR verdict row.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LosViewSheet(
    from: LosEnd,
    to: LosEnd,
    radio: LinkRadio,
    onDismiss: () -> Unit,
    heard: MeasuredLeg? = null,
    onBack: (() -> Unit)? = null
) {
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("ommesh_prefs", Context.MODE_PRIVATE) }

    val defaultA = remember(from) { resolveDefaultLosHeightM(from) }
    val defaultB = remember(to) { resolveDefaultLosHeightM(to) }

    var heightA by remember(from.key, from.lat, from.lon, defaultA) {
        val saved = from.key?.let { k ->
            if (prefs.contains("ant_h_$k")) prefs.getFloat("ant_h_$k", defaultA.toFloat()).toDouble() else null
        }
        mutableDoubleStateOf(saved ?: defaultA)
    }
    var heightB by remember(to.key, to.lat, to.lon, defaultB) {
        val saved = to.key?.let { k ->
            if (prefs.contains("ant_h_$k")) prefs.getFloat("ant_h_$k", defaultB.toFloat()).toDouble() else null
        }
        mutableDoubleStateOf(saved ?: defaultB)
    }
    var profile by remember(from.lat, from.lon, to.lat, to.lon) { mutableStateOf<ElevationProfile?>(null) }
    var errorMsg by remember(from.lat, from.lon, to.lat, to.lon) { mutableStateOf<String?>(null) }

    LaunchedEffect(from.lat, from.lon, to.lat, to.lon) {
        profile = null
        errorMsg = null
        val res = LosEngine.fetchProfile(context, LatLon(from.lat, from.lon), LatLon(to.lat, to.lon))
        res.onSuccess { profile = it }
            .onFailure { errorMsg = OmmeshI18n.t("tools.los.noTerrain", lang = lang) }
    }

    val los = remember(profile, heightA, heightB, radio) {
        profile?.let { LosEngine.compute(it, heightA, heightB, radio) }
    }
    val distKm = profile?.distanceM?.div(1000.0)
        ?: (LosEngine.distanceM(LatLon(from.lat, from.lon), LatLon(to.lat, to.lon)) / 1000.0)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.bg,
        contentColor = c.text,
        shape = c.sheetShape(),
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            OmmeshSheetGrab()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 2.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = if (onBack != null) 8.dp else 16.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (onBack != null) {
                        OmmeshIconButton(onClick = onBack) {
                            OmmeshIcon(OmmeshIcons.Back, tint = c.textMuted, size = 18.dp)
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${from.name} → ${to.name}",
                            color = c.text,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (profile != null || distKm > 0.0) {
                                i18n("tools.los.sub", "distance" to formatDistanceRu(distKm))
                            } else {
                                i18n("tools.los.title")
                            },
                            color = c.textMuted,
                            fontSize = 12.sp
                        )
                    }
                    OmmeshIconButton(onClick = onDismiss) {
                        OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                    }
                }

                when {
                    errorMsg != null -> {
                        Text(
                            text = errorMsg!!,
                            color = c.danger,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                        )
                    }
                    los == null -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 20.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = c.accent)
                            Text(i18n("tools.los.reading"), color = c.textMuted, fontSize = 13.sp)
                        }
                    }
                    else -> {
                        val verdictColor = when (los.verdict) {
                            LosVerdict.CLEAR -> c.success
                            LosVerdict.GRAZED -> c.warning
                            LosVerdict.BLOCKED -> c.danger
                        }
                        val w = los.worst
                        val atStr = formatDistanceRu(w.d / 1000.0)
                        val verdictHead = when (los.verdict) {
                            LosVerdict.CLEAR -> i18n("tools.verdict.clear")
                            LosVerdict.GRAZED -> i18n("tools.verdict.grazed")
                            LosVerdict.BLOCKED -> i18n("tools.verdict.blocked")
                        }
                        val verdictBody = when (los.verdict) {
                            LosVerdict.CLEAR -> if (w.clearanceM.isFinite()) {
                                i18n("tools.los.clear", "spare" to w.clearanceM.roundToInt())
                            } else {
                                i18n("tools.los.tooShort")
                            }
                            LosVerdict.GRAZED -> i18n("tools.los.grazed", "at" to atStr, "loss" to los.terrainDb.roundToInt())
                            LosVerdict.BLOCKED -> i18n(
                                "tools.los.blocked",
                                "rise" to (-w.clearanceM).roundToInt(),
                                "at" to atStr,
                                "loss" to los.terrainDb.roundToInt()
                            )
                        }
                        // Clean borderless `.los-verdict` with top-aligned icon + bold verdict word (`map-marks.css:3-26`)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OmmeshIcon(
                                if (los.verdict == LosVerdict.CLEAR) OmmeshIcons.Check else OmmeshIcons.Alert,
                                tint = verdictColor,
                                size = 18.dp,
                                modifier = Modifier.padding(top = 1.dp)
                            )
                            Text(
                                text = buildAnnotatedString {
                                    withStyle(SpanStyle(color = c.text, fontWeight = FontWeight.SemiBold)) {
                                        append("$verdictHead:")
                                    }
                                    append(" ")
                                    append(verdictBody)
                                },
                                color = c.textMuted,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        // Elevation + Fresnel chart with grazing/cutting segments, worst callout, km ticks & top heights
                        val chartShape = c.shape(10.dp)
                        LosProfileChart(
                            los = los,
                            fromLabel = from.name,
                            toLabel = to.name,
                            heightA = heightA,
                            heightB = heightB,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .height(198.dp)
                                .clip(chartShape)
                                .background(c.panel)
                                .border(1.dp, c.border, chartShape)
                        )

                        // Antenna height steppers
                        val fromStepLabel = if (from.key == "self") i18n("tools.los.yourAntenna") else from.name
                        val toStepLabel = if (to.key == null) i18n("tools.los.mastHere") else to.name
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            HeightStepper(
                                label = fromStepLabel,
                                valueM = heightA,
                                onStep = { d ->
                                    val next = stepLosHeight(heightA, d)
                                    heightA = next
                                    from.key?.let { prefs.edit().putFloat("ant_h_$it", next.toFloat()).apply() }
                                },
                                modifier = Modifier.weight(1f)
                            )
                            HeightStepper(
                                label = toStepLabel,
                                valueM = heightB,
                                onStep = { d ->
                                    val next = stepLosHeight(heightB, d)
                                    heightB = next
                                    to.key?.let { prefs.edit().putFloat("ant_h_$it", next.toFloat()).apply() }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        // Link budget line with bold `powerStr` (`LosView.tsx:108`)
                        val arrivesVal = los.arrivesDbm.roundToInt().toString().replace("-", "−")
                        val powerStr = i18n("tools.unit.dbm", "value" to arrivesVal)
                        val marginVal = los.marginDb.roundToInt().toString().replace("-", "−")
                        val powerToken = "\u0001PWR\u0001"
                        val budgetTemplate = i18n(
                            "tools.los.budget",
                            "power" to powerToken,
                            "margin" to marginVal,
                            "sf" to radio.spreadingFactor
                        )
                        Text(
                            text = boldTokensAnnotated(budgetTemplate, listOf(powerToken to powerStr)),
                            color = c.text,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )

                        // Measured SNR verdict as plain `.tool-line` (`LosView.tsx:109-115`)
                        if (heard != null) {
                            val outDb = i18n("tools.unit.db", "value" to formatSignedSnr(heard.outSnr))
                            val outToken = "\u0001OUT\u0001"
                            val backToken = "\u0001BACK\u0001"
                            val heardAnnotated = if (heard.backSnr == null) {
                                val tmpl = i18n("tools.los.pingedOneWay", "out" to outToken)
                                boldTokensAnnotated(tmpl, listOf(outToken to outDb))
                            } else {
                                val backDb = i18n("tools.unit.db", "value" to formatSignedSnr(heard.backSnr))
                                val tmpl = i18n("tools.los.pinged", "out" to outToken, "back" to backToken)
                                boldTokensAnnotated(tmpl, listOf(outToken to outDb, backToken to backDb))
                            }
                            Text(
                                text = heardAnnotated,
                                color = c.text,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                        }

                        Text(
                            text = i18n("tools.los.credit", "source" to ELEVATION_CREDIT_SOURCE),
                            color = c.textFaint,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HeightStepper(
    label: String,
    valueM: Double,
    onStep: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    val vText = i18n("common.meters", "value" to formatHeightNumber(valueM))
    val atMin = valueM <= LOS_ANTENNA_HEIGHTS.first()
    val atMax = valueM >= LOS_ANTENNA_HEIGHTS.last()
    val shape = c.shape(10.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(c.panel)
            .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, color = c.textMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(vText, color = c.text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
        }
        OmmeshIconButton(
            onClick = { onStep(-1) },
            enabled = !atMin,
            size = 32.dp
        ) {
            OmmeshIcon(OmmeshIcons.Minus, tint = c.text, size = 16.dp)
        }
        OmmeshIconButton(
            onClick = { onStep(1) },
            enabled = !atMax,
            size = 32.dp
        ) {
            OmmeshIcon(OmmeshIcons.Plus, tint = c.text, size = 16.dp)
        }
    }
}

@Composable
private fun LosProfileChart(
    los: LineOfSightResult,
    fromLabel: String,
    toLabel: String,
    heightA: Double,
    heightB: Double,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val localDensity = LocalDensity.current
    val density = localDensity.density
    val fontScale = LocalOmmeshTextScale.current

    val topLeftText = "$fromLabel · ${i18n("common.meters", "value" to formatHeightNumber(heightA))}"
    val topRightText = "$toLabel · ${i18n("common.meters", "value" to formatHeightNumber(heightB))}"
    val totalKm = (los.points.lastOrNull()?.d ?: 0.0) / 1000.0
    val totalKmLabel = i18n("common.kilometers", "value" to formatNumberRu(totalKm, 1, 1))
    val worstLabel = remember(los.worst, lang) {
        val w = los.worst
        when {
            w.clearanceM < 0.0 -> OmmeshI18n.t("tools.los.aboveLine", "value" to (-w.clearanceM).roundToInt(), lang = lang)
            w.ratio.isFinite() -> OmmeshI18n.t("tools.los.zoneClear", "value" to (min(w.ratio, 9.99) * 100.0).roundToInt(), lang = lang)
            else -> ""
        }
    }

    val yTickPaint = remember(c.textFaint, density, fontScale) {
        android.graphics.Paint().apply {
            isAntiAlias = true
            color = c.textFaint.toArgb()
            textSize = 9.5f * density * fontScale
            typeface = android.graphics.Typeface.MONOSPACE
            textAlign = android.graphics.Paint.Align.RIGHT
        }
    }
    val xTickPaint = remember(c.textFaint, density, fontScale) {
        android.graphics.Paint().apply {
            isAntiAlias = true
            color = c.textFaint.toArgb()
            textSize = 9.5f * density * fontScale
            typeface = android.graphics.Typeface.MONOSPACE
            textAlign = android.graphics.Paint.Align.CENTER
        }
    }
    val leftHeaderPaint = remember(c.textFaint, density, fontScale) {
        android.graphics.Paint().apply {
            isAntiAlias = true
            color = c.textFaint.toArgb()
            textSize = 9.5f * density * fontScale
            textAlign = android.graphics.Paint.Align.LEFT
        }
    }
    val rightHeaderPaint = remember(c.textFaint, density, fontScale) {
        android.graphics.Paint().apply {
            isAntiAlias = true
            color = c.textFaint.toArgb()
            textSize = 9.5f * density * fontScale
            textAlign = android.graphics.Paint.Align.RIGHT
        }
    }
    val calloutPaint = remember(c.text, density, fontScale) {
        android.graphics.Paint().apply {
            isAntiAlias = true
            color = c.text.toArgb()
            textSize = 10f * density * fontScale
            textAlign = android.graphics.Paint.Align.LEFT
            isFakeBoldText = true
        }
    }

    Canvas(modifier = modifier) {
        val pts = los.points
        if (pts.size < 2) return@Canvas

        var lo = pts.minOf { it.ground } - 6.0
        var hi = pts.maxOf { maxOf(it.ground, it.line + it.fresnel) } + 6.0
        val span = (hi - lo).coerceAtLeast(10.0)
        val step = when {
            span > 400 -> 100.0
            span > 200 -> 50.0
            span > 80 -> 25.0
            else -> 10.0
        }
        lo = floor(lo / step) * step
        hi = ceil(hi / step) * step

        val maxTickW = max(
            yTickPaint.measureText("${lo.toInt()}"),
            yTickPaint.measureText("${hi.toInt()}")
        )
        val padL = max(34.dp.toPx(), maxTickW + 10.dp.toPx())
        val padR = 12.dp.toPx()
        val headerFm = leftHeaderPaint.fontMetrics
        val padT = max(20.dp.toPx(), (headerFm.descent - headerFm.ascent) + 8.dp.toPx())
        val xFm = xTickPaint.fontMetrics
        val padB = max(20.dp.toPx(), (xFm.descent - xFm.ascent) + 8.dp.toPx())
        val plotW = (size.width - padL - padR).coerceAtLeast(1f)
        val plotH = (size.height - padT - padB).coerceAtLeast(1f)
        val totalD = pts.last().d.coerceAtLeast(1.0)

        fun xOf(d: Double): Float = padL + ((d / totalD) * plotW).toFloat()
        fun yOf(h: Double): Float = padT + plotH - (((h - lo) / (hi - lo)) * plotH).toFloat()

        // Top endpoint height labels (exact LosView.tsx:256-261)
        val topLabelY = padT - 4.dp.toPx() - headerFm.descent
        val maxHalfW = plotW * 0.48f
        fun ellipsize(txt: String, paint: android.graphics.Paint): String {
            if (paint.measureText(txt) <= maxHalfW) return txt
            var end = txt.length
            while (end > 2 && paint.measureText("${txt.substring(0, end)}…") > maxHalfW) end--
            return "${txt.substring(0, end)}…"
        }
        drawContext.canvas.nativeCanvas.drawText(ellipsize(topLeftText, leftHeaderPaint), padL + 2.dp.toPx(), topLabelY, leftHeaderPaint)
        drawContext.canvas.nativeCanvas.drawText(ellipsize(topRightText, rightHeaderPaint), padL + plotW, topLabelY, rightHeaderPaint)

        // Horizontal elevation grid
        val yTickFm = yTickPaint.fontMetrics
        val yTickOffset = -(yTickFm.ascent + yTickFm.descent) / 2f
        var hTick = lo
        while (hTick <= hi + 0.01) {
            val y = yOf(hTick)
            drawLine(c.border, Offset(padL, y), Offset(padL + plotW, y), strokeWidth = 1f)
            drawContext.canvas.nativeCanvas.drawText("${hTick.toInt()}", padL - 4.dp.toPx(), y + yTickOffset, yTickPaint)
            hTick += step
        }

        // 1st Fresnel zone fill
        val zonePath = Path().apply {
            pts.forEachIndexed { i, p ->
                val x = xOf(p.d)
                val y = yOf(p.line + p.fresnel)
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            for (i in pts.lastIndex downTo 0) {
                val p = pts[i]
                lineTo(xOf(p.d), yOf(p.line - p.fresnel))
            }
            close()
        }
        drawPath(zonePath, color = c.accent.copy(alpha = 0.14f), style = Fill)

        // 60% Fresnel clearance dashed curve
        val sixtyPath = Path().apply {
            pts.forEachIndexed { i, p ->
                val x = xOf(p.d)
                val y = yOf(p.line - 0.6 * p.fresnel)
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
        }
        drawPath(
            sixtyPath,
            color = c.accent.copy(alpha = 0.55f),
            style = Stroke(width = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)))
        )

        // Terrain fill + base edge
        val groundFill = Path().apply {
            moveTo(xOf(0.0), padT + plotH)
            pts.forEach { lineTo(xOf(it.d), yOf(it.ground)) }
            lineTo(xOf(totalD), padT + plotH)
            close()
        }
        drawPath(groundFill, color = c.textMuted.copy(alpha = 0.24f), style = Fill)

        val groundEdge = Path().apply {
            pts.forEachIndexed { i, p ->
                val x = xOf(p.d)
                val y = yOf(p.ground)
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
        }
        drawPath(groundEdge, color = c.textMuted, style = Stroke(width = 1.6.dp.toPx()))

        // Grazing (amber) & cutting (red) terrain segments (exact LosView.tsx:185-199)
        fun drawTerrainRuns(color: androidx.compose.ui.graphics.Color, strokeDp: Float, pred: (ProfilePoint) -> Boolean) {
            val run = ArrayList<ProfilePoint>()
            fun flush() {
                if (run.isEmpty()) return
                if (run.size == 1) {
                    val p = run[0]
                    drawCircle(color, radius = strokeDp.dp.toPx() * 0.7f, center = Offset(xOf(p.d), yOf(p.ground)))
                } else {
                    val path = Path().apply {
                        run.forEachIndexed { idx, p ->
                            val x = xOf(p.d)
                            val y = yOf(p.ground)
                            if (idx == 0) moveTo(x, y) else lineTo(x, y)
                        }
                    }
                    drawPath(path, color = color, style = Stroke(width = strokeDp.dp.toPx(), cap = StrokeCap.Round))
                }
                run.clear()
            }
            for (p in pts) {
                if (!p.near && pred(p)) run.add(p) else flush()
            }
            flush()
        }
        drawTerrainRuns(c.warning, 2.4f) { p -> p.ground > p.line - 0.6 * p.fresnel && p.ground <= p.line }
        drawTerrainRuns(c.danger, 2.7f) { p -> p.ground > p.line }

        // Straight LOS beam
        drawLine(
            color = c.accent,
            start = Offset(xOf(0.0), yOf(pts.first().line)),
            end = Offset(xOf(totalD), yOf(pts.last().line)),
            strokeWidth = 1.8.dp.toPx()
        )

        // Masts + antennas
        val ax0 = xOf(0.0)
        val ax1 = xOf(totalD)
        drawLine(c.text, Offset(ax0, yOf(pts.first().ground)), Offset(ax0, yOf(pts.first().line)), strokeWidth = 2.dp.toPx())
        drawLine(c.text, Offset(ax1, yOf(pts.last().ground)), Offset(ax1, yOf(pts.last().line)), strokeWidth = 2.dp.toPx())
        drawCircle(c.accent, radius = 3.5.dp.toPx(), center = Offset(ax0, yOf(pts.first().line)))
        drawCircle(c.accent, radius = 3.5.dp.toPx(), center = Offset(ax1, yOf(pts.last().line)))

        // Worst point marker + callout pill (exact LosView.tsx:238-247)
        val wp = pts[los.worst.index.coerceIn(0, pts.lastIndex)]
        val wx = xOf(wp.d)
        val wColor = when (los.verdict) {
            LosVerdict.CLEAR -> c.success
            LosVerdict.GRAZED -> c.warning
            LosVerdict.BLOCKED -> c.danger
        }
        drawLine(wColor, Offset(wx, yOf(wp.ground)), Offset(wx, yOf(wp.line)), strokeWidth = 1.5.dp.toPx())
        drawCircle(wColor, radius = 3.5.dp.toPx(), center = Offset(wx, yOf(wp.ground)))

        if (worstLabel.isNotBlank()) {
            val fm = calloutPaint.fontMetrics
            val padH = 6.dp.toPx()
            val padV = 3.dp.toPx()
            val pillH = max(18.dp.toPx(), (fm.descent - fm.ascent) + padV * 2f)
            val textW = calloutPaint.measureText(worstLabel)
            val pillW = textW + padH * 2f
            val lx = min(max(wx - pillW / 2f, padL + 2.dp.toPx()), padL + plotW - pillW)
            val ly = max(padT + 2.dp.toPx(), min(yOf(wp.ground), yOf(wp.line)) - pillH - 4.dp.toPx())
            val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())
            drawRoundRect(
                color = c.elevated.copy(alpha = 0.94f),
                topLeft = Offset(lx, ly),
                size = Size(pillW, pillH),
                cornerRadius = corner
            )
            drawRoundRect(
                color = wColor.copy(alpha = 0.65f),
                topLeft = Offset(lx, ly),
                size = Size(pillW, pillH),
                cornerRadius = corner,
                style = Stroke(width = 1.dp.toPx())
            )
            val baseline = ly + (pillH - fm.ascent - fm.descent) / 2f
            drawContext.canvas.nativeCanvas.drawText(
                worstLabel,
                lx + padH,
                baseline,
                calloutPaint
            )
        }

        // X-axis distance ticks in km (exact LosView.tsx:202-206, 248-255)
        val km = totalD / 1000.0
        val kmStep = when {
            km > 40.0 -> 20.0
            km > 16.0 -> 10.0
            km > 6.0 -> 5.0
            km > 2.0 -> 1.0
            else -> 0.5
        }
        val bottomY = size.height - 4.dp.toPx() - xFm.descent
        val endLabelW = rightHeaderPaint.measureText(totalKmLabel) + 8.dp.toPx()
        var k = 0.0
        while (k <= km + 1e-6) {
            val tx = xOf(k * 1000.0)
            if (tx < padL + plotW - endLabelW) {
                val kText = if (k % 1.0 == 0.0) k.toInt().toString() else formatNumberRu(k, 1, 1)
                drawContext.canvas.nativeCanvas.drawText(kText, tx, bottomY, xTickPaint)
            }
            k += kmStep
        }
        drawContext.canvas.nativeCanvas.drawText(totalKmLabel, padL + plotW, bottomY, rightHeaderPaint)
    }
}
