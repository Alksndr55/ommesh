package dev.cm4ker.meshnet.app.ui.components

import android.graphics.Bitmap
import android.graphics.RectF
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.attachments.AttachErrorCode
import dev.cm4ker.meshnet.app.attachments.AttachKind
import dev.cm4ker.meshnet.app.attachments.AttachmentsEngine
import dev.cm4ker.meshnet.app.attachments.PickedAttachment
import dev.cm4ker.meshnet.app.location.LatLon
import dev.cm4ker.meshnet.app.location.LocateProblem
import dev.cm4ker.meshnet.app.location.PlaceDraft
import dev.cm4ker.meshnet.app.location.PlaceFormat
import dev.cm4ker.meshnet.app.location.PlaceSource
import dev.cm4ker.meshnet.app.location.ROUGH_M
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sinh

private const val HOLD_MS = 480L

/**
 * Exact 1-to-1 port of `.compose-send` + `.hold-ring` (`Composer.tsx` + `press.ts` + `places.css`).
 * Holding for 480ms fills a circular accent ring around the button, triggers haptic, and invokes [onHold].
 * Releasing before 480ms invokes [onTap].
 */
@Composable
fun HoldRingButton(
    onTap: () -> Unit,
    onHold: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    background: Color = Color.Transparent,
    showHoldRing: Boolean = true,
    content: @Composable (holding: Boolean) -> Unit
) {
    val c = LocalOmmeshColors.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val latestOnTap by rememberUpdatedState(onTap)
    val latestOnHold by rememberUpdatedState(onHold)
    val latestShowRing by rememberUpdatedState(showHoldRing)
    var holding by remember { mutableStateOf(false) }
    val ringProgress = remember { Animatable(0f) }

    LaunchedEffect(holding) {
        if (holding) {
            ringProgress.snapTo(0f)
            ringProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = HOLD_MS.toInt(), easing = LinearEasing)
            )
        } else {
            ringProgress.snapTo(0f)
        }
    }

    Box(
        modifier = modifier
            .size(36.dp)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val slopPx = 10.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startPos = down.position
                    var firedHold = false
                    var cancelled = false
                    holding = true
                    val timerJob = scope.launch {
                        delay(HOLD_MS)
                        if (!cancelled) {
                            firedHold = true
                            holding = false
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            latestOnHold()
                        }
                    }
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null || !change.pressed) {
                                break
                            }
                            // Second finger or dragging off cancels the hold
                            if (event.changes.count { it.pressed } > 1 ||
                                hypot(change.position.x - startPos.x, change.position.y - startPos.y) > slopPx
                            ) {
                                cancelled = true
                                break
                            }
                        }
                    } finally {
                        timerJob.cancel()
                        holding = false
                    }
                    if (!firedHold && !cancelled) {
                        latestOnTap()
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (holding && latestShowRing) {
            Canvas(modifier = Modifier.size(42.dp)) {
                val strokeW = 2.5.dp.toPx()
                val inset = strokeW / 2f
                drawArc(
                    color = c.accent,
                    startAngle = -90f,
                    sweepAngle = 360f * ringProgress.value,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = Size(size.width - strokeW, size.height - strokeW),
                    style = Stroke(width = strokeW, cap = StrokeCap.Round)
                )
            }
        }
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(background),
            contentAlignment = Alignment.Center
        ) {
            content(holding)
        }
    }
}

/* ---------- OSM Tile Snapshot + PlacePin + Rough Circle ---------- */

private fun DrawScope.drawPlacePin(cx: Float, tipY: Float, pinW: Float, pinH: Float, accent: Color, bg: Color) {
    // Matches SVG viewBox="-12 -31 24 31"
    val sx = pinW / 24f
    val sy = pinH / 31f
    val path = Path().apply {
        moveTo(cx, tipY)
        cubicTo(cx - 8f * sx, tipY - 10f * sy, cx - 12f * sx, tipY - 15f * sy, cx - 12f * sx, tipY - 21f * sy)
        cubicTo(cx - 12f * sx, tipY - 27.6f * sy, cx - 6.6f * sx, tipY - 31f * sy, cx, tipY - 31f * sy)
        cubicTo(cx + 6.6f * sx, tipY - 31f * sy, cx + 12f * sx, tipY - 27.6f * sy, cx + 12f * sx, tipY - 21f * sy)
        cubicTo(cx + 12f * sx, tipY - 15f * sy, cx + 8f * sx, tipY - 10f * sy, cx, tipY)
        close()
    }
    drawPath(path = path, color = accent, style = Fill)
    drawPath(path = path, color = bg, style = Stroke(width = 2f * sx))
    drawCircle(color = bg, radius = 4.2f * sx, center = Offset(cx, tipY - 21f * sy))
}

