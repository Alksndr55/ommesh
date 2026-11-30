package dev.cm4ker.meshnet.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import dev.cm4ker.meshnet.app.location.LatLon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow

/**
 * Draw-phase-only geographic map camera matching MapLibre GL UX:
 * - Zero recompositions during pan, pinch, fling, or flyTo (states read ONLY inside `Canvas`).
 * - Exact focal-point pinch-zoom (point under fingers stays glued to fingers).
 * - Smooth 120Hz exponential fling inertia decay.
 * - Smooth easeTo / fitPoints / double-tap zoom animations, cancelled immediately on touch.
 */
@Stable
class MapCameraState(
    initialLat: Double,
    initialLon: Double,
    initialZoom: Double
) {
    var lat by mutableDoubleStateOf(initialLat)
    var lon by mutableDoubleStateOf(initialLon)
    var zoom by mutableDoubleStateOf(initialZoom.coerceIn(MIN_ZOOM, MAX_ZOOM))

    private var animJob: Job? = null

    fun cancelAnimation() {
        animJob?.cancel()
        animJob = null
    }

    fun project(targetLat: Double, targetLon: Double, viewW: Float, viewH: Float, density: Float): Offset {
        val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val tilePx = 256.0 * density
        val cTx = OsmTileCache.lonToTileX(lon, z)
        val cTy = OsmTileCache.latToTileY(lat, z)
        val dx = ((OsmTileCache.lonToTileX(targetLon, z) - cTx) * tilePx).toFloat()
        val dy = ((OsmTileCache.latToTileY(targetLat, z) - cTy) * tilePx).toFloat()
        return Offset(viewW / 2f + dx, viewH / 2f + dy)
    }

    fun unproject(screenX: Float, screenY: Float, viewW: Float, viewH: Float, density: Float): LatLon {
        val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val tilePx = 256.0 * density
        val tx = OsmTileCache.lonToTileX(lon, z) + (screenX - viewW / 2.0) / tilePx
        val ty = OsmTileCache.latToTileY(lat, z) + (screenY - viewH / 2.0) / tilePx
        return LatLon(
            lat = OsmTileCache.tileYToLat(ty, z),
            lon = OsmTileCache.tileXToLon(tx, z)
        )
    }

    fun cameraForPointAt(
        targetLat: Double,
        targetLon: Double,
        targetZoom: Double,
        viewW: Float,
        viewH: Float,
        density: Float,
        targetScreenX: Float = viewW / 2f,
        targetScreenY: Float = viewH / 2f
    ): Pair<Double, Double> {
        val z = targetZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val tilePx = 256.0 * density
        val tx = OsmTileCache.lonToTileX(targetLon, z) - (targetScreenX - viewW / 2.0) / tilePx
        val ty = OsmTileCache.latToTileY(targetLat, z) - (targetScreenY - viewH / 2.0) / tilePx
        return OsmTileCache.tileYToLat(ty, z) to OsmTileCache.tileXToLon(tx, z)
    }

    fun snapPointTo(
        targetLat: Double,
        targetLon: Double,
        targetZoom: Double,
        viewW: Float,
        viewH: Float,
        density: Float,
        targetScreenX: Float = viewW / 2f,
        targetScreenY: Float = viewH / 2f
    ) {
        cancelAnimation()
        val z = targetZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val (dstLat, dstLon) = cameraForPointAt(targetLat, targetLon, z, viewW, viewH, density, targetScreenX, targetScreenY)
        lat = dstLat
        lon = dstLon
        zoom = z
    }

    fun applyPan(dx: Float, dy: Float, density: Float) {
        if (dx == 0f && dy == 0f) return
        val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val tilePx = 256.0 * density
        val nextTx = OsmTileCache.lonToTileX(lon, z) - dx / tilePx
        val nextTy = OsmTileCache.latToTileY(lat, z) - dy / tilePx
        lon = OsmTileCache.tileXToLon(nextTx, z)
        lat = OsmTileCache.tileYToLat(nextTy, z)
    }

    /** Exact focal-point pinch + pan: geographic point under `centroid` stays locked under fingers. */
    fun applyTransform(
        centroid: Offset,
        pan: Offset,
        zoomFactor: Float,
        viewW: Float,
        viewH: Float,
        density: Float
    ) {
        val tilePx = 256.0 * density
        val oldZoom = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val nextZoom = if (zoomFactor > 0f && zoomFactor != 1f) {
            (oldZoom + ln(zoomFactor.toDouble()) / ln(2.0)).coerceIn(MIN_ZOOM, MAX_ZOOM)
        } else oldZoom
        val tx0 = OsmTileCache.lonToTileX(lon, oldZoom)
        val ty0 = OsmTileCache.latToTileY(lat, oldZoom)
        val focusTx = tx0 + (centroid.x - viewW / 2.0) / tilePx
        val focusTy = ty0 + (centroid.y - viewH / 2.0) / tilePx
        val scale = 2.0.pow(nextZoom - oldZoom)
        val newTx = focusTx * scale - (centroid.x + pan.x - viewW / 2.0) / tilePx
        val newTy = focusTy * scale - (centroid.y + pan.y - viewH / 2.0) / tilePx
        zoom = nextZoom
        lon = OsmTileCache.tileXToLon(newTx, nextZoom)
        lat = OsmTileCache.tileYToLat(newTy, nextZoom)
    }

    fun startFling(vxPxPerSec: Float, vyPxPerSec: Float, density: Float, scope: CoroutineScope) {
        val speed = hypot(vxPxPerSec, vyPxPerSec)
        if (speed < 140f) return
        cancelAnimation()
        val decay = exponentialDecay<Offset>(frictionMultiplier = 2.6f, absVelocityThreshold = 20f)
        animJob = scope.launch {
            val anim = Animatable(Offset.Zero, Offset.VectorConverter)
            var prev = Offset.Zero
            anim.animateDecay(Offset(vxPxPerSec, vyPxPerSec), decay) {
                val delta = value - prev
                prev = value
                applyPan(delta.x, delta.y, density)
            }
        }
    }

    fun easeTo(
        targetLat: Double,
        targetLon: Double,
        targetZoom: Double,
        viewW: Float,
        viewH: Float,
        density: Float,
        scope: CoroutineScope,
        targetScreenX: Float = viewW / 2f,
        targetScreenY: Float = viewH / 2f,
        durationMs: Int = 260
    ) {
        val z = targetZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val (dstLat, dstLon) = cameraForPointAt(targetLat, targetLon, z, viewW, viewH, density, targetScreenX, targetScreenY)
        cancelAnimation()
        if (durationMs <= 0) {
            lat = dstLat
            lon = dstLon
            zoom = z
            return
        }
        val startLat = lat
        val startLon = lon
        val startZoom = zoom
        animJob = scope.launch {
            val anim = Animatable(0f)
            anim.animateTo(1f, tween(durationMs, easing = FastOutSlowInEasing)) {
                val t = value.toDouble()
                lat = startLat + (dstLat - startLat) * t
                lon = startLon + (dstLon - startLon) * t
                zoom = startZoom + (z - startZoom) * t
            }
        }
    }

    fun fitPoints(
        pts: List<LatLon>,
        fallbackLat: Double,
        fallbackLon: Double,
        viewW: Float,
        viewH: Float,
        density: Float,
        coverBottomFrac: Float,
        scope: CoroutineScope,
        minZoom: Double = 4.0,
        maxZoom: Double = 14.5,
        durationMs: Int = 280
    ) {
        val visibleH = max(140f, (1f - coverBottomFrac) * viewH)
        val visibleCenterY = visibleH / 2f
        if (pts.isEmpty()) {
            easeTo(fallbackLat, fallbackLon, 10.5, viewW, viewH, density, scope, viewW / 2f, visibleCenterY, durationMs)
            return
        }
        if (pts.size == 1) {
            easeTo(pts[0].lat, pts[0].lon, max(zoom, 13.0).coerceAtMost(maxZoom), viewW, viewH, density, scope, viewW / 2f, visibleCenterY, durationMs)
            return
        }
        val minLat = pts.minOf { it.lat }
        val maxLat = pts.maxOf { it.lat }
        val minLon = pts.minOf { it.lon }
        val maxLon = pts.maxOf { it.lon }
        val midLat = (minLat + maxLat) / 2.0
        val midLon = (minLon + maxLon) / 2.0
        val spanLat = max(0.002, maxLat - minLat)
        val spanLon = max(0.002, maxLon - minLon)
        val tilePx = 256.0 * density
        val usableW = max(120.0, viewW * 0.72)
        val usableH = max(120.0, visibleH * 0.72)
        val zLon = ln((usableW * 360.0) / (spanLon * tilePx)) / ln(2.0)
        val zLat = ln((usableH * 180.0) / (spanLat * tilePx)) / ln(2.0)
        val targetZoom = minOf(zLon, zLat).coerceIn(minZoom, maxZoom)
        easeTo(midLat, midLon, targetZoom, viewW, viewH, density, scope, viewW / 2f, visibleCenterY, durationMs)
    }

    companion object {
        const val MIN_ZOOM = 3.0
        const val MAX_ZOOM = 18.5
    }
}

