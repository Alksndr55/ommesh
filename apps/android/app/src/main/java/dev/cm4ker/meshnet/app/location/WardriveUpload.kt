package dev.cm4ker.meshnet.app.location

import dev.cm4ker.meshnet.app.BuildConfig
import dev.cm4ker.meshnet.core.domainWardriveAuthorMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/**
 * 1-to-1 port of `apps/web/src/lib/coverage/maps.ts`, `wardrive.ts`, and `upload.ts`.
 * Uploads coverage survey points in batches of 100 in MeshCore Wardrive JSON format,
 * optionally signed by the connected radio's Ed25519 key for maps that attribute authors.
 */

const val WARDRIVE_BATCH = 100
const val AUTHOR_CONSENT = "publish-named"

data class CoverageMapSpec(
    val id: String,
    val name: String,
    val host: String,
    val uploadUrl: String,
    val siteUrl: String,
    val coverageUrl: String? = null,
    val ours: Boolean = false,
    val authors: Boolean = false
)

val COVERAGE_MAPS: List<CoverageMapSpec> = listOf(
    CoverageMapSpec(
        id = "ommesh",
        name = "Ommesh",
        host = "nw.ommesh.ru",
        uploadUrl = "https://nw.ommesh.ru/wardrive/samples",
        siteUrl = "https://nw.ommesh.ru/",
        coverageUrl = "https://nw.ommesh.ru/api/coverage",
        ours = true,
        authors = true
    ),
    CoverageMapSpec(
        id = "meshcoretel",
        name = "MeshCoreTel",
        host = "meshcoretel.ru",
        uploadUrl = "https://meshcoretel.ru/wardrive/samples",
        siteUrl = "https://meshcoretel.ru/"
    )
)

val COMMUNITY_COVERAGE_MAP: CoverageMapSpec = COVERAGE_MAPS.first { it.coverageUrl != null }

data class WardriveSample(
    val id: String,
    val nodeId: String,
    val repeaterName: String,
    val latitude: Double,
    val longitude: Double,
    val rssi: Int?,
    val snr: Int?,
    val pingSuccess: Boolean,
    val timestamp: String,
    val appVersion: String,
    val source: String
)

data class WardriveAuthor(
    val key: String,
    val name: String,
    val consent: String = AUTHOR_CONSENT,
    val sig: String
)

data class UploadReply(
    val received: Int = 0,
    val processed: Int = 0,
    val deduped: Int = 0,
    val cellsCreated: Int = 0,
    val cellsUpdated: Int = 0
)

class CoverageUploadException(message: String) : Exception(message)

interface SurveySigner {
    val key: String
    val name: String
    suspend fun signHex(data: ByteArray): Result<String>
}

fun shortId(key: String): String = key.take(8).uppercase(Locale.US)

fun sampleId(survey: SurveyRecord, index: Int): String =
    "${survey.points[index].at}_${shortId(survey.radio)}_$index"

/** The repeater the radio heard best at a point (by `them` SNR, matching Wardrive). */
fun heardBest(point: SurveyPoint): SurveyReply? {
    var best: SurveyReply? = null
    for (r in point.replies) {
        if (best == null || r.them > best.them) best = r
    }
    return best
}

fun isoUtc(ms: Long): String {
    val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
    fmt.timeZone = TimeZone.getTimeZone("UTC")
    return fmt.format(Date(ms))
}

fun wardriveSamples(
    survey: SurveyRecord,
    nameOf: (String) -> String,
    appVersion: String = BuildConfig.VERSION_NAME
): List<WardriveSample> {
    val out = ArrayList<WardriveSample>(survey.points.size)
    survey.points.forEachIndexed { index, point ->
        val id = sampleId(survey, index)
        fun sample(reply: SurveyReply?, tail: String): WardriveSample = WardriveSample(
            id = id + tail,
            nodeId = if (reply != null) shortId(reply.key) else "Unknown",
            repeaterName = if (reply != null) nameOf(reply.key) else "Unknown",
            latitude = point.lat,
            longitude = point.lon,
            rssi = reply?.rssi,
            snr = reply?.them?.roundToInt(),
            pingSuccess = reply != null,
            timestamp = isoUtc(point.at),
            appVersion = "Ommesh $appVersion",
            source = "Ommesh"
        )
        val best = heardBest(point)
        if (best == null) {
            out.add(sample(null, ""))
        } else {
            out.add(sample(best, ""))
            for (r in point.replies) {
                if (r !== best) out.add(sample(r, "_${shortId(r.key)}"))
            }
        }
    }
    return out
}