@Composable
fun PlaceThumbCanvas(
    place: PlaceDraft,
    height: Dp,
    phoneProblem: LocateProblem?,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val density = LocalDensity.current
    var tileTick by remember { mutableIntStateOf(0) }
    val tilePaint = remember(c.isDark) { OsmTileCache.tilePaint(c.isDark) }

    if (!place.isReady()) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(height)
                .background(c.panel),
            contentAlignment = Alignment.Center
        ) {
            if (phoneProblem != null) {
                Canvas(modifier = Modifier.size(20.dp, 26.dp).alpha(0.5f)) {
                    drawPlacePin(size.width / 2f, size.height, size.width, size.height, c.accent, c.bg)
                }
            } else {
                CircularProgressIndicator(
                    modifier = Modifier.size(if (height > 60.dp) 22.dp else 16.dp),
                    strokeWidth = 2.dp,
                    color = c.textFaint
                )
            }
        }
        return
    }

    val rough = place.sendsRough()
    val centre = if (rough) PlaceFormat.roughPoint(place.lat, place.lon) else LatLon(place.lat, place.lon)
    val heightPx = with(density) { height.toPx() }
    val zoom = if (rough) {
        PlaceFormat.zoomToFit(centre.lat, ROUGH_M.toDouble(), (height.value * 0.4).toDouble())
    } else {
        if (height > 60.dp) 16 else 14
    }
    val metresPerPx = PlaceFormat.tileMetresPerPixel(centre.lat, zoom)
    val circleDp = (ROUGH_M / metresPerPx).toFloat()
    val dxDp = if (rough) (((place.lon - centre.lon) * 111_320.0 * cos(centre.lat * PI / 180.0)) / metresPerPx).toFloat() else 0f
    val dyDp = if (rough) ((-(place.lat - centre.lat) * 110_574.0) / metresPerPx).toFloat() else 0f

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(c.panel)
    ) {
        val tick = tileTick // subscribe to tile readiness
        if (tick < 0) return@Canvas
        val w = size.width
        val h = size.height
        val tilePx = 256f * density.density
        val cxTile = OsmTileCache.lonToTileX(centre.lon, zoom.toDouble())
        val cyTile = OsmTileCache.latToTileY(centre.lat, zoom.toDouble())
        val halfTilesX = ceil((w / 2f) / tilePx).toInt() + 1
        val halfTilesY = ceil((h / 2f) / tilePx).toInt() + 1
        val baseX = floor(cxTile).toInt()
        val baseY = floor(cyTile).toInt()

        for (ty in (baseY - halfTilesY)..(baseY + halfTilesY)) {
            for (tx in (baseX - halfTilesX)..(baseX + halfTilesX)) {
                val bmp = OsmTileCache.getOrFetch(context, zoom, tx, ty) { tileTick += 1 }
                if (bmp != null) {
                    val left = w / 2f + ((tx - cxTile) * tilePx).toFloat()
                    val top = h / 2f + ((ty - cyTile) * tilePx).toFloat()
                    drawContext.canvas.nativeCanvas.drawBitmap(
                        bmp,
                        null,
                        RectF(left, top, left + tilePx + 0.5f, top + tilePx + 0.5f),
                        tilePaint
                    )
                }
            }
        }

        val midX = w / 2f
        val midY = h / 2f
        if (rough) {
            val rPx = circleDp * density.density
            drawCircle(
                color = c.accent.copy(alpha = 0.14f),
                radius = rPx,
                center = Offset(midX, midY)
            )
            drawCircle(
                color = c.accent,
                radius = rPx,
                center = Offset(midX, midY),
                style = Stroke(
                    width = 1.6.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
                )
            )
            if (heightPx > 60.dp.toPx()) {
                val x = midX + dxDp * density.density
                val y = midY + dyDp * density.density
                val arm = 7.dp.toPx()
                val crossColor = c.text.copy(alpha = 0.65f)
                drawLine(crossColor, Offset(x, y - arm), Offset(x, y + arm), strokeWidth = 2.dp.toPx())
                drawLine(crossColor, Offset(x - arm, y), Offset(x + arm, y), strokeWidth = 2.dp.toPx())
            }
        } else {
            val pinW = if (height > 60.dp) 24.dp.toPx() else 16.dp.toPx()
            val pinH = if (height > 60.dp) 31.dp.toPx() else 21.dp.toPx()
            drawPlacePin(midX, midY, pinW, pinH, c.accent, c.bg)
        }
    }
}

/* ---------- Inline PlacePanel (expanded) & PlaceBar (folded) ---------- */