@Composable
fun rememberMapCameraState(
    initialLat: Double,
    initialLon: Double,
    initialZoom: Double
): MapCameraState = remember {
    MapCameraState(initialLat, initialLon, initialZoom)
}

/**
 * Silky-smooth MapLibre-grade map gestures:
 * - Immediate touch-down cancels any active fling/easeTo animation.
 * - Low-slop 1-finger pan with VelocityTracker -> smooth 120Hz exponential fling inertia on release.
 * - Simultaneous 2-finger focal-point pinch + pan (no jump when lifting one finger).
 * - Double-tap zooms +1.25 smoothly around the tapped point.
 * - Clean single-tap and long-press callbacks.
 */
fun Modifier.mapGestures(
    camera: MapCameraState,
    density: Float,
    scope: CoroutineScope,
    onTap: ((Offset, Float, Float) -> Unit)? = null,
    onLongPress: ((Offset, Float, Float) -> Unit)? = null,
    tryStartHandleDrag: ((Offset, Float, Float) -> Boolean)? = null,
    onHandleDrag: ((Offset, Float, Float) -> Unit)? = null,
    onHandleDragEnd: ((Offset, Float, Float) -> Unit)? = null,
    onHandleDragCancel: (() -> Unit)? = null
): Modifier = this
    .pointerInput(camera, density, tryStartHandleDrag, onHandleDrag, onHandleDragEnd, onHandleDragCancel) {
        val panSlopPx = 5f * density
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
            val w = size.width.toFloat()
            val h = size.height.toFloat()
            val draggingHandle = tryStartHandleDrag?.invoke(down.position, w, h) == true
            if (draggingHandle) {
                camera.cancelAnimation()
                var lastPos = down.position
                var moved = false
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Main)
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.isEmpty()) break
                    val p = pressed[0]
                    lastPos = p.position
                    if (!moved && hypot(lastPos.x - down.position.x, lastPos.y - down.position.y) > panSlopPx) {
                        moved = true
                    }
                    if (moved) {
                        onHandleDrag?.invoke(lastPos, w, h)
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                }
                if (moved) {
                    onHandleDragEnd?.invoke(lastPos, w, h)
                } else {
                    onHandleDragCancel?.invoke()
                }
                return@awaitEachGesture
            }

            camera.cancelAnimation()
            val tracker = VelocityTracker()
            tracker.addPosition(down.uptimeMillis, down.position)
            var pastSlop = false
            var everPinched = false
            var totalPan = Offset.Zero
            var prevPointerCount = 1

            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val pressed = event.changes.filter { it.pressed }
                if (pressed.isEmpty()) break

                val pointerCount = pressed.size
                if (pointerCount >= 2) {
                    everPinched = true
                    pastSlop = true
                }

                // Skip one frame on 1<->2 finger transitions so centroid change doesn't jump
                if (pointerCount != prevPointerCount) {
                    prevPointerCount = pointerCount
                    if (pastSlop) {
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                    continue
                }

                val pan = event.calculatePan()
                val zoomChange = if (pointerCount >= 2) event.calculateZoom() else 1f
                if (!pastSlop) {
                    totalPan += pan
                    if (hypot(totalPan.x, totalPan.y) > panSlopPx || abs(zoomChange - 1f) > 0.01f) {
                        pastSlop = true
                        // Apply accumulated pan smoothly from the moment drag begins
                        camera.applyPan(totalPan.x, totalPan.y, density)
                    }
                } else {
                    val centroid = event.calculateCentroid(useCurrent = true)
                    if (pointerCount >= 2 && zoomChange != 1f) {
                        camera.applyTransform(centroid, pan, zoomChange, size.width.toFloat(), size.height.toFloat(), density)
                    } else if (pan != Offset.Zero) {
                        camera.applyPan(pan.x, pan.y, density)
                    }
                }

                if (pointerCount == 1 && !everPinched) {
                    val p = pressed[0]
                    tracker.addPosition(p.uptimeMillis, p.position)
                }

                if (pastSlop) {
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
            }

            if (pastSlop && !everPinched) {
                val vel = tracker.calculateVelocity()
                camera.startFling(vel.x, vel.y, density, scope)
            }
        }
    }
    .pointerInput(camera, density, onTap, onLongPress) {
        detectTapGestures(
            onDoubleTap = { tapOffset ->
                val w = size.width.toFloat()
                val h = size.height.toFloat()
                val pt = camera.unproject(tapOffset.x, tapOffset.y, w, h, density)
                camera.easeTo(
                    targetLat = pt.lat,
                    targetLon = pt.lon,
                    targetZoom = (camera.zoom + 1.25).coerceAtMost(MapCameraState.MAX_ZOOM),
                    viewW = w,
                    viewH = h,
                    density = density,
                    scope = scope,
                    targetScreenX = tapOffset.x,
                    targetScreenY = tapOffset.y,
                    durationMs = 240
                )
            },
            onTap = { tapOffset ->
                onTap?.invoke(tapOffset, size.width.toFloat(), size.height.toFloat())
            },
            onLongPress = { offset ->
                onLongPress?.invoke(offset, size.width.toFloat(), size.height.toFloat())
            }
        )
    }
