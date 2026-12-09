package dev.cm4ker.meshnet.app.miniapps

import android.annotation.SuppressLint
import android.content.Context
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import dev.cm4ker.meshnet.app.model.PeerDataDelivery
import dev.cm4ker.meshnet.app.model.PeerDataPacket
import dev.cm4ker.meshnet.app.model.PeerDataSendOptions
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.service.MessageNotifier
import dev.cm4ker.meshnet.app.session.OmmeshController
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.Locale

data class MiniAppNotifyRequest(
    val title: String? = null,
    val body: String,
    val tag: String? = null,
    val peerPrefix: String? = null
)

data class MiniAppWorkerReply(
    val peerPrefix: String,
    val payload: ByteArray,
    val retry: Boolean = true,
    val replaceKey: String? = null,
    val directOnly: Boolean = false
)

data class MiniAppWorkerOutput(
    /** Key -> JSON-encoded value string (ready for `MiniAppsStore.kvSet`). */
    val storageSet: Map<String, String> = emptyMap(),
    val storageDelete: List<String> = emptyList(),
    val activities: List<MiniAppActivity>? = null,
    val notify: MiniAppNotifyRequest? = null,
    val send: List<MiniAppWorkerReply> = emptyList()
)

interface ForegroundMiniAppHost {
    val appSlug: String
    val appId: Int
    fun onIncomingPacket(packet: PeerDataPacket, peerName: String)
    fun onDeliveryUpdate(delivery: PeerDataDelivery) {}
}

/**
 * 1-to-1 port of `apps/web/src/lib/miniapps/runtime.ts` + `workerHost.ts`:
 * Routes incoming MCRS v2 `PEER_DATA` packets when a mini-app UI is closed:
 * - Active foreground app -> forwarded directly into the mounted `MiniAppHostScreen`.
 * - Installed background app with `workerJs` -> executed sequentially in an ephemeral sandboxed
 *   headless `WebView` (2500ms timeout, zero network) applying KV patches, hub activities,
 *   notifications via [MessageNotifier.notifyMiniApp], and optional LoRa auto-replies.
 * - Uninstalled/unknown `appId` -> buffered in [MiniAppsStore] pending inbox (max 32/appId)
 *   and notified via [MessageNotifier.notifyMiniApp]; replayed immediately upon installation.
 */
object MiniAppBackgroundRuntime {
    const val WORKER_TIMEOUT_MS = 2_500L
    const val MAX_AUTO_REPLIES = 2
    private const val WORKER_BASE_URL = "https://miniapp-worker.invalid/"

    private val packetMutex = Mutex()
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()
    val isRunning: Boolean get() = _running.value

    @Volatile
    private var activeHost: ForegroundMiniAppHost? = null

    @Volatile
    private var collectorJob: Job? = null

    @Volatile
    private var activeSnapshotProvider: (() -> SessionSnapshot)? = null

    @Volatile
    private var activeSendPeerData: ((String, Int, ByteArray, PeerDataSendOptions) -> Unit)? = null

    /** Optional hook for JVM unit tests to override headless WebView execution. */
    @Volatile
    internal var workerExecutorOverride: (suspend (MiniAppPackage, JSONObject) -> MiniAppWorkerOutput?)? = null

    fun registerActiveHost(host: ForegroundMiniAppHost): () -> Unit {
        activeHost = host
        return {
            if (activeHost === host) {
                activeHost = null
            }
        }
    }

    /** Convenience overload wiring directly to [OmmeshController]. */
    fun start(
        context: Context,
        scope: CoroutineScope,
        controller: OmmeshController
    ): Job = start(
        context = context,
        scope = scope,
        peerDataPackets = controller.peerDataPackets,
        peerDataDeliveries = controller.peerDataDeliveries,
        snapshotProvider = { controller.snapshot.value },
        onSendPeerData = { peerPrefix, appId, payload, options ->
            controller.sendPeerData(
                peerPrefixHex = peerPrefix,
                appId = appId,
                payload = payload,
                options = options
            )
        }
    )

