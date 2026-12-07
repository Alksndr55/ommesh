package dev.cm4ker.meshnet.app.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.LruCache
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asinh
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tan

/**
 * Persistent OSM raster tile loader with RAM LRU (256 tiles) + persistent disk cache
 * (`filesDir/osm_tiles`, 30-day TTL with stale-if-offline fallback, ~80MB cap matching
 * `apps/web/src/lib/tiles.ts`), pre-baked HiDPI thumbnail cache (`filesDir/place_thumbs`),
 * bounded network concurrency, in-flight deduplication, and cached dark/light Paints matching
 * `apps/web/src/components/mapStyle.ts`.
 */
object OsmTileCache {
    private const val TILE_MAX_AGE_MS = 30L * 24L * 60L * 60L * 1000L
    private const val MAX_DISK_TILES = 4000
    private const val MAX_DISK_THUMBS = 240

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mem = LruCache<String, Bitmap>(256)
    // Pre-tinted opaque RGB_565 RAM caches (zero per-frame ColorMatrix GPU pass, 2x less GPU bandwidth!)
    private val renderedLightMem = LruCache<String, Bitmap>(384)
    private val renderedDarkMem = LruCache<String, Bitmap>(384)
    private val inFlight = ConcurrentHashMap<String, Deferred<Bitmap?>>()
    private val renderedInFlight = ConcurrentHashMap<String, Boolean>()
    private val fetchPermits = Semaphore(8)
    private val tileWrites = AtomicInteger(0)

    private val thumbMem = LruCache<String, Bitmap>(96)
    private val thumbWrites = AtomicInteger(0)

    /** Coalesced 60/120Hz redraw counter read ONLY inside Canvas draw scope (zero recompositions!). */
    val tileVersion = mutableIntStateOf(0)
    private val bumpPending = AtomicBoolean(false)

    private fun scheduleTileRedraw() {
        if (bumpPending.compareAndSet(false, true)) {
            scope.launch(Dispatchers.Main.immediate) {
                delay(16L)
                bumpPending.set(false)
                tileVersion.intValue += 1
            }
        }
    }

    private val lightPaintCached: Paint by lazy { Paint(Paint.FILTER_BITMAP_FLAG) }
    private val darkPaintCached: Paint by lazy { buildDarkPaint() }

    /**
     * Exact equivalent of `mapStyle.ts` dark mode:
     * invert(1) + hue-rotate(180deg) + brightness(0.92) + contrast(0.88) + saturate(0.55).
     */
    fun tilePaint(isDark: Boolean): Paint = if (isDark) darkPaintCached else lightPaintCached