@Composable
fun PlaceComposerPanel(
    place: PlaceDraft,
    phoneProblem: LocateProblem?,
    radioAt: LatLon?,
    onSelectSource: (PlaceSource) -> Unit,
    onSelectRough: (Boolean) -> Unit,
    onPickPoint: () -> Unit,
    onRemove: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val phoneShut = phoneProblem == LocateProblem.DENIED || phoneProblem == LocateProblem.OFF

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(132.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onPickPoint)
        ) {
            PlaceThumbCanvas(
                place = place,
                height = 132.dp,
                phoneProblem = phoneProblem,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(26.dp)
                    .shadow(2.dp, CircleShape)
                    .clip(CircleShape)
                    .background(c.elevated)
                    .clickable(onClick = onRemove),
                contentAlignment = Alignment.Center
            ) {
                OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 14.dp)
            }
        }

        // Row 1: Откуда место (Телефон / Радио / Указать)
        OmmeshSegmentedRow(
            items = listOf(
                SegmentItem("Телефон", selected = place.source == PlaceSource.PHONE, dimmed = phoneShut) {
                    onSelectSource(PlaceSource.PHONE)
                },
                SegmentItem("Радио", selected = place.source == PlaceSource.RADIO, dimmed = radioAt == null) {
                    onSelectSource(PlaceSource.RADIO)
                },
                SegmentItem("Указать", selected = place.source == PlaceSource.POINT) {
                    onPickPoint()
                }
            )
        )

        // Row 2: Точность (Точно / Примерно) — hidden for POINT
        if (place.source != PlaceSource.POINT) {
            OmmeshSegmentedRow(
                items = listOf(
                    SegmentItem("Точно", selected = !place.rough) { onSelectRough(false) },
                    SegmentItem("Примерно", selected = place.rough) { onSelectRough(true) }
                )
            )
        }
    }
    HorizontalDivider(color = c.text.copy(alpha = 0.12f), thickness = 1.dp)
}

@Composable
fun PlaceComposerBar(
    place: PlaceDraft,
    phoneProblem: LocateProblem?,
    onOpen: () -> Unit,
    onRemove: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val rough = place.sendsRough()
    val sub = when {
        rough -> "примерно, до 1 км"
        place.source == PlaceSource.PHONE && place.accuracy != null -> "точно, ±${place.accuracy.roundToInt()} м"
        else -> "точно"
    }
    val bytes = remember(place) { place.wireLine().toByteArray(Charsets.UTF_8).size }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(start = 6.dp, end = 6.dp, top = 7.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(9.dp))
        ) {
            PlaceThumbCanvas(place = place, height = 40.dp, phoneProblem = phoneProblem, modifier = Modifier.fillMaxSize())
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (place.source == PlaceSource.POINT) "Указанная точка" else "Ваше место",
                color = c.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = sub,
                color = c.textMuted,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = "+$bytes Б",
            color = c.textFaint,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace
        )
        OmmeshIconButton(onClick = onRemove, size = 24.dp) {
            OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 14.dp)
        }
    }
    HorizontalDivider(color = c.text.copy(alpha = 0.12f), thickness = 1.dp)
}

private data class SegmentItem(
    val label: String,
    val selected: Boolean,
    val dimmed: Boolean = false,
    val onClick: () -> Unit
)