    /** Starts collecting MCRS v2 peer-data streams and routing packets to foreground/background mini-apps. */
    fun start(
        context: Context,
        scope: CoroutineScope,
        peerDataPackets: Flow<PeerDataPacket>,
        peerDataDeliveries: Flow<PeerDataDelivery> = emptyFlow(),
        snapshotProvider: () -> SessionSnapshot,
        onSendPeerData: (String, Int, ByteArray, PeerDataSendOptions) -> Unit = { _, _, _, _ -> }
    ): Job {
        val appCtx = context.applicationContext
        MiniAppsStore.ensureLoaded(appCtx)
        stop()

        activeSnapshotProvider = snapshotProvider
        activeSendPeerData = onSendPeerData
        _running.value = true

        MiniAppsStore.setPacketReplayHandler { pkg, pending ->
            packetMutex.withLock {
                val snap = activeSnapshotProvider?.invoke() ?: SessionSnapshot()
                val pkt = PeerDataPacket(
                    senderPrefix = pending.peerPrefix,
                    appId = pending.appId,
                    payload = pending.payload,
                    timestamp = pending.timestamp,
                    snr = pending.snr,
                    hops = pending.hops
                )
                runWorkerAndApply(
                    context = appCtx,
                    pkg = pkg,
                    packet = pkt,
                    peerName = pending.peerName,
                    snapshot = snap,
                    onSendPeerData = activeSendPeerData ?: { _, _, _, _ -> }
                )
            }
        }

        val job = scope.launch(Dispatchers.Default) {
            launch {
                peerDataPackets.collect { pkt ->
                    packetMutex.withLock {
                        runCatching {
                            handleIncomingPacket(
                                context = appCtx,
                                packet = pkt,
                                snapshot = snapshotProvider(),
                                onSendPeerData = onSendPeerData
                            )
                        }
                    }
                }
            }
            launch {
                peerDataDeliveries.collect { upd ->
                    val host = activeHost
                    if (host != null && host.appId == upd.appId) {
                        runCatching { host.onDeliveryUpdate(upd) }
                    }
                }
            }
        }
        job.invokeOnCompletion {
            if (collectorJob === job) {
                collectorJob = null
                _running.value = false
            }
        }
        collectorJob = job
        return job
    }

    fun stop() {
        collectorJob?.cancel()
        collectorJob = null
        activeSnapshotProvider = null
        activeSendPeerData = null
        _running.value = false
        MiniAppsStore.setPacketReplayHandler(null)
    }

    private fun resolvePeerName(snapshot: SessionSnapshot, peerPrefix: String): String {
        val clean = peerPrefix.trim().lowercase(Locale.US).take(12)
        val found = snapshot.contacts.firstOrNull {
            it.publicKey.lowercase(Locale.US).startsWith(clean)
        }
        return found?.name?.ifBlank { clean.take(8) } ?: clean.take(8)
    }

    private fun radioKeyOf(snapshot: SessionSnapshot): String =
        snapshot.selfInfo?.publicKey?.trim()?.lowercase(Locale.US).orEmpty().ifEmpty { "local" }

    internal suspend fun handleIncomingPacket(
        context: Context,
        packet: PeerDataPacket,
        snapshot: SessionSnapshot,
        onSendPeerData: (String, Int, ByteArray, PeerDataSendOptions) -> Unit
    ) {
        if (packet.appId == 0) return
        val peerPrefix = packet.senderPrefix.trim().lowercase(Locale.US).take(12)
        val peerName = resolvePeerName(snapshot, peerPrefix)
        val installed = MiniAppsStore.findInstalledByAppId(packet.appId)

        if (installed == null) {
            MiniAppsStore.bufferPendingPacket(
                appId = packet.appId,
                packet = PendingMiniAppPacket(
                    appId = packet.appId,
                    peerPrefix = peerPrefix,
                    peerName = peerName,
                    payload = packet.payload,
                    timestamp = packet.timestamp,
                    snr = packet.snr,
                    hops = packet.hops
                )
            )
            val lang = OmmeshI18n.currentLang
            val catItem = MiniAppsStore.findCatalogByAppId(packet.appId)
            val appName = catItem?.localizedName(lang)
                ?: "App 0x${packet.appId.toString(16)}"
            val title = "$peerName • $appName"
            val body = OmmeshI18n.t("apps.pendingNotice", lang = lang)
            MessageNotifier.notifyMiniApp(
                context = context,
                appId = packet.appId.toString(),
                activityId = null,
                title = title,
                body = body
            )
            return
        }

        MiniAppsStore.grantPeer(context, installed.id, peerPrefix)

        val host = activeHost
        if (host != null && (host.appSlug == installed.id || host.appId == installed.appId)) {
            host.onIncomingPacket(packet, peerName)
            return
        }

        if (installed.workerJs.isNullOrBlank()) return
        runWorkerAndApply(
            context = context,
            pkg = installed,
            packet = packet,
            peerName = peerName,
            snapshot = snapshot,
            onSendPeerData = onSendPeerData
        )
    }

