package dev.cm4ker.meshnet.app.text

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.util.Base64
import android.util.LruCache
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class LinkPreviewKind {
    PAGE, PICTURE, FILE, NONE
}

@Immutable
data class LinkPreviewFile(
    val name: String,
    val ext: String,
    val size: Long,
    val mime: String
)

data class LinkPreviewParsed(
    val kind: LinkPreviewKind,
    val host: String = "",
    val title: String? = null,
    val description: String? = null,
    val large: Boolean = false,
    val video: Boolean = false,
    val durationSec: Int? = null,
    val file: LinkPreviewFile? = null,
    val imageBase64: String? = null,
    val imageWidth: Int = 0,
    val imageHeight: Int = 0
)

@Immutable
data class LinkPreviewData(
    val url: String,
    val kind: LinkPreviewKind,
    val host: String,
    val title: String?,
    val description: String?,
    val large: Boolean,
    val video: Boolean,
    val durationSec: Int?,
    val file: LinkPreviewFile?,
    val bitmap: Bitmap?,
    val imageWidth: Int,
    val imageHeight: Int,
    val imageBitmap: ImageBitmap? = bitmap?.asImageBitmap()
)

/**
 * 1-to-1 port of `apps/web/src/lib/linkFetch.ts`:
 * Fetches link metadata + inline base64 thumbnail from `https://preview.ommesh.ru/v1/preview`,
 * with bounded in-memory LRU cache (160 items), in-flight deduplication, bounded concurrency,
 * pre-cached `ImageBitmap`, and zero cookies/referrer.
 */
object LinkPreviewStore {
    const val ENDPOINT = "https://preview.ommesh.ru/v1/preview"
    private const val TIMEOUT_MS = 6_000
    private val URL_RE = Regex("""https?://[^\s<>'"()\[\]]+""")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cache = object : LruCache<String, LinkPreviewData>(160) {}
    private val inFlight = ConcurrentHashMap<String, Deferred<LinkPreviewData?>>()
    private val fetchPermits = Semaphore(4)

