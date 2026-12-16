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
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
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
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * Per-frame immutable camera projection snapshot captured once at the top of `Canvas.onDraw`.
 *
 * Avoids repeated Compose `SnapshotState` reads and repeated `pow()` / `latToTileY()` / `sin()` /
 * `cos()` calls inside per-node loops when projecting hundreds of map pins.
 */
class MapCameraProjection(
    val camLat: Double,
    val camLon: Double,
    val zoom: Double,
    val bearing: Double,
    val viewW: Float,
    val viewH: Float,
    val density: Float
) {
    val worldScale: Double = 2.0.pow(zoom)
    val tilePx: Double = 256.0 * density
    val worldPx: Double = tilePx * worldScale
    val lonToPx: Double = (worldScale / 360.0) * tilePx
    val camMy: Double = dev.cm4ker.meshnet.app.location.unitMercatorY(camLat)
    val camMx: Double = dev.cm4ker.meshnet.app.location.unitMercatorX(camLon)
    val halfW: Float = viewW / 2f
    val halfH: Float = viewH / 2f
    val rotated: Boolean = abs(bearing) >= 0.05
    val bearingRad: Double = if (rotated) Math.toRadians(-bearing) else 0.0
    val cosB: Float = if (rotated) cos(bearingRad).toFloat() else 1f
    val sinB: Float = if (rotated) sin(bearingRad).toFloat() else 0f

    fun project(targetLat: Double, targetLon: Double): Offset =
        projectMercator(targetLon, dev.cm4ker.meshnet.app.location.unitMercatorY(targetLat))

    fun projectMercator(targetLon: Double, targetMy: Double): Offset {
        val dx = (mapLongitudeDelta(camLon, targetLon) * lonToPx).toFloat()
        val dy = ((targetMy - camMy) * worldPx).toFloat()
        return if (!rotated) {
            Offset(halfW + dx, halfH + dy)
        } else {
            Offset(
                halfW + dx * cosB - dy * sinB,
                halfH + dx * sinB + dy * cosB
            )
        }
    }
}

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
    /** Map rotation clockwise from north in degrees (`0.0` = north up). */
    var bearing by mutableDoubleStateOf(0.0)

    private var animJob: Job? = null

    fun cancelAnimation() {
        animJob?.cancel()
        animJob = null
    }

    private fun normBearing(deg: Double): Double = ((deg % 360.0) + 360.0) % 360.0

    fun snapshotProjection(
        viewW: Float,
        viewH: Float,
        density: Float,
        minZoom: Double = MIN_ZOOM,
        maxZoom: Double = MAX_ZOOM
    ): MapCameraProjection = MapCameraProjection(
        camLat = lat,
        camLon = lon,
        zoom = zoom.coerceIn(minZoom, maxZoom),
        bearing = bearing,
        viewW = viewW,
        viewH = viewH,
        density = density
    )

    fun project(targetLat: Double, targetLon: Double, viewW: Float, viewH: Float, density: Float): Offset {
        val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val tilePx = 256.0 * density
        val cTy = OsmTileCache.latToTileY(lat, z)
        val dx = (mapLongitudeDelta(lon, targetLon) * (2.0.pow(z) / 360.0) * tilePx).toFloat()
        val dy = ((OsmTileCache.latToTileY(targetLat, z) - cTy) * tilePx).toFloat()
        if (abs(bearing) < 0.05) {
            return Offset(viewW / 2f + dx, viewH / 2f + dy)
        }
        val rad = Math.toRadians(-bearing)
        val cosB = cos(rad).toFloat()
        val sinB = sin(rad).toFloat()
        return Offset(
            viewW / 2f + dx * cosB - dy * sinB,
            viewH / 2f + dx * sinB + dy * cosB
        )
    }

    fun unproject(screenX: Float, screenY: Float, viewW: Float, viewH: Float, density: Float): LatLon {
        val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val tilePx = 256.0 * density
        val sx = screenX - viewW / 2.0
        val sy = screenY - viewH / 2.0
        val (wx, wy) = if (abs(bearing) < 0.05) {
            sx to sy
        } else {
            val rad = Math.toRadians(bearing)
            val cosB = cos(rad)
            val sinB = sin(rad)
            (sx * cosB - sy * sinB) to (sx * sinB + sy * cosB)
        }
        val tx = OsmTileCache.lonToTileX(lon, z) + wx / tilePx
        val ty = OsmTileCache.latToTileY(lat, z) + wy / tilePx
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
        targetScreenY: Float = viewH / 2f,
        targetBearing: Double = bearing
    ): Pair<Double, Double> {
        val z = targetZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val tilePx = 256.0 * density
        val sx = targetScreenX - viewW / 2.0
        val sy = targetScreenY - viewH / 2.0
        val (wx, wy) = if (abs(targetBearing) < 0.05) {
            sx to sy
        } else {
            val rad = Math.toRadians(targetBearing)
            val cosB = cos(rad)
            val sinB = sin(rad)
            (sx * cosB - sy * sinB) to (sx * sinB + sy * cosB)
        }
        val tx = OsmTileCache.lonToTileX(targetLon, z) - wx / tilePx
        val ty = OsmTileCache.latToTileY(targetLat, z) - wy / tilePx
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
        targetScreenY: Float = viewH / 2f,
        targetBearing: Double = bearing
    ) {
        cancelAnimation()
        val z = targetZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val b = normBearing(targetBearing)
        val (dstLat, dstLon) = cameraForPointAt(targetLat, targetLon, z, viewW, viewH, density, targetScreenX, targetScreenY, b)
        lat = dstLat
        lon = dstLon
        zoom = z
        bearing = b
    }

    fun applyPan(dx: Float, dy: Float, density: Float) {
        if (dx == 0f && dy == 0f) return
        val z = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val tilePx = 256.0 * density
        val (wx, wy) = if (abs(bearing) < 0.05) {
            dx.toDouble() to dy.toDouble()
        } else {
            val rad = Math.toRadians(bearing)
            val cosB = cos(rad)
            val sinB = sin(rad)
            (dx * cosB - dy * sinB) to (dx * sinB + dy * cosB)
        }
        val nextTx = OsmTileCache.lonToTileX(lon, z) - wx / tilePx
        val nextTy = OsmTileCache.latToTileY(lat, z) - wy / tilePx
        lon = OsmTileCache.tileXToLon(nextTx, z)
        lat = OsmTileCache.tileYToLat(nextTy, z)
    }

    /** Exact focal-point pinch + rotate + pan: geographic point under `centroid` stays locked under fingers. */
    fun applyTransform(
        centroid: Offset,
        pan: Offset,
        zoomFactor: Float,
        viewW: Float,
        viewH: Float,
        density: Float,
        rotationDeg: Float = 0f
    ) {
        val tilePx = 256.0 * density
        val oldZoom = zoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val nextZoom = if (zoomFactor > 0f && zoomFactor != 1f) {
            (oldZoom + ln(zoomFactor.toDouble()) / ln(2.0)).coerceIn(MIN_ZOOM, MAX_ZOOM)
        } else oldZoom
        val oldBearing = bearing
        val nextBearing = if (rotationDeg != 0f) normBearing(oldBearing - rotationDeg.toDouble()) else oldBearing

        val tx0 = OsmTileCache.lonToTileX(lon, oldZoom)
        val ty0 = OsmTileCache.latToTileY(lat, oldZoom)
        val sx0 = centroid.x - viewW / 2.0
        val sy0 = centroid.y - viewH / 2.0
        val sx1 = centroid.x + pan.x - viewW / 2.0
        val sy1 = centroid.y + pan.y - viewH / 2.0

        val (wx0, wy0) = if (abs(oldBearing) < 0.05) {
            sx0 to sy0
        } else {
            val rad0 = Math.toRadians(oldBearing)
            val cos0 = cos(rad0)
            val sin0 = sin(rad0)
            (sx0 * cos0 - sy0 * sin0) to (sx0 * sin0 + sy0 * cos0)
        }
        val (wx1, wy1) = if (abs(nextBearing) < 0.05) {
            sx1 to sy1
        } else {
            val rad1 = Math.toRadians(nextBearing)
            val cos1 = cos(rad1)
            val sin1 = sin(rad1)
            (sx1 * cos1 - sy1 * sin1) to (sx1 * sin1 + sy1 * cos1)
        }
        val focusTx = tx0 + wx0 / tilePx
        val focusTy = ty0 + wy0 / tilePx
        val scale = 2.0.pow(nextZoom - oldZoom)
        val newTx = focusTx * scale - wx1 / tilePx
        val newTy = focusTy * scale - wy1 / tilePx
        zoom = nextZoom
        bearing = nextBearing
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
        durationMs: Int = 260,
        targetBearing: Double? = null,
        easing: androidx.compose.animation.core.Easing = FastOutSlowInEasing
    ) {
        val z = targetZoom.coerceIn(MIN_ZOOM, MAX_ZOOM)
        val dstBearing = normBearing(targetBearing ?: bearing)
        val (dstLat, dstLon) = cameraForPointAt(targetLat, targetLon, z, viewW, viewH, density, targetScreenX, targetScreenY, dstBearing)
        cancelAnimation()
        if (durationMs <= 0) {
            lat = dstLat
            lon = dstLon
            zoom = z
            bearing = dstBearing
            return
        }
        val startLat = lat
        val startLon = lon
        val deltaLon = mapLongitudeDelta(startLon, dstLon)
        val startZoom = zoom
        val startBearing = normBearing(bearing)
        var deltaBearing = dstBearing - startBearing
        if (deltaBearing > 180.0) deltaBearing -= 360.0
        if (deltaBearing < -180.0) deltaBearing += 360.0
        animJob = scope.launch {
            val anim = Animatable(0f)
            anim.animateTo(1f, tween(durationMs, easing = easing)) {
                val t = value.toDouble()
                lat = startLat + (dstLat - startLat) * t
                lon = wrapMapLongitude(startLon + deltaLon * t)
                zoom = startZoom + (z - startZoom) * t
                bearing = normBearing(startBearing + deltaBearing * t)
            }
        }
    }

    fun resetBearingNorth(scope: CoroutineScope, durationMs: Int = 240) {
        val startBearing = normBearing(bearing)
        if (startBearing < 0.05 || startBearing > 359.95) {
            bearing = 0.0
            return
        }
        cancelAnimation()
        var delta = -startBearing
        if (delta < -180.0) delta += 360.0
        animJob = scope.launch {
            val anim = Animatable(0f)
            anim.animateTo(1f, tween(durationMs, easing = FastOutSlowInEasing)) {
                bearing = normBearing(startBearing + delta * value.toDouble())
            }
            bearing = 0.0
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
        durationMs: Int = 280,
        targetBearing: Double? = null,
        padTopPx: Float = 56f * density,
        padBottomPx: Float = 40f * density,
        padLeftPx: Float = 40f * density,
        padRightPx: Float = 64f * density
    ) {
        val bottomCoveredPx = coverBottomFrac.coerceIn(0f, 0.92f) * viewH
        val visibleAboveSheetH = max(140f, viewH - bottomCoveredPx)
        val safeTop = padTopPx.coerceIn(0f, visibleAboveSheetH * 0.42f)
        val safeBottom = padBottomPx.coerceIn(0f, visibleAboveSheetH * 0.25f)
        val safeLeft = padLeftPx.coerceIn(0f, viewW * 0.25f)
        val safeRight = padRightPx.coerceIn(0f, viewW * 0.35f)
        val usableW = max(100.0, (viewW - safeLeft - safeRight).toDouble())
        val usableH = max(100.0, (visibleAboveSheetH - safeTop - safeBottom).toDouble())
        val targetCenterX = safeLeft + usableW.toFloat() / 2f
        val targetCenterY = safeTop + usableH.toFloat() / 2f
        if (pts.isEmpty()) {
            easeTo(fallbackLat, fallbackLon, 10.5, viewW, viewH, density, scope, targetCenterX, targetCenterY, durationMs, targetBearing)
            return
        }
        if (pts.size == 1) {
            easeTo(pts[0].lat, pts[0].lon, max(zoom, 13.0).coerceAtMost(maxZoom), viewW, viewH, density, scope, targetCenterX, targetCenterY, durationMs, targetBearing)
            return
        }
        val minLat = pts.minOf { it.lat }
        val maxLat = pts.maxOf { it.lat }
        val lonArc = mapLongitudeArc(pts.map { it.lon })
        val minMy = OsmTileCache.latToTileY(maxLat, 0.0)
        val maxMy = OsmTileCache.latToTileY(minLat, 0.0)
        val midLon = lonArc.center
        val midLat = OsmTileCache.tileYToLat((minMy + maxMy) / 2.0, 0.0)
        val spanMx = max(0.002, lonArc.spanDegrees) / 360.0
        val spanMy = max(0.002 / 180.0, abs(maxMy - minMy))
        val tilePx = 256.0 * density
        val zLon = ln(usableW / (spanMx * tilePx)) / ln(2.0)
        val zLat = ln(usableH / (spanMy * tilePx)) / ln(2.0)
        val targetZoom = minOf(zLon, zLat).coerceIn(minZoom, maxZoom)
        easeTo(midLat, midLon, targetZoom, viewW, viewH, density, scope, targetCenterX, targetCenterY, durationMs, targetBearing)
    }

    companion object {
        const val MIN_ZOOM = 3.0
        const val MAX_ZOOM = 18.5
    }
}