    private suspend fun runWorkerAndApply(
        context: Context,
        pkg: MiniAppPackage,
        packet: PeerDataPacket,
        peerName: String,
        snapshot: SessionSnapshot,
        onSendPeerData: (String, Int, ByteArray, PeerDataSendOptions) -> Unit
    ) {
        if (pkg.workerJs.isNullOrBlank()) return
        val radioKey = radioKeyOf(snapshot)
        val lang = OmmeshI18n.currentLang
        val canStore = "storage" in pkg.permissions
        val storageObj = if (canStore) {
            runCatching {
                MiniAppsStore.kvReadAllParsed(
                    context = context,
                    appId = pkg.id,
                    radioKey = radioKey,
                    permissions = pkg.permissions
                )
            }.getOrElse { JSONObject() }
        } else {
            JSONObject()
        }

        val inputJson = buildWorkerInputJson(
            snapshot = snapshot,
            locale = lang,
            packet = packet,
            peerName = peerName,
            storage = storageObj
        )

        val out = workerExecutorOverride?.invoke(pkg, inputJson)
            ?: runHeadlessWebViewWorker(context, pkg, inputJson)
            ?: return

        if (canStore) {
            for ((k, jsonVal) in out.storageSet) {
                runCatching {
                    MiniAppsStore.kvSet(
                        context = context,
                        appId = pkg.id,
                        key = k,
                        value = jsonVal,
                        radioKey = radioKey,
                        permissions = pkg.permissions
                    )
                }
            }
            for (k in out.storageDelete) {
                runCatching {
                    MiniAppsStore.kvDelete(
                        context = context,
                        appId = pkg.id,
                        key = k,
                        radioKey = radioKey,
                        permissions = pkg.permissions
                    )
                }
            }
        }

        out.activities?.let { acts ->
            MiniAppsStore.setActivities(
                context = context,
                appId = pkg.id,
                list = acts,
                radioKey = radioKey
            )
        }

        val notifyReq = out.notify
        if (notifyReq != null && "notifications" in pkg.permissions) {
            val appTitle = pkg.localizedName(lang)
            val title = notifyReq.title?.takeIf { it.isNotBlank() } ?: run {
                val p = notifyReq.peerPrefix?.takeIf { it.isNotBlank() }
                if (p != null) "${resolvePeerName(snapshot, p)} • $appTitle" else appTitle
            }
            MessageNotifier.notifyMiniApp(
                context = context,
                appId = pkg.appId.toString(),
                activityId = notifyReq.tag,
                title = title,
                body = notifyReq.body
            )
        }

        if (out.send.isNotEmpty() && "peerData" in pkg.permissions && pkg.appId != 0) {
            for (reply in out.send.take(MAX_AUTO_REPLIES)) {
                val targetPrefix = reply.peerPrefix.trim().lowercase(Locale.US).take(12)
                if (targetPrefix.length < 12) continue
                if (!MiniAppsStore.hasPeerGrant(context, pkg.id, targetPrefix)) continue
                val opts = PeerDataSendOptions(
                    retry = reply.retry,
                    replaceKey = reply.replaceKey,
                    directOnly = reply.directOnly
                )
                runCatching {
                    onSendPeerData(targetPrefix, pkg.appId, reply.payload, opts)
                }
            }
        }
    }