fun <T> wardriveBatches(items: List<T>, size: Int = WARDRIVE_BATCH): List<List<T>> {
    if (items.isEmpty() || size <= 0) return emptyList()
    val out = ArrayList<List<T>>((items.size + size - 1) / size)
    var i = 0
    while (i < items.size) {
        out.add(items.subList(i, minOf(i + size, items.size)))
        i += size
    }
    return out
}

/** Canonical SHA-256 author message computed via shared Rust `meshcore-domain`. */
fun wardriveAuthorMessage(samples: List<WardriveSample>): ByteArray =
    domainWardriveAuthorMessage(samples.map { it.id })

fun readUploadReply(body: String?): UploadReply {
    if (body.isNullOrBlank()) return UploadReply()
    val obj = runCatching { JSONObject(body) }.getOrNull() ?: return UploadReply()
    fun n(key: String): Int = obj.optInt(key, 0)
    return UploadReply(
        received = n("samplesReceived"),
        processed = n("samplesProcessed"),
        deduped = n("samplesDeduped"),
        cellsCreated = n("cellsCreated"),
        cellsUpdated = n("cellsUpdated")
    )
}

fun addUploadReplies(a: UploadReply, b: UploadReply): UploadReply = UploadReply(
    received = a.received + b.received,
    processed = a.processed + b.processed,
    deduped = a.deduped + b.deduped,
    cellsCreated = a.cellsCreated + b.cellsCreated,
    cellsUpdated = a.cellsUpdated + b.cellsUpdated
)

fun encodeWardriveBatchJson(samples: List<WardriveSample>, author: WardriveAuthor?): String {
    val arr = JSONArray()
    for (s in samples) {
        arr.put(
            JSONObject()
                .put("id", s.id)
                .put("nodeId", s.nodeId)
                .put("repeaterName", s.repeaterName)
                .put("latitude", s.latitude)
                .put("longitude", s.longitude)
                .put("rssi", s.rssi ?: JSONObject.NULL)
                .put("snr", s.snr ?: JSONObject.NULL)
                .put("pingSuccess", s.pingSuccess)
                .put("timestamp", s.timestamp)
                .put("appVersion", s.appVersion)
                .put("source", s.source)
        )
    }
    val root = JSONObject().put("samples", arr)
    if (author != null) {
        root.put(
            "author",
            JSONObject()
                .put("key", author.key)
                .put("name", author.name)
                .put("consent", author.consent)
                .put("sig", author.sig)
        )
    }
    return root.toString()
}

/** Sends every point of [survey] in batches of 100 to [map], signing each batch when [signer] is provided and [map.authors] is true. */
suspend fun sendSurveyToMap(
    map: CoverageMapSpec,
    survey: SurveyRecord,
    nameOf: (String) -> String,
    signer: SurveySigner? = null,
    appVersion: String = BuildConfig.VERSION_NAME
): UploadReply {
    var total = UploadReply()
    val allBatches = wardriveBatches(wardriveSamples(survey, nameOf, appVersion))
    for (batch in allBatches) {
        val author: WardriveAuthor? = if (signer != null && map.authors) {
            val digest = wardriveAuthorMessage(batch)
            val sigHex = signer.signHex(digest).getOrElse { err ->
                throw CoverageUploadException(err.message ?: "Не удалось подписать замер")
            }
            WardriveAuthor(
                key = signer.key,
                name = signer.name,
                consent = AUTHOR_CONSENT,
                sig = sigHex
            )
        } else {
            null
        }
        val payload = encodeWardriveBatchJson(batch, author)
        val (status, body) = postWardriveJson(map.uploadUrl, payload, appVersion)
        if (status !in 200..299) {
            throw CoverageUploadException("HTTP $status")
        }
        total = addUploadReplies(total, readUploadReply(body))
    }
    return total
}

private suspend fun postWardriveJson(
    url: String,
    jsonBody: String,
    appVersion: String
): Pair<Int, String> = withContext(Dispatchers.IO) {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        connectTimeout = 30_000
        readTimeout = 60_000
        doOutput = true
        setRequestProperty("Content-Type", "application/json")
        setRequestProperty("Accept", "application/json")
        setRequestProperty("User-Agent", "Ommesh-Android/$appVersion")
    }
    try {
        conn.outputStream.use { os ->
            os.write(jsonBody.toByteArray(Charsets.UTF_8))
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        code to text
    } finally {
        conn.disconnect()
    }
}