@Composable
private fun OmmeshSegmentedRow(items: List<SegmentItem>) {
    val c = LocalOmmeshColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(c.panel)
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        for (item in items) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (item.selected) c.elevated else Color.Transparent)
                    .then(
                        if (item.selected) Modifier.border(1.dp, c.border, RoundedCornerShape(7.dp))
                        else Modifier
                    )
                    .clickable(onClick = item.onClick)
                    .alpha(if (item.dimmed && !item.selected) 0.5f else 1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = item.label,
                    color = if (item.selected) c.text else c.textMuted,
                    fontSize = 13.sp,
                    fontWeight = if (item.selected) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/* ---------- Staged Attachment Bar & Attach Menu ---------- */

enum class StagedPhase { UPLOADING, ERROR }

data class StagedAttachment(
    val id: String,
    val kind: AttachKind,
    val picked: PickedAttachment,
    val sizeBytes: Long,
    val thumb: Bitmap?,
    val phase: StagedPhase,
    val progress: Float,
    val errorCode: AttachErrorCode? = null,
    val statusCode: Int = 0
)

@Composable
fun AttachComposerBar(
    staged: StagedAttachment,
    onRetry: () -> Unit,
    onCancel: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val isError = staged.phase == StagedPhase.ERROR
    val pct = (staged.progress * 100f).roundToInt().coerceIn(0, 100)
    val subText = if (isError) {
        when (staged.errorCode) {
            AttachErrorCode.REFUSED -> "Сервер ответил ${staged.statusCode}."
            AttachErrorCode.NETWORK -> "Нет ответа от корзины."
            AttachErrorCode.PHOTO -> "Не удалось прочитать снимок."
            else -> "Не удалось загрузить"
        }
    } else {
        "${staged.picked.name} · ${AttachmentsEngine.sizeText(staged.sizeBytes)}"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (staged.thumb != null) {
            Image(
                bitmap = staged.thumb.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .border(1.dp, c.border, RoundedCornerShape(6.dp))
            )
        } else {
            Box(
                modifier = Modifier
                    .width(34.dp)
                    .height(38.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(c.chrome),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = AttachmentsEngine.extensionBadge(staged.picked.name),
                    color = c.textMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = if (isError) "Не удалось загрузить" else "Загружаю · $pct %",
                color = if (isError) c.danger else c.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subText,
                color = c.textFaint,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!isError) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(c.borderStrong)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(staged.progress.coerceIn(0.02f, 1f))
                            .fillMaxHeight()
                            .background(c.accent)
                    )
                }
            }
        }

        if (isError) {
            Text(
                text = "Повторить",
                color = c.accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onRetry)
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
        }

        OmmeshIconButton(onClick = onCancel, size = 24.dp) {
            OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 14.dp)
        }
    }
    HorizontalDivider(
        color = if (isError) c.danger.copy(alpha = 0.45f) else c.text.copy(alpha = 0.12f),
        thickness = 1.dp
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachMenuSheet(
    onPickPhoto: () -> Unit,
    onPickFile: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = LocalOmmeshColors.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.elevated,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 4.dp)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(c.borderStrong)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 18.dp)
        ) {
            Text(
                text = "Прикрепить",
                color = c.textMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
            AttachMenuOptionRow(
                icon = OmmeshIcons.Picture,
                label = "Фото",
                hint = "Сжать и отправить ссылку",
                onClick = {
                    onDismiss()
                    onPickPhoto()
                }
            )
            AttachMenuOptionRow(
                icon = OmmeshIcons.FileIcon,
                label = "Файл",
                hint = "До 25 МБ, как есть",
                onClick = {
                    onDismiss()
                    onPickFile()
                }
            )
        }
    }
}

@Composable
private fun AttachMenuOptionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    hint: String,
    onClick: () -> Unit
) {
    val c = LocalOmmeshColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        OmmeshIcon(icon, tint = c.text, size = 18.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(label, color = c.text, fontSize = 15.sp, lineHeight = 20.sp)
            Text(hint, color = c.textMuted, fontSize = 12.sp, lineHeight = 16.sp)
        }
    }
}

/* ---------- Full-Screen Interactive PlacePickerScreen (PointPicker from PlaceView.tsx) ---------- */