    private fun buildDarkPaint(): Paint {
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        // Invert RGB
        val invert = ColorMatrix(
            floatArrayOf(
                -1f, 0f, 0f, 0f, 255f,
                0f, -1f, 0f, 0f, 255f,
                0f, 0f, -1f, 0f, 255f,
                0f, 0f, 0f, 1f, 0f
            )
        )
        // Hue-rotate 180 deg (approx luminance-preserving)
        val hue180 = ColorMatrix(
            floatArrayOf(
                -0.574f, 1.430f, 0.144f, 0f, 0f,
                0.426f, 0.430f, 0.144f, 0f, 0f,
                0.426f, 1.430f, -0.856f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
        )
        val sat = ColorMatrix().apply { setSaturation(0.55f) }
        val contrastScale = 0.88f
        val contrastTranslate = 128f * (1f - contrastScale)
        val bc = ColorMatrix(
            floatArrayOf(
                0.92f * contrastScale, 0f, 0f, 0f, 0.92f * contrastTranslate,
                0f, 0.92f * contrastScale, 0f, 0f, 0.92f * contrastTranslate,
                0f, 0f, 0.92f * contrastScale, 0f, 0.92f * contrastTranslate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        val combined = ColorMatrix()
        combined.postConcat(invert)
        combined.postConcat(hue180)
        combined.postConcat(sat)
        combined.postConcat(bc)
        paint.colorFilter = ColorMatrixColorFilter(combined)
        return paint
    }

    /** Zero-I/O memory-only lookup safe to call inside `Canvas.onDraw` at 120fps. */
    fun peek(z: Int, x: Int, y: Int): Bitmap? {
        val n = 1 shl z
        val wrapX = ((x % n) + n) % n
        if (y < 0 || y >= n) return null
        return mem.get("$z/$wrapX/$y")
    }

    /** Zero-I/O memory-only lookup of a pre-baked HiDPI opaque RGB_565 place thumbnail. */
    fun peekThumb(key: String): Bitmap? = thumbMem.get(key)

    /** Fast disk lookup of a pre-baked HiDPI place thumbnail (survives app restarts & offline). */
    suspend fun loadDiskThumb(context: Context, key: String): Bitmap? {
        thumbMem.get(key)?.let { return it }
        val appCtx = context.applicationContext
        return withContext(Dispatchers.IO) {
            thumbMem.get(key)?.let { return@withContext it }
            val file = File(File(appCtx.filesDir, "place_thumbs"), "$key.jpg")
            if (!file.isFile || file.length() <= 128L) return@withContext null
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
            val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return@withContext null
            bmp.prepareToDraw()
            thumbMem.put(key, bmp)
            bmp
        }
    }

    /**
     * Bakes stitched HiDPI OSM tiles (with dark/light ColorMatrix already applied!) into a single
     * opaque `RGB_565` hardware-ready `Bitmap` (4.5x less GPU memory/bandwidth than 3x ARGB_8888),
     * caches it in RAM, and saves it persistently to `filesDir/place_thumbs`.
     */
    suspend fun bakeAndCacheThumb(
        context: Context,
        key: String,
        widthPx: Int,
        heightPx: Int,
        tileZoom: Int,
        cxTile: Double,
        cyTile: Double,
        tilePx: Float,
        minTx: Int,
        maxTx: Int,
        minTy: Int,
        maxTy: Int,
        isDark: Boolean
    ): Bitmap? {
        if (widthPx <= 0 || heightPx <= 0) return null
        val appCtx = context.applicationContext
        return withContext(Dispatchers.IO) {
            val out = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.RGB_565)
            val canvas = Canvas(out)
            canvas.drawColor(if (isDark) 0xFF1E2228.toInt() else 0xFFE7ECEF.toInt())
            val paint = tilePaint(isDark)
            val rect = RectF()
            var drewAny = false
            for (ty in minTy..maxTy) {
                for (tx in minTx..maxTx) {
                    val bmp = peek(tileZoom, tx, ty) ?: continue
                    val left = widthPx / 2f + ((tx - cxTile) * tilePx).toFloat()
                    val top = heightPx / 2f + ((ty - cyTile) * tilePx).toFloat()
                    rect.set(left, top, left + tilePx + 0.5f, top + tilePx + 0.5f)
                    canvas.drawBitmap(bmp, null, rect, paint)
                    drewAny = true
                }
            }
            if (!drewAny) {
                out.recycle()
                return@withContext null
            }
            out.prepareToDraw()
            thumbMem.put(key, out)
            runCatching {
                val dir = File(appCtx.filesDir, "place_thumbs")
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, "$key.jpg")
                FileOutputStream(file).use { fos ->
                    out.compress(Bitmap.CompressFormat.JPEG, 92, fos)
                }
                if (thumbWrites.incrementAndGet() % 40 == 0) {
                    pruneDir(dir, MAX_DISK_THUMBS)
                }
            }
            out
        }
    }

    /** Fast disk-only tile check so cached tiles load immediately without any scroll debounce. */
    suspend fun loadDiskTile(context: Context, z: Int, x: Int, y: Int): Bitmap? {
        val n = 1 shl z
        val wrapX = ((x % n) + n) % n
        if (y < 0 || y >= n) return null
        val key = "$z/$wrapX/$y"
        mem.get(key)?.let { return it }
        val appCtx = context.applicationContext
        return withContext(Dispatchers.IO) {
            mem.get(key)?.let { return@withContext it }
            val file = findExistingTileFile(appCtx, z, wrapX, y) ?: return@withContext null
            val bytes = runCatching { file.readBytes() }.getOrNull() ?: return@withContext null
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@withContext null
            bmp.prepareToDraw()
            mem.put(key, bmp)
            bmp
        }
    }

    /** Deduplicated, concurrency-bounded suspend tile loader (persistent disk -> OSM HTTP). */
    suspend fun fetchTile(context: Context, z: Int, x: Int, y: Int): Bitmap? {
        val n = 1 shl z
        val wrapX = ((x % n) + n) % n
        if (y < 0 || y >= n) return null
        val key = "$z/$wrapX/$y"
        mem.get(key)?.let { return it }

        val existing = inFlight[key]
        if (existing != null) return existing.await()

        val deferred = CompletableDeferred<Bitmap?>()
        val prev = inFlight.putIfAbsent(key, deferred)
        if (prev != null) return prev.await()

        val appCtx = context.applicationContext
        scope.launch {
            try {
                val bmp = fetchPermits.withPermit {
                    loadTileBlocking(appCtx, z, wrapX, y)
                }
                if (bmp != null) {
                    mem.put(key, bmp)
                }
                deferred.complete(bmp)
            } catch (_: Throwable) {
                deferred.complete(null)
            } finally {
                inFlight.remove(key, deferred)
            }
        }
        return deferred.await()
    }

    private fun findExistingTileFile(context: Context, z: Int, wrapX: Int, y: Int): File? {
        val persistent = File(File(context.filesDir, "osm_tiles"), "$z/$wrapX/$y.png")
        if (persistent.isFile && persistent.length() > 128L) return persistent
        val legacy = File(File(context.cacheDir, "osm_tiles"), "$z/$wrapX/$y.png")
        if (legacy.isFile && legacy.length() > 128L) return legacy
        return null
    }

    private fun loadTileBlocking(context: Context, z: Int, wrapX: Int, y: Int): Bitmap? {
        val persistentRoot = File(context.filesDir, "osm_tiles")
        val targetFile = File(persistentRoot, "$z/$wrapX/$y.png")
        val existing = findExistingTileFile(context, z, wrapX, y)
        val now = System.currentTimeMillis()
        if (existing != null && now - existing.lastModified() < TILE_MAX_AGE_MS) {
            val bytes = runCatching { existing.readBytes() }.getOrNull()
            if (bytes != null) {
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bmp != null) {
                    bmp.prepareToDraw()
                    return bmp
                }
            }
        }
        val netBytes = runCatching {
            val conn = (URL("https://tile.openstreetmap.org/$z/$wrapX/$y.png").openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 8000
                setRequestProperty("User-Agent", "Ommesh-Android/0.13 (https://ommesh.ru)")
            }
            try {
                if (conn.responseCode == 200) {
                    val data = conn.inputStream.readBytes()
                    targetFile.parentFile?.mkdirs()
                    targetFile.writeBytes(data)
                    if (tileWrites.incrementAndGet() % 100 == 0) {
                        pruneDir(persistentRoot, MAX_DISK_TILES)
                    }
                    data
                } else null
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
        val bytes = netBytes ?: existing?.let { runCatching { it.readBytes() }.getOrNull() } ?: return null
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        bmp.prepareToDraw()
        return bmp
    }

    private fun pruneDir(root: File, maxFiles: Int) {
        runCatching {
            val all = root.walkTopDown().filter { it.isFile }.toList()
            if (all.size <= maxFiles) return
            val dropCount = all.size - (maxFiles * 9 / 10)
            all.sortedBy { it.lastModified() }.take(dropCount).forEach { it.delete() }
        }
    }

    /** Zero-I/O lookup of a pre-tinted opaque RGB_565 map tile (ready to blit with plain FILTER_BITMAP_FLAG). */
    fun peekRendered(z: Int, x: Int, y: Int, isDark: Boolean): Bitmap? {
        if (z < 0 || z > 19) return null
        val n = 1 shl z
        val wrapX = ((x % n) + n) % n
        if (y < 0 || y >= n) return null
        val key = "$z/$wrapX/$y"
        return (if (isDark) renderedDarkMem else renderedLightMem).get(key)
    }

    private fun bakeRenderedTile(raw: Bitmap, isDark: Boolean): Bitmap {
        val out = Bitmap.createBitmap(raw.width, raw.height, Bitmap.Config.RGB_565)
        val c = Canvas(out)
        c.drawBitmap(raw, 0f, 0f, if (isDark) darkPaintCached else lightPaintCached)
        out.prepareToDraw()
        return out
    }

    /**
     * Requests a pre-tinted opaque RGB_565 tile asynchronously.
     * Disk hits bypass the HTTP semaphore completely (~1ms) so cached areas never stutter;
     * multiple arriving tiles coalesce into a single `tileVersion` redraw.
     */
    fun requestRenderedTile(context: Context, z: Int, x: Int, y: Int, isDark: Boolean) {
        if (z < 0 || z > 19) return
        val n = 1 shl z
        val wrapX = ((x % n) + n) % n
        if (y < 0 || y >= n) return
        val key = "$z/$wrapX/$y"
        val cache = if (isDark) renderedDarkMem else renderedLightMem
        if (cache.get(key) != null) return
        val reqKey = "${if (isDark) "d" else "l"}:$key"
        if (renderedInFlight.putIfAbsent(reqKey, true) != null) return

        val appCtx = context.applicationContext
        scope.launch {
            try {
                // Fast path 1: raw tile already in RAM
                val raw = mem.get(key)
                    // Fast path 2: disk hit with ZERO HTTP semaphore wait!
                    ?: loadFreshDiskTileBlocking(appCtx, z, wrapX, y)?.also { mem.put(key, it) }
                    // Network path: concurrency-bounded & deduplicated
                    ?: fetchTile(appCtx, z, wrapX, y)
                if (raw != null) {
                    val baked = bakeRenderedTile(raw, isDark)
                    cache.put(key, baked)
                    scheduleTileRedraw()
                }
            } finally {
                renderedInFlight.remove(reqKey)
            }
        }
    }

    private fun loadFreshDiskTileBlocking(context: Context, z: Int, wrapX: Int, y: Int): Bitmap? {
        val existing = findExistingTileFile(context, z, wrapX, y) ?: return null
        if (System.currentTimeMillis() - existing.lastModified() >= TILE_MAX_AGE_MS) return null
        val bytes = runCatching { existing.readBytes() }.getOrNull() ?: return null
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    /**
     * MapLibre-style seamless tile renderer:
     * 1. Blits pre-tinted opaque RGB_565 tiles (ZERO per-frame ColorMatrix GPU pass).
     * 2. When a tile is still loading: falls back first to 4 child tiles `(z+1)` when zooming out,
     *    then walks up to 5 ancestor levels `(z-1..z-5)` cropping the exact sub-rect -> ZERO grey flashes!
     * 3. Prefetches a 1-tile ring around the visible viewport so panning reveals already-decoded tiles!
     */
    fun drawMapTiles(
        nativeCanvas: Canvas,
        context: Context,
        w: Float,
        h: Float,
        camLat: Double,
        camLon: Double,
        camZoom: Double,
        density: Float,
        isDark: Boolean,
        dst: RectF,
        src: Rect,
        bearingDeg: Double = 0.0,
        visibleBottomPx: Float = h
    ) {
        val effBottom = visibleBottomPx.coerceIn(0f, h)
        if (effBottom <= 1f) return
        val mapZoom = camZoom.coerceIn(3.0, 18.5)
        val tileZ = floor(mapZoom).toInt().coerceIn(3, 18)
        val scaleFactor = 2.0.pow(mapZoom - tileZ).toFloat()
        val tileDrawSize = 256f * density * scaleFactor

        val cTxAtZ = lonToTileX(camLon, tileZ.toDouble())
        val cTyAtZ = latToTileY(camLat, tileZ.toDouble())
        val hiDpi = density >= 1.5f && tileZ < 19
        val drawTileZ = if (hiDpi) tileZ + 1 else tileZ
        val drawTileSize = if (hiDpi) tileDrawSize / 2f else tileDrawSize
        val cTxDraw = if (hiDpi) cTxAtZ * 2.0 else cTxAtZ
        val cTyDraw = if (hiDpi) cTyAtZ * 2.0 else cTyAtZ

        val cx = w / 2f
        val cy = h / 2f
        val rotated = abs(bearingDeg) >= 0.05
        val spanX = if (rotated) hypot(w, h) / 2f else cx
        val minTx = tileIndex(cTxDraw - spanX / drawTileSize)
        val maxTx = tileIndex(cTxDraw + spanX / drawTileSize)
        val minTy = if (rotated) tileIndex(cTyDraw - hypot(w, h) / 2f / drawTileSize)
            else tileIndex(cTyDraw - cy / drawTileSize)
        val maxTy = if (rotated) tileIndex(cTyDraw + hypot(w, h) / 2f / drawTileSize)
            else tileIndex(cTyDraw + (effBottom - cy) / drawTileSize)

        val blitPaint = lightPaintCached
        val maxIdx = 1 shl drawTileZ

        if (rotated) {
            nativeCanvas.save()
            nativeCanvas.rotate((-bearingDeg).toFloat(), cx, cy)
        }
        try {
            for (ty in minTy..maxTy) {
                if (ty < 0 || ty >= maxIdx) continue
                for (tx in minTx..maxTx) {
                    val left = cx + ((tx - cTxDraw) * drawTileSize).toFloat()
                    val top = cy + ((ty - cTyDraw) * drawTileSize).toFloat()
                    dst.set(left, top, left + drawTileSize + 0.75f, top + drawTileSize + 0.75f)
                    val exact = peekRendered(drawTileZ, tx, ty, isDark)
                    if (exact != null) {
                        nativeCanvas.drawBitmap(exact, null, dst, blitPaint)
                    } else {
                        requestRenderedTile(context, drawTileZ, tx, ty, isDark)
                        var drewFallback = false
                        // 1) Zooming OUT: try 4 child quadrants at (drawTileZ + 1) for crisp instant coverage
                        if (drawTileZ < 19) {
                            val halfSize = drawTileSize / 2f
                            var childHits = 0
                            for (cyOff in 0..1) {
                                for (cxOff in 0..1) {
                                    val child = peekRendered(drawTileZ + 1, (tx shl 1) + cxOff, (ty shl 1) + cyOff, isDark)
                                    if (child != null) {
                                        val cl = left + cxOff * halfSize
                                        val ct = top + cyOff * halfSize
                                        dst.set(cl, ct, cl + halfSize + 0.75f, ct + halfSize + 0.75f)
                                        nativeCanvas.drawBitmap(child, null, dst, blitPaint)
                                        childHits++
                                    }
                                }
                            }
                            if (childHits == 4) drewFallback = true
                            dst.set(left, top, left + drawTileSize + 0.75f, top + drawTileSize + 0.75f)
                        }
                        // 2) Zooming IN (or partial children): walk ancestors (z-1..z-5) cropping exact sub-rect
                        if (!drewFallback) {
                            for (delta in 1..5) {
                                val az = drawTileZ - delta
                                if (az < 2) break
                                val shift = 1 shl delta
                                val ancX = floor(tx.toDouble() / shift.toDouble()).toInt()
                                val ancY = ty shr delta
                                val anc = peekRendered(az, ancX, ancY, isDark)
                                if (anc != null) {
                                    val subW = anc.width / shift
                                    val subH = anc.height / shift
                                    val mask = shift - 1
                                    val qx = (tx and mask) * subW
                                    val qy = (ty and mask) * subH
                                    src.set(qx, qy, (qx + subW).coerceAtLeast(qx + 1), (qy + subH).coerceAtLeast(qy + 1))
                                    nativeCanvas.drawBitmap(anc, src, dst, blitPaint)
                                    break
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            if (rotated) nativeCanvas.restore()
        }

        // 1-tile prefetch ring around the visible viewport so panning glides into already-decoded tiles!
        for (ty in (minTy - 1)..(maxTy + 1)) {
            if (ty < 0 || ty >= maxIdx) continue
            for (tx in (minTx - 1)..(maxTx + 1)) {
                if (tx in minTx..maxTx && ty in minTy..maxTy) continue
                if (peekRendered(drawTileZ, tx, ty, isDark) == null) {
                    requestRenderedTile(context, drawTileZ, tx, ty, isDark)
                }
            }
        }
    }

    fun getOrFetch(context: Context, z: Int, x: Int, y: Int, onReady: () -> Unit): Bitmap? {
        peek(z, x, y)?.let { return it }
        val n = 1 shl z
        val wrapX = ((x % n) + n) % n
        if (y < 0 || y >= n) return null
        val key = "$z/$wrapX/$y"
        if (inFlight.containsKey(key)) return null
        val appCtx = context.applicationContext
        scope.launch {
            val bmp = fetchTile(appCtx, z, wrapX, y)
            if (bmp != null) {
                withContext(Dispatchers.Main.immediate) { onReady() }
            }
        }
        return null
    }

    fun lonToTileX(lon: Double, zoom: Double): Double = ((lon + 180.0) / 360.0) * 2.0.pow(zoom)

    fun latToTileY(lat: Double, zoom: Double): Double {
        val rad = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        return (1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) / 2.0 * 2.0.pow(zoom)
    }

    fun tileXToLon(tx: Double, zoom: Double): Double {
        val world = 2.0.pow(zoom)
        var lon = (tx / world) * 360.0 - 180.0
        while (lon < -180.0) lon += 360.0
        while (lon > 180.0) lon -= 360.0
        return lon
    }

    fun tileYToLat(ty: Double, zoom: Double): Double {
        val world = 2.0.pow(zoom)
        val clamped = (ty / world).coerceIn(0.0, 1.0)
        val n = PI - 2.0 * PI * clamped
        return Math.toDegrees(kotlin.math.atan(kotlin.math.sinh(n))).coerceIn(-85.0511, 85.0511)
    }

    fun tileIndex(coord: Double): Int = floor(coord).toInt()
}
