package dev.cm4ker.meshnet.app.location

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

data class ElevationProfile(
    val distanceM: Double,
    val elevations: DoubleArray
)

data class LinkRadio(
    val frequencyKhz: Double = 869_525.0,
    val bandwidthHz: Double = 250_000.0,
    val spreadingFactor: Int = 11,
    val codingRate: Int = 5,
    val txPowerDbm: Double = 22.0,
    val antennaGainDbi: Double = 2.0,
    val noiseFigureDb: Double = 6.0
)

enum class LosVerdict { CLEAR, GRAZED, BLOCKED }

data class ProfilePoint(
    val d: Double,
    val ground: Double,
    val line: Double,
    val fresnel: Double,
    val near: Boolean
)

data class WorstPoint(
    val index: Int,
    val d: Double,
    val clearanceM: Double,
    val ratio: Double
)

data class LineOfSightResult(
    val points: List<ProfilePoint>,
    val worst: WorstPoint,
    val verdict: LosVerdict,
    val terrainDb: Double,
    val freeSpaceDb: Double,
    val arrivesDbm: Double,
    val limitDbm: Double,
    val marginDb: Double,
    val bulgeM: Double
)

/**
 * 1-to-1 port of `apps/web/src/lib/los.ts` + `apps/web/src/lib/elevation.ts`:
 * - Mapzen Terrarium elevation PNG tiles (`R*256 + G + B/256 - 32768`) with disk + LRU cache
 * - 4/3 Earth curvature bulge, 1st Fresnel zone radius, ITU-R P.526 single knife-edge diffraction,
 *   and LoRa link budget (Semtech SNR floor).
 */
object LosEngine {
    private const val K_FACTOR = 4.0 / 3.0
    private const val EARTH_M = 6_371_000.0
    private const val NEAR_M = 250.0
    private const val MODEL_SLACK_M = 3.0
    private const val ZOOM = 12
    private const val TILE_SIZE = 256

    private val SNR_LIMIT = mapOf(
        5 to -2.5,
        6 to -5.0,
        7 to -7.5,
        8 to -10.0,
        9 to -12.5,
        10 to -15.0,
        11 to -17.5,
        12 to -20.0
    )

    private val decodedCache = object : LruCache<String, FloatArray>(24) {}

    fun snrLimit(sf: Int): Double = SNR_LIMIT[sf] ?: -7.5

    fun distanceM(a: LatLon, b: LatLon): Double {
        val r = PI / 180.0
        val dLat = (b.lat - a.lat) * r
        val dLon = (b.lon - a.lon) * r
        val h = sin(dLat / 2.0).pow(2) + cos(a.lat * r) * cos(b.lat * r) * sin(dLon / 2.0).pow(2)
        return 2.0 * 6_371_008.8 * asin(min(1.0, sqrt(h)))
    }

    fun compute(
        profile: ElevationProfile,
        heightA: Double,
        heightB: Double,
        radio: LinkRadio
    ): LineOfSightResult {
        val e = profile.elevations
        val n = e.size
        require(n >= 2) { "a profile needs both ends" }
        val totalD = profile.distanceM
        val ghz = (radio.frequencyKhz / 1_000_000.0).coerceAtLeast(0.001)
        val a = e[0] + heightA
        val b = e[n - 1] + heightB

        val points = ArrayList<ProfilePoint>(n)
        for (i in 0 until n) {
            val t = i.toDouble() / (n - 1)
            val d1 = totalD * t
            val d2 = totalD - d1
            val bulge = (d1 * d2) / (2.0 * K_FACTOR * EARTH_M)
            val fresnel = if (d1 > 0.0 && d2 > 0.0 && totalD > 0.0) {
                17.32 * sqrt(((d1 / 1000.0) * (d2 / 1000.0)) / (ghz * (totalD / 1000.0)))
            } else 0.0
            points.add(
                ProfilePoint(
                    d = d1,
                    ground = e[i] + bulge,
                    line = a + (b - a) * t,
                    fresnel = fresnel,
                    near = d1 < NEAR_M || d2 < NEAR_M
                )
            )
        }

        var worst: WorstPoint? = null
        for (i in points.indices) {
            val p = points[i]
            if (p.near || p.fresnel == 0.0) continue
            val clearanceM = p.line - p.ground
            val ratio = (clearanceM + MODEL_SLACK_M) / p.fresnel
            if (worst == null || ratio < worst.ratio) {
                worst = WorstPoint(i, p.d, clearanceM, ratio)
            }
        }
        val w = worst ?: WorstPoint(n / 2, totalD / 2.0, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY)
        val v = -sqrt(2.0) * w.ratio
        val terrainDb = if (v > -0.78) {
            6.9 + 20.0 * log10(sqrt((v - 0.1).pow(2) + 1.0) + v - 0.1)
        } else 0.0
        val freeSpaceDb = 20.0 * log10(max(totalD, 1.0) / 1000.0) +
            20.0 * log10((radio.frequencyKhz / 1000.0).coerceAtLeast(0.001)) + 32.44
        val arrivesDbm = radio.txPowerDbm + 2.0 * radio.antennaGainDbi - freeSpaceDb - terrainDb
        val limitDbm = -174.0 + 10.0 * log10(radio.bandwidthHz.coerceAtLeast(1.0)) +
            radio.noiseFigureDb + snrLimit(radio.spreadingFactor)
        val verdict = when {
            w.ratio >= 0.6 -> LosVerdict.CLEAR
            w.ratio >= 0.0 -> LosVerdict.GRAZED
            else -> LosVerdict.BLOCKED
        }
        val bulgeM = (totalD / 2.0).pow(2) / (2.0 * K_FACTOR * EARTH_M)
        return LineOfSightResult(
            points = points,
            worst = w,
            verdict = verdict,
            terrainDb = terrainDb,
            freeSpaceDb = freeSpaceDb,
            arrivesDbm = arrivesDbm,
            limitDbm = limitDbm,
            marginDb = arrivesDbm - limitDbm,
            bulgeM = bulgeM
        )
    }

