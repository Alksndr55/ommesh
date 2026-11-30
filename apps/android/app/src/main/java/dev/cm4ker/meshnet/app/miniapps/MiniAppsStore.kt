package dev.cm4ker.meshnet.app.miniapps

import android.content.Context
import dev.cm4ker.meshnet.core.domainOmappDecodeJson
import dev.cm4ker.meshnet.core.domainOmappParseCatalogJson
import dev.cm4ker.meshnet.core.domainOmappSha256Hex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class MiniAppCatalogItem(
    val id: String,
    val appId: Int,
    val version: String,
    val name: String,
    val description: String,
    val author: String,
    val scope: String,
    val permissions: List<String>,
    val sizeBytes: Int,
    val sha256: String,
    val file: String
)

data class MiniAppPackage(
    val id: String,
    val appId: Int,
    val version: String,
    val name: String,
    val description: String,
    val author: String,
    val scope: String,
    val permissions: List<String>,
    val html: String,
    val iconSvg: String
)

data class MiniAppsState(
    val catalog: List<MiniAppCatalogItem> = emptyList(),
    val installed: Map<String, MiniAppPackage> = emptyMap(),
    val loadingCatalog: Boolean = false,
    val catalogError: String? = null
)

/**
 * 1-to-1 port of `apps/web/src/lib/miniapps/remoteCatalog.ts` + `packages/miniapp-sdk/src/package.ts`:
 * Fetches `catalog.json` from `cm4ker.github.io/ommesh-miniapps`, downloads `.omapp` packages,
 * verifies SHA-256 digests, caches offline on disk, and provides per-app scoped KV storage.
 */
object MiniAppsStore {
    const val DEFAULT_BASE_URL = "https://cm4ker.github.io/ommesh-miniapps"
    const val FALLBACK_BASE_URL = "https://raw.githubusercontent.com/cm4ker/ommesh-miniapps/gh-pages"
    const val MAX_OMAPP_BYTES = 512 * 1024

    private val _state = MutableStateFlow(MiniAppsState())
    val state: StateFlow<MiniAppsState> = _state.asStateFlow()
    private var loaded = false

    fun sha256Hex(bytes: ByteArray): String = try {
        domainOmappSha256Hex(bytes)
    } catch (_: UnsatisfiedLinkError) {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        digest.joinToString("") { "%02x".format(it) }
    } catch (_: NoClassDefFoundError) {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        digest.joinToString("") { "%02x".format(it) }
    }

    fun pickLocalized(obj: JSONObject, key: String): String {
        val raw = obj.opt(key) ?: return ""
        if (raw is String) return raw
        if (raw is JSONObject) {
            return raw.optString("ru", "").ifBlank { raw.optString("en", "") }
        }
        return ""
    }