    internal fun buildWorkerInputJson(
        snapshot: SessionSnapshot,
        locale: String,
        packet: PeerDataPacket,
        peerName: String,
        storage: JSONObject
    ): JSONObject = JSONObject().apply {
        val self = snapshot.selfInfo
        if (self != null) {
            put(
                "self",
                JSONObject()
                    .put("keyPrefix", self.publicKey.take(12).lowercase(Locale.US))
                    .put("name", self.name)
            )
        } else {
            put("self", JSONObject.NULL)
        }
        put("locale", if (locale.lowercase(Locale.US).startsWith("ru")) "ru" else "en")
        put(
            "packet",
            JSONObject().apply {
                put("peerPrefix", packet.senderPrefix.trim().lowercase(Locale.US).take(12))
                put("peerName", peerName)
                put("payloadB64", Base64.encodeToString(packet.payload, Base64.NO_WRAP))
                put("timestamp", packet.timestamp)
                put("snr", packet.snr)
                if (packet.hops != null) put("hops", packet.hops) else put("hops", JSONObject.NULL)
            }
        )
        put("storage", storage)
    }

    internal fun parseWorkerOutputJson(raw: String): MiniAppWorkerOutput? {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val storageSet = LinkedHashMap<String, String>()
        root.optJSONObject("storageSet")?.let { setObj ->
            val it = setObj.keys()
            while (it.hasNext()) {
                val k = it.next()
                val v = setObj.opt(k)
                storageSet[k] = jsonValueToString(v)
            }
        }
        val storageDelete = buildList {
            val arr = root.optJSONArray("storageDelete")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val k = arr.optString(i, "")
                    if (k.isNotEmpty()) add(k)
                }
            }
        }
        val activities = if (root.has("activities") && !root.isNull("activities")) {
            root.optJSONArray("activities")?.let { MiniAppsStore.parseActivitiesJsonArray(it) }
        } else {
            null
        }
        val notify = root.optJSONObject("notify")?.let { n ->
            val body = n.optString("body", "")
            if (body.isBlank()) {
                null
            } else {
                MiniAppNotifyRequest(
                    title = if (n.has("title") && !n.isNull("title")) n.optString("title").ifBlank { null } else null,
                    body = body,
                    tag = if (n.has("tag") && !n.isNull("tag")) n.optString("tag").ifBlank { null } else null,
                    peerPrefix = if (n.has("peerPrefix") && !n.isNull("peerPrefix")) {
                        n.optString("peerPrefix").trim().lowercase(Locale.US).take(12).ifBlank { null }
                    } else null
                )
            }
        }
        val send = buildList {
            val arr = root.optJSONArray("send")
            if (arr != null) {
                for (i in 0 until minOf(arr.length(), MAX_AUTO_REPLIES)) {
                    val item = arr.optJSONObject(i) ?: continue
                    val peer = item.optString("peerPrefix", "").trim().lowercase(Locale.US).take(12)
                    val payloadArr = item.optJSONArray("payload") ?: continue
                    val bytes = ByteArray(payloadArr.length()) { idx ->
                        (payloadArr.optInt(idx, 0) and 0xFF).toByte()
                    }
                    if (peer.length >= 12 && bytes.isNotEmpty()) {
                        add(
                            MiniAppWorkerReply(
                                peerPrefix = peer,
                                payload = bytes,
                                retry = item.optBoolean("retry", true),
                                replaceKey = if (item.has("replaceKey") && !item.isNull("replaceKey")) {
                                    item.optString("replaceKey").ifBlank { null }
                                } else null,
                                directOnly = item.optBoolean("directOnly", false)
                            )
                        )
                    }
                }
            }
        }
        return MiniAppWorkerOutput(
            storageSet = storageSet,
            storageDelete = storageDelete,
            activities = activities,
            notify = notify,
            send = send
        )
    }

    private fun jsonValueToString(v: Any?): String = when (v) {
        null, JSONObject.NULL -> "null"
        is String -> JSONObject.quote(v)
        is JSONObject, is JSONArray, is Boolean, is Number -> v.toString()
        else -> JSONObject.quote(v.toString())
    }

    private fun jsSafeJson(raw: String): String = raw
        .replace("</", "<\\/")
        .replace("\u2028", "\\u2028")
        .replace("\u2029", "\\u2029")

    internal fun buildWorkerHarnessHtml(workerJs: String, inputJson: JSONObject): String {
        val safeWorker = workerJs.replace(Regex("</script>", RegexOption.IGNORE_CASE), "<\\/script>")
        val safeInput = jsSafeJson(inputJson.toString())
        val csp = "default-src 'none'; script-src 'unsafe-inline'; style-src 'none'; img-src 'none'; font-src 'none'; connect-src 'none'; form-action 'none'; frame-src 'none';"
        return """
            <!doctype html>
            <html><head>
            <meta charset="utf-8">
            <meta http-equiv="Content-Security-Policy" content="$csp">
            <script>
            "use strict";
            (function() {
              var blocked = function() { throw new Error("network disabled in mini-app sandbox"); };
              window.fetch = function() { return Promise.reject(new Error("network disabled in mini-app sandbox")); };
              window.XMLHttpRequest = blocked;
              window.WebSocket = blocked;
              window.EventSource = blocked;
              window.importScripts = blocked;
              window.open = blocked;
              var self = window;
              try {
                $safeWorker
              } catch (loadErr) {
                if (window.OmmeshWorkerNative) {
                  window.OmmeshWorkerNative.onError(String(loadErr && loadErr.message ? loadErr.message : loadErr));
                }
                return;
              }
              function b64ToBytes(b64) {
                var bin = atob(b64 || "");
                var out = new Uint8Array(bin.length);
                for (var i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
                return out;
              }
              function normalizeOut(out) {
                if (!out || typeof out !== "object") return {};
                if (Array.isArray(out.send)) {
                  out.send = out.send.map(function(item) {
                    if (!item || typeof item !== "object") return item;
                    var p = item.payload;
                    if (p instanceof Uint8Array || ArrayBuffer.isView(p)) {
                      return Object.assign({}, item, { payload: Array.from(new Uint8Array(p.buffer, p.byteOffset, p.byteLength)) });
                    }
                    return item;
                  });
                }
                return out;
              }
              try {
                if (typeof self.onPacket !== "function") {
                  window.OmmeshWorkerNative && window.OmmeshWorkerNative.onResult("{}");
                  return;
                }
                var raw = $safeInput;
                var input = {
                  self: raw.self,
                  locale: raw.locale,
                  storage: raw.storage || {},
                  packet: {
                    peerPrefix: raw.packet.peerPrefix,
                    peerName: raw.packet.peerName,
                    payload: b64ToBytes(raw.packet.payloadB64),
                    timestamp: raw.packet.timestamp,
                    snr: raw.packet.snr,
                    hops: raw.packet.hops
                  }
                };
                Promise.resolve(self.onPacket(input)).then(function(res) {
                  var json = JSON.stringify(normalizeOut(res || {}));
                  window.OmmeshWorkerNative && window.OmmeshWorkerNative.onResult(json);
                }, function(err) {
                  window.OmmeshWorkerNative && window.OmmeshWorkerNative.onError(String(err && err.message ? err.message : err));
                });
              } catch (runErr) {
                window.OmmeshWorkerNative && window.OmmeshWorkerNative.onError(String(runErr && runErr.message ? runErr.message : runErr));
              }
            })();
            </script>
            </head><body></body></html>
        """.trimIndent()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun runHeadlessWebViewWorker(
        context: Context,
        pkg: MiniAppPackage,
        inputJson: JSONObject
    ): MiniAppWorkerOutput? {
        val workerJs = pkg.workerJs ?: return null
        val html = buildWorkerHarnessHtml(workerJs, inputJson)
        val resultDeferred = CompletableDeferred<MiniAppWorkerOutput?>()
        return try {
            withOwnedWorkerResource(
                dispatcher = Dispatchers.Main.immediate,
                create = { WebView(context.applicationContext) },
                initialize = {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = false
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.blockNetworkLoads = true
                    settings.blockNetworkImage = true
                    addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun onResult(json: String) {
                                resultDeferred.complete(parseWorkerOutputJson(json))
                            }

                            @JavascriptInterface
                            fun onError(@Suppress("UNUSED_PARAMETER") message: String) {
                                resultDeferred.complete(null)
                            }
                        },
                        "OmmeshWorkerNative"
                    )
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): WebResourceResponse? {
                            val url = request?.url?.toString().orEmpty()
                            if (url.startsWith(WORKER_BASE_URL)) return null
                            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                        }
                    }
                    loadDataWithBaseURL(WORKER_BASE_URL, html, "text/html", "utf-8", null)
                },
                release = {
                    try {
                        stopLoading()
                    } finally {
                        try {
                            removeJavascriptInterface("OmmeshWorkerNative")
                        } finally {
                            destroy()
                        }
                    }
                }
            ) {
                withTimeoutOrNull(WORKER_TIMEOUT_MS) { resultDeferred.await() }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
}