    private fun mercatorPixel(lat: Double, lon: Double): Pair<Double, Double> {
        val n = (1 shl ZOOM) * TILE_SIZE.toDouble()
        val r = lat * PI / 180.0
        val x = ((lon + 180.0) / 360.0) * n
        val y = ((1.0 - ln(tan(r) + 1.0 / cos(r)) / PI) / 2.0) * n
        return x to y
    }

    private fun loadTile(context: Context, tx: Int, ty: Int): FloatArray {
        val key = "$ZOOM/$tx/$ty"
        decodedCache.get(key)?.let { return it }

        val dir = File(context.cacheDir, "terrarium_tiles")
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, "${ZOOM}_${tx}_${ty}.png")
        val pngBytes = if (file.exists() && file.length() > 0L) {
            file.readBytes()
        } else {
            val url = URL("https://s3.amazonaws.com/elevation-tiles-prod/terrarium/$ZOOM/$tx/$ty.png")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 7_000
                readTimeout = 7_000
                requestMethod = "GET"
            }
            try {
                if (conn.responseCode !in 200..299) {
                    throw IllegalStateException("Terrarium HTTP ${conn.responseCode}")
                }
                val bytes = conn.inputStream.readBytes()
                runCatching { file.writeBytes(bytes) }
                bytes
            } finally {
                conn.disconnect()
            }
        }

        val bmp = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size)
            ?: throw IllegalStateException("Failed to decode Terrarium tile")
        val pixels = IntArray(TILE_SIZE * TILE_SIZE)
        bmp.getPixels(pixels, 0, TILE_SIZE, 0, 0, TILE_SIZE, TILE_SIZE)
        bmp.recycle()

        val out = FloatArray(TILE_SIZE * TILE_SIZE)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            out[i] = (r * 256.0 + g + b / 256.0 - 32768.0).toFloat()
        }
        decodedCache.put(key, out)
        return out
    }

    private fun sampleAt(context: Context, px: Double, py: Double): Double {
        val x = floor(px).toInt()
        val y = floor(py).toInt()
        fun read(ix: Int, iy: Int): Double {
            val tx = floor(ix.toDouble() / TILE_SIZE).toInt()
            val ty = floor(iy.toDouble() / TILE_SIZE).toInt()
            val lx = ((ix % TILE_SIZE) + TILE_SIZE) % TILE_SIZE
            val ly = ((iy % TILE_SIZE) + TILE_SIZE) % TILE_SIZE
            val arr = loadTile(context, tx, ty)
            return arr[ly * TILE_SIZE + lx].toDouble()
        }
        val fx = px - x
        val fy = py - y
        val a = read(x, y)
        val b = read(x + 1, y)
        val c = read(x, y + 1)
        val d = read(x + 1, y + 1)
        return (a * (1.0 - fx) + b * fx) * (1.0 - fy) + (c * (1.0 - fx) + d * fx) * fy
    }

    suspend fun fetchProfile(context: Context, a: LatLon, b: LatLon): Result<ElevationProfile> =
        withContext(Dispatchers.IO) {
            runCatching {
                val dist = distanceM(a, b)
                val samples = max(64, min(200, ceil(dist / 80.0).toInt() + 1))
                val (fx, fy) = mercatorPixel(a.lat, a.lon)
                val (tx, ty) = mercatorPixel(b.lat, b.lon)
                val elevs = DoubleArray(samples)
                for (i in 0 until samples) {
                    val t = i.toDouble() / (samples - 1)
                    val z = sampleAt(context, fx + (tx - fx) * t, fy + (ty - fy) * t)
                    elevs[i] = round(z * 10.0) / 10.0
                }
                ElevationProfile(distanceM = dist, elevations = elevs)
            }
        }
}