    fun parseCatalogJson(raw: String): List<MiniAppCatalogItem> {
        val normalized = try {
            domainOmappParseCatalogJson(raw) ?: return emptyList()
        } catch (_: UnsatisfiedLinkError) {
            raw
        } catch (_: NoClassDefFoundError) {
            raw
        }
        val root = JSONObject(normalized)
        val arr = root.optJSONArray("apps") ?: return emptyList()
        val out = ArrayList<MiniAppCatalogItem>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id", "").trim()
            val file = o.optString("file", "").trim()
            if (id.isEmpty() || file.isEmpty()) continue
            val permsArr = o.optJSONArray("permissions") ?: JSONArray()
            val perms = buildList {
                for (j in 0 until permsArr.length()) add(permsArr.optString(j))
            }
            out.add(
                MiniAppCatalogItem(
                    id = id,
                    appId = o.optInt("appId", 0),
                    version = o.optString("version", "1.0.0"),
                    name = pickLocalized(o, "name").ifBlank { id },
                    description = pickLocalized(o, "description"),
                    author = o.optString("author", ""),
                    scope = o.optString("scope", "standalone"),
                    permissions = perms,
                    sizeBytes = o.optInt("sizeBytes", 0),
                    sha256 = o.optString("sha256", "").lowercase(),
                    file = file
                )
            )
        }
        return out
    }

    fun decodeOmapp(raw: String): MiniAppPackage {
        val bytes = raw.toByteArray(Charsets.UTF_8)
        require(bytes.size <= MAX_OMAPP_BYTES) { "Пакет больше ${MAX_OMAPP_BYTES / 1024} КБ" }
        val validated = try {
            domainOmappDecodeJson(bytes) ?: error("Неверный формат или manifest .omapp")
        } catch (_: UnsatisfiedLinkError) {
            raw
        } catch (_: NoClassDefFoundError) {
            raw
        }
        val root = JSONObject(validated)
        require(root.optString("format") == "omapp-v1") { "Неизвестный формат .omapp" }
        val m = root.optJSONObject("manifest") ?: error("Нет manifest")
        val id = m.optString("id", "").trim()
        require(id.isNotEmpty()) { "Пустой id в manifest" }
        val html = root.optString("html", "")
        require(html.isNotBlank()) { "В пакете нет HTML" }
        val permsArr = m.optJSONArray("permissions") ?: JSONArray()
        val perms = buildList {
            for (j in 0 until permsArr.length()) add(permsArr.optString(j))
        }
        return MiniAppPackage(
            id = id,
            appId = m.optInt("appId", 0),
            version = m.optString("version", "1.0.0"),
            name = pickLocalized(m, "name").ifBlank { id },
            description = pickLocalized(m, "description"),
            author = m.optString("author", ""),
            scope = m.optString("scope", "standalone"),
            permissions = perms,
            html = html,
            iconSvg = root.optString("iconSvg", "")
        )
    }

    private fun dir(context: Context): File = File(context.filesDir, "miniapps").apply { if (!exists()) mkdirs() }

    fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        val rootDir = dir(context)
        val catFile = File(rootDir, "catalog.json")
        val catalog = if (catFile.exists()) {
            runCatching { parseCatalogJson(catFile.readText(Charsets.UTF_8)) }.getOrDefault(emptyList())
        } else emptyList()

        val installed = LinkedHashMap<String, MiniAppPackage>()
        rootDir.listFiles()?.filter { it.name.startsWith("pkg_") && it.name.endsWith(".omapp") }?.forEach { f ->
            runCatching {
                val pkg = decodeOmapp(f.readText(Charsets.UTF_8))
                installed[pkg.id] = pkg
            }
        }
        _state.value = MiniAppsState(catalog = catalog, installed = installed)
    }

    private fun fetchBytes(urlStr: String): ByteArray {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            instanceFollowRedirects = true
        }
        return try {
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            conn.inputStream.readBytes()
        } finally {
            conn.disconnect()
        }
    }

    suspend fun refreshCatalog(context: Context): Result<Int> {
        ensureLoaded(context)
        _state.value = _state.value.copy(loadingCatalog = true, catalogError = null)
        return withContext(Dispatchers.IO) {
            runCatching {
                val bytes = runCatching { fetchBytes("$DEFAULT_BASE_URL/catalog.json") }
                    .getOrElse { fetchBytes("$FALLBACK_BASE_URL/catalog.json") }
                val raw = String(bytes, Charsets.UTF_8)
                val parsed = parseCatalogJson(raw)
                File(dir(context), "catalog.json").writeText(raw, Charsets.UTF_8)
                _state.value = _state.value.copy(catalog = parsed, loadingCatalog = false, catalogError = null)
                parsed.size
            }.onFailure { err ->
                _state.value = _state.value.copy(loadingCatalog = false, catalogError = err.message ?: "Нет сети")
            }
        }
    }

    suspend fun installFromCatalog(context: Context, item: MiniAppCatalogItem): Result<MiniAppPackage> {
        ensureLoaded(context)
        return withContext(Dispatchers.IO) {
            runCatching {
                val bytes = runCatching { fetchBytes("$DEFAULT_BASE_URL/${item.file}") }
                    .getOrElse { fetchBytes("$FALLBACK_BASE_URL/${item.file}") }
                if (item.sha256.length == 64) {
                    val actual = sha256Hex(bytes)
                    require(actual.equals(item.sha256, ignoreCase = true)) { "Контрольная сумма SHA-256 не совпала" }
                }
                val raw = String(bytes, Charsets.UTF_8)
                val pkg = decodeOmapp(raw)
                File(dir(context), "pkg_${pkg.id}.omapp").writeText(raw, Charsets.UTF_8)
                _state.value = _state.value.copy(installed = _state.value.installed + (pkg.id to pkg))
                pkg
            }
        }
    }

    fun installSideload(context: Context, raw: String): Result<MiniAppPackage> {
        ensureLoaded(context)
        return runCatching {
            val pkg = decodeOmapp(raw)
            File(dir(context), "pkg_${pkg.id}.omapp").writeText(raw, Charsets.UTF_8)
            _state.value = _state.value.copy(installed = _state.value.installed + (pkg.id to pkg))
            pkg
        }
    }

    fun uninstall(context: Context, id: String) {
        ensureLoaded(context)
        File(dir(context), "pkg_$id.omapp").delete()
        File(dir(context), "kv_$id.json").delete()
        File(dir(context), "grants_$id.json").delete()
        _state.value = _state.value.copy(installed = _state.value.installed - id)
    }

    // Scoped per-app KV storage for WebView JS bridge
    private fun kvFile(context: Context, appId: String): File = File(dir(context), "kv_$appId.json")
    private fun grantsFile(context: Context, appId: String): File = File(dir(context), "grants_$appId.json")

    fun kvGet(context: Context, appId: String, key: String): String? {
        val f = kvFile(context, appId)
        if (!f.exists()) return null
        return runCatching {
            val o = JSONObject(f.readText(Charsets.UTF_8))
            if (o.has(key) && !o.isNull(key)) o.optString(key) else null
        }.getOrNull()
    }

    fun kvSet(context: Context, appId: String, key: String, value: String) {
        val f = kvFile(context, appId)
        val o = if (f.exists()) runCatching { JSONObject(f.readText(Charsets.UTF_8)) }.getOrElse { JSONObject() } else JSONObject()
        o.put(key, value)
        f.writeText(o.toString(), Charsets.UTF_8)
    }

    fun kvDelete(context: Context, appId: String, key: String) {
        val f = kvFile(context, appId)
        if (!f.exists()) return
        val o = runCatching { JSONObject(f.readText(Charsets.UTF_8)) }.getOrElse { return }
        o.remove(key)
        f.writeText(o.toString(), Charsets.UTF_8)
    }

    fun kvList(context: Context, appId: String): List<String> {
        val f = kvFile(context, appId)
        if (!f.exists()) return emptyList()
        return runCatching {
            val o = JSONObject(f.readText(Charsets.UTF_8))
            buildList {
                val it = o.keys()
                while (it.hasNext()) add(it.next())
            }
        }.getOrDefault(emptyList())
    }

    fun grantedPeers(context: Context, appId: String): List<String> {
        val f = grantsFile(context, appId)
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val p = arr.optString(i).trim().lowercase()
                    if (p.length >= 12) add(p.take(12))
                }
            }
        }.getOrDefault(emptyList())
    }

    fun grantPeer(context: Context, appId: String, keyPrefix: String) {
        val clean = keyPrefix.trim().lowercase().take(12)
        if (clean.length < 12) return
        val cur = grantedPeers(context, appId).toMutableSet()
        if (cur.add(clean)) {
            val arr = JSONArray()
            cur.forEach { arr.put(it) }
            grantsFile(context, appId).writeText(arr.toString(), Charsets.UTF_8)
        }
    }
}
