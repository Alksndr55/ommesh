package dev.cm4ker.meshnet.app.ui.components

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.location.ElevationProfile
import dev.cm4ker.meshnet.app.location.LatLon
import dev.cm4ker.meshnet.app.location.LineOfSightResult
import dev.cm4ker.meshnet.app.location.LinkRadio
import dev.cm4ker.meshnet.app.location.LosEngine
import dev.cm4ker.meshnet.app.location.LosVerdict
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

data class LosEnd(
    val name: String,
    val lat: Double,
    val lon: Double,
    val key: String? = null,
    val defaultHeightM: Double = 2.0
)

private val ANTENNA_HEIGHTS = listOf(1.0, 1.5, 2.0, 3.0, 5.0, 8.0, 10.0, 12.0, 15.0, 20.0, 25.0, 30.0, 40.0, 50.0, 60.0, 80.0, 100.0)

private fun stepHeight(current: Double, delta: Int): Double {
    val idx = ANTENNA_HEIGHTS.indexOfFirst { it >= current }.let { if (it < 0) ANTENNA_HEIGHTS.lastIndex else it }
    return ANTENNA_HEIGHTS[(idx + delta).coerceIn(0, ANTENNA_HEIGHTS.lastIndex)]
}

/**
 * 1-to-1 port of `apps/web/src/components/tools/LosView.tsx`:
 * Elevation profile + 1st Fresnel zone + 60% clearance + antenna height steppers + link budget.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LosViewSheet(
    from: LosEnd,
    to: LosEnd,
    radio: LinkRadio,
    onDismiss: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("ommesh_prefs", Context.MODE_PRIVATE) }

    var heightA by remember(from.key, from.lat, from.lon) {
        val saved = from.key?.let { k -> if (prefs.contains("ant_h_$k")) prefs.getFloat("ant_h_$k", from.defaultHeightM.toFloat()).toDouble() else null }
        mutableDoubleStateOf(saved ?: from.defaultHeightM)
    }
    var heightB by remember(to.key, to.lat, to.lon) {
        val saved = to.key?.let { k -> if (prefs.contains("ant_h_$k")) prefs.getFloat("ant_h_$k", to.defaultHeightM.toFloat()).toDouble() else null }
        mutableDoubleStateOf(saved ?: to.defaultHeightM)
    }
    var profile by remember(from.lat, from.lon, to.lat, to.lon) { mutableStateOf<ElevationProfile?>(null) }
    var errorMsg by remember(from.lat, from.lon, to.lat, to.lon) { mutableStateOf<String?>(null) }

    LaunchedEffect(from.lat, from.lon, to.lat, to.lon) {
        profile = null
        errorMsg = null
        val res = LosEngine.fetchProfile(context, LatLon(from.lat, from.lon), LatLon(to.lat, to.lon))
        res.onSuccess { profile = it }
            .onFailure { errorMsg = "Не удалось загрузить рельеф (нет сети или тайлов)." }
    }

    val los = remember(profile, heightA, heightB, radio) {
        profile?.let { LosEngine.compute(it, heightA, heightB, radio) }
    }
    val distKm = profile?.distanceM?.div(1000.0) ?: (LosEngine.distanceM(LatLon(from.lat, from.lon), LatLon(to.lat, to.lon)) / 1000.0)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.bg,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(top = 14.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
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
                        text = "Прямая видимость · ${formatDistanceRu(distKm)}",
                        color = c.textMuted,
                        fontSize = 12.sp
                    )
                }
                OmmeshIconButton(onClick = onDismiss) {
                    OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                }
            }
            HorizontalDivider(color = c.border)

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
                        Text("Читаю рельеф местности…", color = c.textMuted, fontSize = 13.sp)
                    }
                }
                else -> {
                    val verdictColor = when (los.verdict) {
                        LosVerdict.CLEAR -> c.success
                        LosVerdict.GRAZED -> c.warning
                        LosVerdict.BLOCKED -> c.danger
                    }
                    val w = los.worst
                    val verdictHead = when (los.verdict) {
                        LosVerdict.CLEAR -> "Чисто:"
                        LosVerdict.GRAZED -> "Задевает зону Френеля:"
                        LosVerdict.BLOCKED -> "Перекрыто рельефом:"
                    }
                    val verdictBody = when (los.verdict) {
                        LosVerdict.CLEAR -> if (w.clearanceM.isFinite()) "запас ${w.clearanceM.roundToInt()} м над землёй" else "дистанция очень мала"
                        LosVerdict.GRAZED -> "на ${formatDistanceRu(w.d / 1000.0)}, потери ≈ ${los.terrainDb.roundToInt()} дБ"
                        LosVerdict.BLOCKED -> "рельеф выше луча на ${(-w.clearanceM).roundToInt()} м (${formatDistanceRu(w.d / 1000.0)}), потери ≈ ${los.terrainDb.roundToInt()} дБ"
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(verdictColor.copy(alpha = 0.14f))
                            .border(1.dp, verdictColor.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OmmeshIcon(
                            if (los.verdict == LosVerdict.CLEAR) OmmeshIcons.Check else OmmeshIcons.Alert,
                            tint = verdictColor,
                            size = 16.dp
                        )
                        Text(
                            text = "$verdictHead $verdictBody",
                            color = c.text,
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                    }

                    // Elevation + Fresnel chart
                    LosProfileChart(
                        los = los,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .height(186.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(c.panel)
                            .border(1.dp, c.border, RoundedCornerShape(10.dp))
                    )

                    // Antenna height steppers
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        HeightStepper(
                            label = from.name,
                            valueM = heightA,
                            onStep = { d ->
                                val next = stepHeight(heightA, d)
                                heightA = next
                                from.key?.let { prefs.edit().putFloat("ant_h_$it", next.toFloat()).apply() }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        HeightStepper(
                            label = to.name,
                            valueM = heightB,
                            onStep = { d ->
                                val next = stepHeight(heightB, d)
                                heightB = next
                                to.key?.let { prefs.edit().putFloat("ant_h_$it", next.toFloat()).apply() }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Link budget line
                    val arrivesStr = "${los.arrivesDbm.roundToInt()} дБм".replace("-", "−")
                    val marginStr = if (los.marginDb >= 0) "+${los.marginDb.roundToInt()} дБ" else "${los.marginDb.roundToInt()} дБ".replace("-", "−")
                    Text(
                        text = "На приёме ≈ $arrivesStr · запас $marginStr (SF${radio.spreadingFactor})",
                        color = c.text,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    Text(
                        text = "Рельеф: Mapzen Terrarium (SRTM/ArcticDEM). Дома и деревья не учтены.",
                        color = c.textFaint,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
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
    val vText = if (valueM % 1.0 == 0.0) "${valueM.toInt()} м" else "$valueM м"
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(c.panel)
            .border(1.dp, c.border, RoundedCornerShape(10.dp))
            .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, color = c.textMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(vText, color = c.text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
        }
        OmmeshIconButton(onClick = { onStep(-1) }, size = 28.dp) {
            Text("−", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        }
        OmmeshIconButton(onClick = { onStep(1) }, size = 28.dp) {
            Text("+", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun LosProfileChart(
    los: LineOfSightResult,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    val density = LocalDensity.current
    val tickPaint = remember(c.textFaint, density) {
        android.graphics.Paint().apply {
            isAntiAlias = true
            color = c.textFaint.toArgb()
            textSize = 10.sp.value * density.density
            textAlign = android.graphics.Paint.Align.RIGHT
        }
    }

    Canvas(modifier = modifier) {
        val pts = los.points
        if (pts.size < 2) return@Canvas
        val padL = 34.dp.toPx()
        val padR = 12.dp.toPx()
        val padT = 14.dp.toPx()
        val padB = 18.dp.toPx()
        val plotW = (size.width - padL - padR).coerceAtLeast(1f)
        val plotH = (size.height - padT - padB).coerceAtLeast(1f)
        val totalD = pts.last().d.coerceAtLeast(1.0)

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

        fun xOf(d: Double): Float = padL + ((d / totalD) * plotW).toFloat()
        fun yOf(h: Double): Float = padT + plotH - (((h - lo) / (hi - lo)) * plotH).toFloat()

        // Horizontal elevation grid
        var hTick = lo
        while (hTick <= hi + 0.01) {
            val y = yOf(hTick)
            drawLine(c.border, Offset(padL, y), Offset(padL + plotW, y), strokeWidth = 1f)
            drawContext.canvas.nativeCanvas.drawText("${hTick.toInt()}", padL - 4.dp.toPx(), y + 3.dp.toPx(), tickPaint)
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

        // Terrain fill + edge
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

        // Worst point marker
        val wp = pts[los.worst.index]
        val wx = xOf(wp.d)
        val wColor = when (los.verdict) {
            LosVerdict.CLEAR -> c.success
            LosVerdict.GRAZED -> c.warning
            LosVerdict.BLOCKED -> c.danger
        }
        drawLine(wColor, Offset(wx, yOf(wp.ground)), Offset(wx, yOf(wp.line)), strokeWidth = 1.5.dp.toPx())
        drawCircle(wColor, radius = 3.5.dp.toPx(), center = Offset(wx, yOf(wp.ground)))
    }
}