    fun extractUrls(text: String, maxCount: Int = 3): List<String> {
        if (!text.contains("http://") && !text.contains("https://")) return emptyList()
        val seen = LinkedHashSet<String>()
        for (m in URL_RE.findAll(text)) {
            val cleaned = m.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}')
            if (cleaned.length >= 10) {
                seen.add(cleaned)
                if (seen.size >= maxCount) break
            }
        }
        return seen.toList()
    }

    fun parseJson(raw: String): LinkPreviewParsed? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            val obj = JSONObject(trimmed)
            val kind = when (obj.optString("kind").lowercase(Locale.US)) {
                "page" -> LinkPreviewKind.PAGE
                "picture" -> LinkPreviewKind.PICTURE
                "file" -> LinkPreviewKind.FILE
                else -> LinkPreviewKind.NONE
            }
            if (kind == LinkPreviewKind.NONE) {
                return@runCatching LinkPreviewParsed(kind = LinkPreviewKind.NONE)
            }
            val host = obj.optString("host", "")
            val title = obj.optString("title", "").ifBlank { null }
            val description = obj.optString("description", "").ifBlank { null }
            val large = obj.optBoolean("large", false)
            val video = obj.optBoolean("video", false)
            val durationSec = if (obj.has("duration") && !obj.isNull("duration")) {
                obj.optInt("duration", -1).takeIf { it > 0 }
            } else null

            val fileObj = obj.optJSONObject("file")
            val file = if (fileObj != null) {
                LinkPreviewFile(
                    name = fileObj.optString("name", ""),
                    ext = fileObj.optString("ext", "").uppercase(Locale.US),
                    size = fileObj.optLong("size", 0L),
                    mime = fileObj.optString("mime", "")
                )
            } else null

            val imgObj = obj.optJSONObject("image")
            val imgData = imgObj?.optString("data", "")?.ifBlank { null }
            val imgW = imgObj?.optInt("width", 0) ?: 0
            val imgH = imgObj?.optInt("height", 0) ?: 0

            LinkPreviewParsed(
                kind = kind,
                host = host,
                title = title,
                description = description,
                large = large,
                video = video,
                durationSec = durationSec,
                file = file,
                imageBase64 = imgData,
                imageWidth = imgW,
                imageHeight = imgH
            )
        }.getOrNull()
    }

    fun formatFileSizeRu(bytes: Long): String {
        if (bytes <= 0L) return ""
        val ru = Locale.forLanguageTag("ru")
        return when {
            bytes < 1024L -> "$bytes Б"
            bytes < 1024L * 1024L -> String.format(ru, "%.0f КБ", bytes / 1024.0)
            bytes < 1024L * 1024L * 1024L -> String.format(ru, "%.1f МБ", bytes / (1024.0 * 1024.0))
            else -> String.format(ru, "%.2f ГБ", bytes / (1024.0 * 1024.0 * 1024.0))
        }
    }

    fun formatDuration(sec: Int): String {
        if (sec <= 0) return ""
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%d:%02d", m, s)
    }

    fun peek(url: String): LinkPreviewData? = cache.get(url)

    fun put(data: LinkPreviewData) {
        cache.put(data.url, data)
    }

    /**
     * Pre-seeds realistic image, page, video, and file previews for stress-testing mixed rich
     * message scrolling (so every preview card renders full GPU bitmaps without external rate limits).
     */
    fun seedStressRichPreviews() {
        fun makePhotoBitmap(w: Int, h: Int, topColor: Int, botColor: Int, accentColor: Int, seed: Int): Bitmap {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, 0f, 0f, h.toFloat(), topColor, botColor, Shader.TileMode.CLAMP)
            }
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)
            val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accentColor
                strokeWidth = 4f
                style = Paint.Style.FILL
                alpha = 180
            }
            // Stylized ridge / signal bars so every card looks crisp and distinct
            val barCount = 12
            val barW = w.toFloat() / barCount
            for (i in 0 until barCount) {
                val frac = 0.25f + (((i * 37 + seed * 19) % 60) / 100f)
                canvas.drawRect(
                    i * barW + 4f,
                    h * (1f - frac),
                    (i + 1) * barW - 4f,
                    h.toFloat(),
                    wavePaint
                )
            }
            bmp.prepareToDraw()
            return bmp
        }

        val samples = listOf(
            LinkPreviewData(
                url = "https://img.ommesh.ru/tower-ridge.jpg",
                kind = LinkPreviewKind.PICTURE,
                host = "img.ommesh.ru",
                title = "Мачта ретранслятора на гребне",
                description = null,
                large = true,
                video = false,
                durationSec = null,
                file = null,
                bitmap = makePhotoBitmap(480, 300, 0xFF1E3A5F.toInt(), 0xFF0F172A.toInt(), 0xFF38BDF8.toInt(), 1),
                imageWidth = 480,
                imageHeight = 300
            ),
            LinkPreviewData(
                url = "https://img.ommesh.ru/antenna-sunset.webp",
                kind = LinkPreviewKind.PICTURE,
                host = "img.ommesh.ru",
                title = "Антенна 869 МГц на закате",
                description = null,
                large = true,
                video = false,
                durationSec = null,
                file = null,
                bitmap = makePhotoBitmap(480, 320, 0xFF7C2D12.toInt(), 0xFF1E1B4B.toInt(), 0xFFFB923C.toInt(), 2),
                imageWidth = 480,
                imageHeight = 320
            ),
            LinkPreviewData(
                url = "https://en.wikipedia.org/wiki/LoRa",
                kind = LinkPreviewKind.PAGE,
                host = "en.wikipedia.org",
                title = "LoRa — Long Range low-power wireless",
                description = "Physical proprietary radio communication technique based on chirp spread spectrum modulation.",
                large = false,
                video = false,
                durationSec = null,
                file = null,
                bitmap = makePhotoBitmap(160, 160, 0xFF14532D.toInt(), 0xFF052E16.toInt(), 0xFF4ADE80.toInt(), 3),
                imageWidth = 160,
                imageHeight = 160
            ),
            LinkPreviewData(
                url = "https://video.ommesh.ru/field-test-sf11",
                kind = LinkPreviewKind.PAGE,
                host = "video.ommesh.ru",
                title = "Полевой тест связи SF11 / 28 км через ретранслятор",
                description = "Замер SNR и RSSI по маршруту Омск — Маркса — Пойма",
                large = true,
                video = true,
                durationSec = 248,
                file = null,
                bitmap = makePhotoBitmap(480, 270, 0xFF312E81.toInt(), 0xFF0F172A.toInt(), 0xFFA78BFA.toInt(), 4),
                imageWidth = 480,
                imageHeight = 270
            ),
            LinkPreviewData(
                url = "https://files.ommesh.ru/omsk-repeaters-2026.gpx",
                kind = LinkPreviewKind.FILE,
                host = "files.ommesh.ru",
                title = "omsk-repeaters-2026.gpx",
                description = null,
                large = false,
                video = false,
                durationSec = null,
                file = LinkPreviewFile("omsk-repeaters-2026.gpx", "GPX", 184_320L, "application/gpx+xml"),
                bitmap = null,
                imageWidth = 0,
                imageHeight = 0
            )
        )
        for (item in samples) {
            if (cache.get(item.url) == null) {
                cache.put(item.url, item)
            }
        }
    }

    private fun decodeBoundedBitmap(rawBytes: ByteArray, maxDim: Int = 640): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts)
        var sample = 1
        while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) {
            sample *= 2
        }
        val decOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decOpts) ?: return null
        bmp.prepareToDraw()
        return bmp
    }

    suspend fun fetch(url: String): LinkPreviewData? {
        cache.get(url)?.let { return it }
        val existing = inFlight[url]
        if (existing != null) return existing.await()

        val deferred = CompletableDeferred<LinkPreviewData?>()
        val prev = inFlight.putIfAbsent(url, deferred)
        if (prev != null) return prev.await()

        scope.launch {
            try {
                val data = fetchPermits.withPermit { fetchBlocking(url) }
                deferred.complete(data)
            } catch (_: Throwable) {
                deferred.complete(null)
            } finally {
                inFlight.remove(url, deferred)
            }
        }
        return deferred.await()
    }

    private fun fetchBlocking(url: String): LinkPreviewData? {
        cache.get(url)?.let { return it }
        val encoded = URLEncoder.encode(url, "UTF-8")
        val conn = (URL("$ENDPOINT?url=$encoded").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = TIMEOUT_MS
            readTimeout = TIMEOUT_MS
            useCaches = false
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json")
        }
        return try {
            if (conn.responseCode !in 200..299) {
                val none = LinkPreviewData(url, LinkPreviewKind.NONE, "", null, null, false, false, null, null, null, 0, 0, null)
                cache.put(url, none)
                return none
            }
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val parsed = parseJson(body) ?: return null
            val bmp = parsed.imageBase64?.let { b64 ->
                runCatching {
                    val rawBytes = Base64.decode(b64, Base64.DEFAULT)
                    decodeBoundedBitmap(rawBytes)
                }.getOrNull()
            }
            val data = LinkPreviewData(
                url = url,
                kind = parsed.kind,
                host = parsed.host,
                title = parsed.title,
                description = parsed.description,
                large = parsed.large,
                video = parsed.video,
                durationSec = parsed.durationSec,
                file = parsed.file,
                bitmap = bmp,
                imageWidth = parsed.imageWidth,
                imageHeight = parsed.imageHeight,
                imageBitmap = bmp?.asImageBitmap()
            )
            cache.put(url, data)
            data
        } catch (_: Throwable) {
            null
        } finally {
            conn.disconnect()
        }
    }
}
