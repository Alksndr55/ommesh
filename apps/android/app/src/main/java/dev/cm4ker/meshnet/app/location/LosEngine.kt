package dev.cm4ker.meshnet.app.location

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import dev.cm4ker.meshnet.app.model.SelfInfo
import dev.cm4ker.meshnet.core.domainBearingDeg
import dev.cm4ker.meshnet.core.domainComputeLosJson
import dev.cm4ker.meshnet.core.domainDistanceM
import dev.cm4ker.meshnet.core.domainSnrLimit
import dev.cm4ker.meshnet.core.domainTerrariumDecodeArgb
import dev.cm4ker.meshnet.core.domainTerrariumMercatorPixel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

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

fun SelfInfo?.toLinkRadio(): LinkRadio {
    val s = this ?: return LinkRadio()
    return LinkRadio(
        frequencyKhz = s.frequencyKhz.toDouble().takeIf { it > 0.0 } ?: 869_525.0,
        bandwidthHz = s.bandwidthHz.toDouble().takeIf { it > 0.0 } ?: 250_000.0,
        spreadingFactor = s.spreadingFactor.takeIf { it in 5..12 } ?: 11,
        codingRate = s.codingRate.takeIf { it in 5..8 } ?: 5,
        txPowerDbm = s.txPower.toDouble().takeIf { it > 0.0 } ?: 22.0
    )
}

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
 * Android Terrarium tile fetcher/cache + thin UniFFI facade over Rust `meshcore-domain::los`:
 * all 4/3 Earth bulge, Fresnel zone, ITU-R P.526 diffraction, LoRa link budget, geodesic math,
 * Mercator projection, and Terrarium RGB elevation decoding run in Rust.
 */
object LosEngine {
    private const val ZOOM = 12
    private const val TILE_SIZE = 256

    private val decodedCache = object : LruCache<String, FloatArray>(24) {}

    fun snrLimit(sf: Int): Double = domainSnrLimit(sf.coerceIn(0, 255).toUByte())

    fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
        domainDistanceM(lat1, lon1, lat2, lon2)

    fun distanceM(a: LatLon, b: LatLon): Double =
        domainDistanceM(a.lat, a.lon, b.lat, b.lon)

    fun bearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
        domainBearingDeg(lat1, lon1, lat2, lon2)

    fun compute(
        profile: ElevationProfile,
        heightA: Double,
        heightB: Double,
        radio: LinkRadio
    ): LineOfSightResult {
        require(profile.elevations.size >= 2) { "a profile needs both ends" }
        val radioJson = JSONObject()
            .put("frequencyKhz", radio.frequencyKhz)
            .put("bandwidthHz", radio.bandwidthHz)
            .put("spreadingFactor", radio.spreadingFactor)
            .put("codingRate", radio.codingRate)
            .put("txPowerDbm", radio.txPowerDbm)
            .put("antennaGainDbi", radio.antennaGainDbi)
            .put("noiseFigureDb", radio.noiseFigureDb)
            .toString()
        val raw = domainComputeLosJson(
            distanceM = profile.distanceM,
            elevations = profile.elevations.toList(),
            heightA = heightA,
            heightB = heightB,
            radioJson = radioJson
        ) ?: error("LOS calculation failed")
        val root = JSONObject(raw)
        val ptsArr = root.getJSONArray("points")
        val points = ArrayList<ProfilePoint>(ptsArr.length())
        for (i in 0 until ptsArr.length()) {
            val o = ptsArr.getJSONObject(i)
            points.add(
                ProfilePoint(
                    d = o.getDouble("d"),
                    ground = o.getDouble("ground"),
                    line = o.getDouble("line"),
                    fresnel = o.getDouble("fresnel"),
                    near = o.getBoolean("near")
                )
            )
        }
        val wObj = root.getJSONObject("worst")
        val worst = WorstPoint(
            index = wObj.getInt("index"),
            d = wObj.getDouble("d"),
            clearanceM = wObj.getDouble("clearanceM"),
            ratio = wObj.getDouble("ratio")
        )
        val verdict = when (root.optString("verdict").lowercase()) {
            "clear" -> LosVerdict.CLEAR
            "grazed" -> LosVerdict.GRAZED
            else -> LosVerdict.BLOCKED
        }
        return LineOfSightResult(
            points = points,
            worst = worst,
            verdict = verdict,
            terrainDb = root.getDouble("terrainDb"),
            freeSpaceDb = root.getDouble("freeSpaceDb"),
            arrivesDbm = root.getDouble("arrivesDbm"),
            limitDbm = root.getDouble("limitDbm"),
            marginDb = root.getDouble("marginDb"),
            bulgeM = root.getDouble("bulgeM")
        )
    }

    private fun mercatorPixel(lat: Double, lon: Double): Pair<Double, Double> {
        val xy = domainTerrariumMercatorPixel(lat, lon)
        return xy[0] to xy[1]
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

        val decoded = domainTerrariumDecodeArgb(pixels.toList())
        val out = FloatArray(decoded.size) { idx -> decoded[idx] }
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