@Composable
fun PlacePickerScreen(
    initialCenter: LatLon,
    initialZoom: Double,
    me: LatLon?,
    contacts: List<ContactRecord>,
    onDone: (LatLon) -> Unit,
    onBack: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    BackHandler(onBack = onBack)

    var centerLat by remember { mutableDoubleStateOf(initialCenter.lat) }
    var centerLon by remember { mutableDoubleStateOf(initialCenter.lon) }
    var mapZoom by remember { mutableDoubleStateOf(initialZoom.coerceIn(2.0, 17.5)) }
    var typed by remember { mutableStateOf<String?>(null) }
    var tileTick by remember { mutableIntStateOf(0) }
    val tilePaint = remember(c.isDark) { OsmTileCache.tilePaint(c.isDark) }
    val scope = rememberCoroutineScope()

    val nodes = remember(contacts, initialCenter) {
        contacts.filter { hasValidPosition(it.lat, it.lon) }
            .sortedBy {
                val dLat = it.lat - initialCenter.lat
                val dLon = (it.lon - initialCenter.lon) * cos(initialCenter.lat * PI / 180.0)
                dLat * dLat + dLon * dLon
            }
            .take(150)
    }

    val badInput = typed != null && typed!!.trim().isNotEmpty() && PlaceFormat.pointFromText(typed!!) == null

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
    ) {
        // Header with Back button + coordinate/link input
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(c.bg)
                .statusBarsPadding()
                .heightIn(min = 52.dp)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OmmeshIconButton(onClick = onBack) {
                OmmeshIcon(OmmeshIcons.Back, tint = c.textMuted, size = 20.dp)
            }
            val displayText = typed ?: PlaceFormat.coordsText(centerLat, centerLon)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 38.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(c.panel)
                    .border(
                        1.dp,
                        if (badInput) c.danger else c.borderStrong,
                        RoundedCornerShape(8.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (displayText.isEmpty()) {
                    Text("Координаты или ссылка", color = c.textFaint, fontSize = 13.5.sp)
                }
                BasicTextField(
                    value = displayText,
                    onValueChange = { next ->
                        typed = next
                        PlaceFormat.pointFromText(next)?.let { pt ->
                            centerLat = pt.lat
                            centerLon = pt.lon
                        }
                    },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = c.text,
                        fontSize = 13.5.sp,
                        fontFamily = FontFamily.Monospace
                    ),
                    cursorBrush = SolidColor(c.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        typed = null
                        focusManager.clearFocus()
                    }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { st ->
                            if (st.isFocused && typed == null) {
                                typed = PlaceFormat.coordsText(centerLat, centerLon)
                            } else if (!st.isFocused) {
                                typed = null
                            }
                        }
                )
            }
        }
        HorizontalDivider(color = c.border, thickness = 1.dp)

        // Interactive OSM Map
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(if (c.isDark) Color(0xFF14181C) else Color(0xFFE7ECEF))
        ) {
            val latestNodes by rememberUpdatedState(nodes)
            val labelPaint = remember(c.text, c.bg, density) {
                android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = with(density) { 11.sp.toPx() }
                    color = c.text.toArgb()
                }
            }
            val haloPaint = remember(c.bg, density) {
                android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = with(density) { 11.sp.toPx() }
                    color = c.bg.copy(alpha = 0.85f).toArgb()
                    style = android.graphics.Paint.Style.STROKE
                    strokeWidth = with(density) { 3.dp.toPx() }
                }
            }

            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoomChange, _ ->
                            focusManager.clearFocus()
                            val tilePx = 256.0 * density.density
                            if (zoomChange != 1f) {
                                val nextZ = (mapZoom + kotlin.math.ln(zoomChange.toDouble()) / kotlin.math.ln(2.0)).coerceIn(2.0, 17.5)
                                mapZoom = nextZ
                            }
                            val worldPx = tilePx * 2.0.pow(mapZoom)
                            val cx = OsmTileCache.lonToTileX(centerLon, mapZoom) * tilePx - pan.x
                            val cy = OsmTileCache.latToTileY(centerLat, mapZoom) * tilePx - pan.y
                            val newLon = ((cx / worldPx) * 360.0 - 180.0).let { lon ->
                                var v = lon
                                while (v > 180.0) v -= 360.0
                                while (v < -180.0) v += 360.0
                                v
                            }
                            val n = PI - 2.0 * PI * (cy / worldPx).coerceIn(0.0, 1.0)
                            val newLat = (180.0 / PI * atan(sinh(n))).coerceIn(-85.0, 85.0)
                            centerLat = newLat
                            centerLon = newLon
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures { tap ->
                            focusManager.clearFocus()
                            val w = size.width.toFloat()
                            val h = size.height.toFloat()
                            val tilePx = 256.0 * density.density
                            val cxTile = OsmTileCache.lonToTileX(centerLon, mapZoom)
                            val cyTile = OsmTileCache.latToTileY(centerLat, mapZoom)
                            val snapPx = 22.dp.toPx()
                            var target: LatLon? = null
                            var best = snapPx
                            for (node in latestNodes) {
                                val nx = w / 2f + ((OsmTileCache.lonToTileX(node.lon, mapZoom) - cxTile) * tilePx).toFloat()
                                val ny = h / 2f + ((OsmTileCache.latToTileY(node.lat, mapZoom) - cyTile) * tilePx).toFloat()
                                val d = hypot(nx - tap.x, ny - tap.y)
                                if (d < best) {
                                    best = d
                                    target = LatLon(node.lat, node.lon)
                                }
                            }
                            if (target == null) {
                                val tx = cxTile + (tap.x - w / 2f) / tilePx
                                val ty = cyTile + (tap.y - h / 2f) / tilePx
                                val worldTiles = 2.0.pow(mapZoom)
                                val lon = ((tx / worldTiles) * 360.0 - 180.0).coerceIn(-180.0, 180.0)
                                val n = PI - 2.0 * PI * (ty / worldTiles).coerceIn(0.0, 1.0)
                                val lat = (180.0 / PI * atan(sinh(n))).coerceIn(-85.0, 85.0)
                                target = LatLon(lat, lon)
                            }
                            scope.launch {
                                centerLat = target.lat
                                centerLon = target.lon
                            }
                        }
                    }
            ) {
                val tick = tileTick
                if (tick < 0) return@Canvas
                val w = size.width
                val h = size.height
                val zInt = floor(mapZoom).toInt().coerceIn(2, 17)
                val scale = 2.0.pow(mapZoom - zInt)
                val tilePx = (256.0 * density.density * scale).toFloat()
                val cxTile = OsmTileCache.lonToTileX(centerLon, zInt.toDouble())
                val cyTile = OsmTileCache.latToTileY(centerLat, zInt.toDouble())
                val halfX = ceil((w / 2f) / tilePx).toInt() + 1
                val halfY = ceil((h / 2f) / tilePx).toInt() + 1
                val baseX = floor(cxTile).toInt()
                val baseY = floor(cyTile).toInt()

                for (ty in (baseY - halfY)..(baseY + halfY)) {
                    for (tx in (baseX - halfX)..(baseX + halfX)) {
                        val bmp = OsmTileCache.getOrFetch(context, zInt, tx, ty) { tileTick += 1 }
                        if (bmp != null) {
                            val left = w / 2f + ((tx - cxTile) * tilePx).toFloat()
                            val top = h / 2f + ((ty - cyTile) * tilePx).toFloat()
                            drawContext.canvas.nativeCanvas.drawBitmap(
                                bmp,
                                null,
                                RectF(left, top, left + tilePx + 0.5f, top + tilePx + 0.5f),
                                tilePaint
                            )
                        }
                    }
                }

                // Draw mesh nodes
                for (node in nodes) {
                    val nx = w / 2f + ((OsmTileCache.lonToTileX(node.lon, zInt.toDouble()) - cxTile) * tilePx).toFloat()
                    val ny = h / 2f + ((OsmTileCache.latToTileY(node.lat, zInt.toDouble()) - cyTile) * tilePx).toFloat()
                    if (nx < -40f || nx > w + 40f || ny < -40f || ny > h + 40f) continue
                    val boxSize = 10.dp.toPx()
                    drawRoundRect(
                        color = c.bg,
                        topLeft = Offset(nx - boxSize / 2f, ny - boxSize / 2f),
                        size = Size(boxSize, boxSize),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx(), 3.dp.toPx())
                    )
                    drawRoundRect(
                        color = c.accent,
                        topLeft = Offset(nx - boxSize / 2f, ny - boxSize / 2f),
                        size = Size(boxSize, boxSize),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                        style = Stroke(width = 2.dp.toPx())
                    )
                    val name = node.name.ifBlank { node.publicKey.take(6) }
                    drawContext.canvas.nativeCanvas.drawText(name, nx + 9.dp.toPx(), ny + 4.dp.toPx(), haloPaint)
                    drawContext.canvas.nativeCanvas.drawText(name, nx + 9.dp.toPx(), ny + 4.dp.toPx(), labelPaint)
                }

                // Draw "me" dot
                if (me != null) {
                    val mx = w / 2f + ((OsmTileCache.lonToTileX(me.lon, zInt.toDouble()) - cxTile) * tilePx).toFloat()
                    val my = h / 2f + ((OsmTileCache.latToTileY(me.lat, zInt.toDouble()) - cyTile) * tilePx).toFloat()
                    drawCircle(color = c.accent.copy(alpha = 0.22f), radius = 14.dp.toPx(), center = Offset(mx, my))
                    drawCircle(color = c.bg, radius = 7.dp.toPx(), center = Offset(mx, my))
                    drawCircle(color = c.accent, radius = 5.dp.toPx(), center = Offset(mx, my))
                }

                // Fixed center pin (`.place-centre`)
                drawPlacePin(w / 2f, h / 2f, 26.dp.toPx(), 34.dp.toPx(), c.accent, c.bg)
            }

            // OSM attribution
            Text(
                text = "© OpenStreetMap",
                color = c.textMuted.copy(alpha = 0.75f),
                fontSize = 10.sp,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
            )
        }

        // Bottom Done panel
        HorizontalDivider(color = c.border, thickness = 1.dp)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(c.bg)
                .navigationBarsPadding()
                .padding(12.dp)
        ) {
            OmmeshButton(
                onClick = { onDone(LatLon(centerLat, centerLon)) },
                modifier = Modifier.fillMaxWidth(),
                variant = OmmeshButtonVariant.PRIMARY,
                size = OmmeshButtonSize.LG
            ) {
                Text("Готово")
            }
        }
    }
}