private val MapCameraStateSaver = listSaver<MapCameraState, Double>(
    save = { listOf(it.lat, it.lon, it.zoom, it.bearing) },
    restore = { list ->
        MapCameraState(
            initialLat = list.getOrElse(0) { 55.0 },
            initialLon = list.getOrElse(1) { 73.37 },
            initialZoom = list.getOrElse(2) { 10.5 }
        ).apply {
            bearing = list.getOrElse(3) { 0.0 }
        }
    }
)

@Composable
fun rememberMapCameraState(
    initialLat: Double,
    initialLon: Double,
    initialZoom: Double
): MapCameraState = rememberSaveable(saver = MapCameraStateSaver) {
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
    onUserMove: (() -> Unit)? = null,
    onUserPinchZoom: ((Double) -> Unit)? = null,
    tryStartHandleDrag: ((Offset, Float, Float) -> Boolean)? = null,
    onHandleDrag: ((Offset, Float, Float) -> Unit)? = null,
    onHandleDragEnd: ((Offset, Float, Float) -> Unit)? = null,
    onHandleDragCancel: (() -> Unit)? = null
): Modifier = this
    .pointerInput(camera, density, onUserMove, onUserPinchZoom, tryStartHandleDrag, onHandleDrag, onHandleDragEnd, onHandleDragCancel) {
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
            var rotationUnlocked = abs(camera.bearing) > 0.5
            var cumulativeRot = 0f
            var totalPan = Offset.Zero
            var prevPointerCount = 1

            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val pressed = event.changes.filter { it.pressed }
                if (pressed.isEmpty()) break

                val pointerCount = pressed.size
                if (pointerCount >= 2) {
                    if (!everPinched && onUserPinchZoom == null) onUserMove?.invoke()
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
                val rawRot = if (pointerCount >= 2) event.calculateRotation() else 0f
                val rotApply = if (pointerCount >= 2 && rawRot != 0f) {
                    if (!rotationUnlocked) {
                        cumulativeRot += rawRot
                        if (abs(cumulativeRot) >= 6f) {
                            rotationUnlocked = true
                            cumulativeRot
                        } else 0f
                    } else rawRot
                } else 0f
                if (rotApply != 0f) {
                    onUserMove?.invoke()
                }

                if (!pastSlop) {
                    totalPan += pan
                    if (hypot(totalPan.x, totalPan.y) > panSlopPx || abs(zoomChange - 1f) > 0.01f) {
                        pastSlop = true
                        onUserMove?.invoke()
                        // Apply accumulated pan smoothly from the moment drag begins
                        camera.applyPan(totalPan.x, totalPan.y, density)
                    }
                } else {
                    val centroid = event.calculateCentroid(useCurrent = true)
                    if (pointerCount >= 2 && (zoomChange != 1f || rotApply != 0f)) {
                        camera.applyTransform(
                            centroid = centroid,
                            pan = pan,
                            zoomFactor = zoomChange,
                            viewW = size.width.toFloat(),
                            viewH = size.height.toFloat(),
                            density = density,
                            rotationDeg = rotApply
                        )
                        if (zoomChange != 1f) {
                            onUserPinchZoom?.invoke(camera.zoom)
                        }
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
    .pointerInput(camera, density, onTap, onLongPress, onUserPinchZoom) {
        detectTapGestures(
            onDoubleTap = { tapOffset ->
                val w = size.width.toFloat()
                val h = size.height.toFloat()
                val pt = camera.unproject(tapOffset.x, tapOffset.y, w, h, density)
                val targetZoom = (camera.zoom + 1.25).coerceAtMost(MapCameraState.MAX_ZOOM)
                onUserPinchZoom?.invoke(targetZoom)
                camera.easeTo(
                    targetLat = pt.lat,
                    targetLon = pt.lon,
                    targetZoom = targetZoom,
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
