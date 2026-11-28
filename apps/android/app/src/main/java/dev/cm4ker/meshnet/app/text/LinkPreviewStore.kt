package dev.cm4ker.meshnet.app.text

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

enum class LinkPreviewKind {
    PAGE, PICTURE, FILE, NONE
}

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
    val imageHeight: Int
)

/**
 * 1-to-1 port of `apps/web/src/lib/linkFetch.ts`:
 * Fetches link metadata + inline base64 thumbnail from `https://preview.ommesh.ru/v1/preview`,
 * with bounded in-memory LRU cache (max 40 items) and zero cookies/referrer.
 */
object LinkPreviewStore {
    const val ENDPOINT = "https://preview.ommesh.ru/v1/preview"
    private const val TIMEOUT_MS = 6_000
    private val URL_RE = Regex("""https?://[^\s<>'"()\[\]]+""")

    private val cache = object : LruCache<String, LinkPreviewData>(40) {}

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

    suspend fun fetch(url: String): LinkPreviewData? {
        cache.get(url)?.let { return it }
        return withContext(Dispatchers.IO) {
            cache.get(url)?.let { return@withContext it }
            val encoded = URLEncoder.encode(url, "UTF-8")
            val conn = (URL("$ENDPOINT?url=$encoded").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                useCaches = false
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/json")
            }
            try {
                if (conn.responseCode !in 200..299) {
                    val none = LinkPreviewData(url, LinkPreviewKind.NONE, "", null, null, false, false, null, null, null, 0, 0)
                    cache.put(url, none)
                    return@withContext none
                }
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val parsed = parseJson(body) ?: return@withContext null
                val bmp = parsed.imageBase64?.let { b64 ->
                    runCatching {
                        val rawBytes = Base64.decode(b64, Base64.DEFAULT)
                        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size)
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
                    imageHeight = parsed.imageHeight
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
}