/**
 * Full-screen 1-to-1 port of `apps/web/src/components/PlaceView.tsx`:
 * Interactive OSM map showing a shared place (pin or rough 1km dashed circle), dashed line to `me`,
 * "Вы и место" fit button, distance/bearing, coordinates copy, "На карте Сети", and external maps intent.
 */
@Composable
fun PlaceViewScreen(
    lat: Double,
    lon: Double,
    approx: Boolean,
    caption: String,
    title: String = "Место",
    isOutgoing: Boolean = false,
    me: LatLon?,
    onShowOnMeshMap: ((Double, Double) -> Unit)? = null,
    onBack: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val density = LocalDensity.current
    val tilePaint = remember(c.isDark) { OsmTileCache.tilePaint(c.isDark) }

    BackHandler(onBack = onBack)

    var centerLat by remember(lat, lon) { mutableDoubleStateOf(lat) }
    var centerLon by remember(lat, lon) { mutableDoubleStateOf(lon) }
    var zoom by remember(lat, lon, approx) { mutableDoubleStateOf(if (approx) 13.0 else 15.0) }
    var tileTick by remember { mutableIntStateOf(0) }
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1_800)
            copied = false
        }
    }

    val coordStr = remember(lat, lon, approx) {
        if (approx) String.format(java.util.Locale.US, "%.2f, %.2f", lat, lon)
        else String.format(java.util.Locale.US, "%.5f, %.5f", lat, lon)
    }

    val distLabel = remember(lat, lon, approx, isOutgoing, me) {
        if (me != null && hasValidPosition(me.lat, me.lon)) {
            val km = distanceKm(me.lat, me.lon, lat, lon)
            when {
                !approx && km < 0.03 -> if (isOutgoing) "Ваше место" else "Рядом с вами"
                else -> {
                    val dir = bearingCompassRu(me.lat, me.lon, lat, lon)
                    val prefix = if (approx) "≈ " else ""
                    if (km < 1.0) String.format(java.util.Locale.forLanguageTag("ru"), "%s%d м · %s", prefix, (km * 1000).roundToInt(), dir)
                    else String.format(java.util.Locale.forLanguageTag("ru"), "%s%.1f км · %s", prefix, km, dir)
                }
            }
        } else null
    }

    fun fitMeAndPlace() {
        val m = me ?: return
        centerLat = (m.lat + lat) / 2.0
        centerLon = (m.lon + lon) / 2.0
        val km = distanceKm(m.lat, m.lon, lat, lon)
        zoom = when {
            km < 0.2 -> 16.0
            km < 1.0 -> 14.0
            km < 4.0 -> 12.0
            km < 15.0 -> 10.0
            km < 60.0 -> 8.0
            km < 250.0 -> 6.0
            else -> 4.0
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .heightIn(min = 52.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OmmeshIconButton(onClick = onBack) {
                OmmeshIcon(OmmeshIcons.Back, tint = c.text, size = 20.dp)
            }
            Text(
                text = title,
                color = c.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (me != null) {
                OmmeshButton(
                    onClick = { fitMeAndPlace() },
                    size = OmmeshButtonSize.SM
                ) {
                    Text("Вы и место", color = c.text, fontSize = 12.sp)
                }
            }
        }
        HorizontalDivider(color = c.border, thickness = 1.dp)

        // Interactive OSM map
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(c.panel)
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoomChange, _ ->
                        val nextZoom = (zoom + kotlin.math.ln(zoomChange.toDouble()) / kotlin.math.ln(2.0)).coerceIn(3.0, 18.0)
                        zoom = nextZoom
                        val tilePx = 256.0 * density.density
                        val worldPx = tilePx * 2.0.pow(nextZoom)
                        val cxTile = OsmTileCache.lonToTileX(centerLon, nextZoom) - pan.x / tilePx
                        val cyTile = OsmTileCache.latToTileY(centerLat, nextZoom) - pan.y / tilePx
                        val n = 2.0.pow(nextZoom)
                        centerLon = ((cxTile / n) * 360.0 - 180.0).coerceIn(-180.0, 180.0)
                        val latRad = atan(sinh(PI * (1.0 - 2.0 * cyTile / n)))
                        centerLat = (latRad * 180.0 / PI).coerceIn(-85.0, 85.0)
                        if (worldPx < 0) Unit
                    }
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val tick = tileTick
                if (tick < 0) return@Canvas
                val w = size.width
                val h = size.height
                val zInt = zoom.roundToInt().coerceIn(3, 18)
                val scale = 2.0.pow(zoom - zInt).toFloat()
                val tilePx = 256f * density.density * scale
                val cxTile = OsmTileCache.lonToTileX(centerLon, zInt.toDouble())
                val cyTile = OsmTileCache.latToTileY(centerLat, zInt.toDouble())
                val halfTilesX = ceil((w / 2f) / tilePx).toInt() + 1
                val halfTilesY = ceil((h / 2f) / tilePx).toInt() + 1
                val baseX = floor(cxTile).toInt()
                val baseY = floor(cyTile).toInt()

                for (ty in (baseY - halfTilesY)..(baseY + halfTilesY)) {
                    for (tx in (baseX - halfTilesX)..(baseX + halfTilesX)) {
                        val bmp = OsmTileCache.getOrFetch(context, zInt, tx, ty) { tileTick += 1 }
                        if (bmp != null) {
                            val left = w / 2f + ((tx - cxTile) * tilePx).toFloat()
                            val top = h / 2f + ((ty - cyTile) * tilePx).toFloat()
                            drawContext.canvas.nativeCanvas.drawBitmap(
                                bmp,
                                null,
                                RectF(left, top, left + tilePx + 0.5f, top + tilePx + 0.5f),
                                tilePaint
                            )
                        }
                    }
                }

                val px = w / 2f + ((OsmTileCache.lonToTileX(lon, zInt.toDouble()) - cxTile) * tilePx).toFloat()
                val py = h / 2f + ((OsmTileCache.latToTileY(lat, zInt.toDouble()) - cyTile) * tilePx).toFloat()

                // Dashed line from me -> place
                if (me != null) {
                    val mx = w / 2f + ((OsmTileCache.lonToTileX(me.lon, zInt.toDouble()) - cxTile) * tilePx).toFloat()
                    val my = h / 2f + ((OsmTileCache.latToTileY(me.lat, zInt.toDouble()) - cyTile) * tilePx).toFloat()
                    drawLine(
                        color = c.accent.copy(alpha = 0.7f),
                        start = Offset(mx, my),
                        end = Offset(px, py),
                        strokeWidth = 2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx()))
                    )
                    drawCircle(color = c.accent.copy(alpha = 0.22f), radius = 14.dp.toPx(), center = Offset(mx, my))
                    drawCircle(color = c.bg, radius = 7.dp.toPx(), center = Offset(mx, my))
                    drawCircle(color = c.accent, radius = 5.dp.toPx(), center = Offset(mx, my))
                }

                // Target marker (rough 1km circle or pin)
                if (approx) {
                    val metresPerPx = PlaceFormat.tileMetresPerPixel(lat, zInt) / scale
                    val rPx = (ROUGH_M / metresPerPx).toFloat() * density.density
                    drawCircle(color = c.accent.copy(alpha = 0.16f), radius = rPx, center = Offset(px, py))
                    drawCircle(
                        color = c.accent,
                        radius = rPx,
                        center = Offset(px, py),
                        style = Stroke(
                            width = 2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
                        )
                    )
                } else {
                    drawPlacePin(px, py, 28.dp.toPx(), 36.dp.toPx(), c.accent, c.bg)
                }
            }

            Text(
                text = "© OpenStreetMap",
                color = c.textMuted.copy(alpha = 0.75f),
                fontSize = 10.sp,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
            )
        }

        // Bottom info & actions card
        HorizontalDivider(color = c.border, thickness = 1.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(c.bg)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (distLabel != null || approx) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (distLabel != null) {
                        Text(distLabel, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (approx) {
                        Text("примерно, до 1 км", color = c.textMuted, fontSize = 12.sp)
                    }
                }
            }
            if (caption.isNotBlank()) {
                Text(caption, color = c.text, fontSize = 14.sp, lineHeight = 19.sp)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = coordStr,
                    color = c.textMuted,
                    fontSize = 12.5.sp,
                    fontFamily = FontFamily.Monospace
                )
                OmmeshButton(
                    onClick = {
                        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                        cm?.setPrimaryClip(android.content.ClipData.newPlainText("coords", coordStr))
                        copied = true
                    },
                    size = OmmeshButtonSize.SM
                ) {
                    Text(if (copied) "Скопировано" else "Копировать", color = c.text, fontSize = 12.sp)
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (onShowOnMeshMap != null) {
                    OmmeshButton(
                        onClick = { onShowOnMeshMap(lat, lon) },
                        modifier = Modifier.weight(1f),
                        size = OmmeshButtonSize.DEFAULT
                    ) {
                        Text("На карте Сети", color = c.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                OmmeshButton(
                    onClick = {
                        val uri = android.net.Uri.parse(
                            String.format(java.util.Locale.US, "geo:%.5f,%.5f?q=%.5f,%.5f", lat, lon, lat, lon)
                        )
                        runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, uri)) }
                    },
                    modifier = Modifier.weight(1f),
                    variant = OmmeshButtonVariant.PRIMARY,
                    size = OmmeshButtonSize.DEFAULT
                ) {
                    Text("В картах", color = c.accentContrast, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
