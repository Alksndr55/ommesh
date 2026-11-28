package dev.cm4ker.meshnet.app.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.tan

/**
 * Lightweight native OSM raster tile loader with memory LRU + disk cache (`cacheDir/osm_tiles`)
 * and the exact dark-mode ColorMatrix matching `apps/web/src/components/mapStyle.ts`.
 */
object OsmTileCache {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mem = LruCache<String, Bitmap>(128)
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    /**
     * Exact equivalent of `mapStyle.ts` dark mode:
     * invert(1) + hue-rotate(180deg) + brightness(0.92) + contrast(0.88) + saturate(0.55).
     */
    fun tilePaint(isDark: Boolean): Paint {
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        if (!isDark) return paint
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

    fun getOrFetch(context: Context, z: Int, x: Int, y: Int, onReady: () -> Unit): Bitmap? {
        val n = 1 shl z
        val wrapX = ((x % n) + n) % n
        if (y < 0 || y >= n) return null
        val key = "$z/$wrapX/$y"
        mem.get(key)?.let { return it }

        if (!inFlight.add(key)) return null
        val cacheRoot = File(context.cacheDir, "osm_tiles")
        scope.launch {
            try {
                val file = File(cacheRoot, "$z/$wrapX/$y.png")
                val bytes = if (file.isFile && file.length() > 128) {
                    file.readBytes()
                } else {
                    val conn = (URL("https://tile.openstreetmap.org/$z/$wrapX/$y.png").openConnection() as HttpURLConnection).apply {
                        connectTimeout = 6000
                        readTimeout = 8000
                        setRequestProperty("User-Agent", "Ommesh-Android/0.13 (https://ommesh.ru)")
                    }
                    try {
                        if (conn.responseCode == 200) {
                            val data = conn.inputStream.readBytes()
                            file.parentFile?.mkdirs()
                            file.writeBytes(data)
                            data
                        } else null
                    } finally {
                        conn.disconnect()
                    }
                }
                if (bytes != null) {
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    if (bmp != null) {
                        mem.put(key, bmp)
                        onReady()
                    }
                }
            } catch (_: Throwable) {
                // Offline or transient network error — keep background clean.
            } finally {
                inFlight.remove(key)
            }
        }
        return null
    }

    fun lonToTileX(lon: Double, zoom: Double): Double = ((lon + 180.0) / 360.0) * 2.0.pow(zoom)

    fun latToTileY(lat: Double, zoom: Double): Double {
        val rad = Math.toRadians(lat.coerceIn(-85.0511, 85.0511))
        return (1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) / 2.0 * 2.0.pow(zoom)
    }

    fun tileIndex(coord: Double): Int = floor(coord).toInt()
}
