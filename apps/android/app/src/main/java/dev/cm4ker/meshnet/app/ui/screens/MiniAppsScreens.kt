package dev.cm4ker.meshnet.app.ui.screens

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.cm4ker.meshnet.app.miniapps.MiniAppPackage
import dev.cm4ker.meshnet.app.miniapps.MiniAppsStore
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.PeerDataDelivery
import dev.cm4ker.meshnet.app.model.PeerDataPacket
import dev.cm4ker.meshnet.app.model.PeerDataRouteStatus
import dev.cm4ker.meshnet.app.model.PeerDataSendOptions
import dev.cm4ker.meshnet.app.model.PeerDataSendOutcome
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.ui.components.OmmeshAvatar
import dev.cm4ker.meshnet.app.ui.components.OmmeshButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshButtonSize
import dev.cm4ker.meshnet.app.ui.components.OmmeshButtonVariant
import dev.cm4ker.meshnet.app.ui.components.OmmeshGroup
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcon
import dev.cm4ker.meshnet.app.ui.components.OmmeshIconButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcons
import dev.cm4ker.meshnet.app.ui.components.OmmeshRowDivider
import dev.cm4ker.meshnet.app.ui.components.OmmeshScreenHead
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import dev.cm4ker.meshnet.app.ui.theme.OmmeshColors
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import kotlin.math.max

/**
 * 1-to-1 port of `AppsHome.tsx` + `AppsStoreView.tsx`:
 * Installed mini-apps, remote catalog (`cm4ker.github.io/ommesh-miniapps`),
 * SHA-256 verified downloads, and `.omapp` sideloading.
 */
@Composable
fun MiniAppsScreen(
    onOpenApp: (String) -> Unit
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    remember(context) { MiniAppsStore.ensureLoaded(context) }
    val state by MiniAppsStore.state.collectAsState()
    var filter by remember { mutableStateOf("all") }
    var busyId by remember { mutableStateOf<String?>(null) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        if (state.catalog.isEmpty()) {
            MiniAppsStore.refreshCatalog(context)
        }
    }

    val sideloadLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val raw = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: error("Не удалось прочитать файл")
            MiniAppsStore.installSideload(context, raw).getOrThrow()
        }.onSuccess { pkg ->
            statusMsg = "Установлено: ${pkg.name}"
            onOpenApp(pkg.id)
        }.onFailure { err ->
            statusMsg = "Ошибка: ${err.message}"
        }
    }

    val installedList = remember(state.installed) { state.installed.values.sortedBy { it.name } }
    val filteredCatalog = remember(state.catalog, filter) {
        state.catalog.filter { item ->
            when (filter) {
                "p2p" -> item.scope != "standalone"
                "standalone" -> item.scope == "standalone"
                else -> true
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .heightIn(min = 52.dp)
                .padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "Приложения",
                color = c.text,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.2).sp,
                modifier = Modifier.weight(1f)
            )
            OmmeshIconButton(
                onClick = { sideloadLauncher.launch(arrayOf("*/*")) }
            ) {
                OmmeshIcon(OmmeshIcons.Plus, tint = c.textMuted, size = 20.dp)
            }
            OmmeshIconButton(
                onClick = {
                    scope.launch {
                        val res = MiniAppsStore.refreshCatalog(context)
                        statusMsg = res.fold(
                            onSuccess = { "Каталог обновлён ($it)" },
                            onFailure = { "Офлайн-каталог (${it.message})" }
                        )
                    }
                }
            ) {
                OmmeshIcon(OmmeshIcons.Refresh, tint = if (state.loadingCatalog) c.accent else c.textMuted, size = 18.dp)
            }
        }

        // Filter chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("all" to "Все", "p2p" to "С друзьями", "standalone" to "Офлайн").forEach { (id, label) ->
                val active = filter == id
                Text(
                    text = label,
                    color = if (active) c.accentContrast else c.text,
                    fontSize = 12.5.sp,
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (active) c.accent else c.panel)
                        .border(1.dp, if (active) c.accent else c.border, RoundedCornerShape(14.dp))
                        .clickable { filter = id }
                        .padding(horizontal = 11.dp, vertical = 5.dp)
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            statusMsg?.let { msg ->
                Text(
                    text = msg,
                    color = c.accent,
                    fontSize = 12.5.sp,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
            }

            if (installedList.isNotEmpty()) {
                OmmeshGroup(title = "УСТАНОВЛЕННЫЕ") {
                    installedList.forEachIndexed { idx, pkg ->
                        if (idx > 0) OmmeshRowDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenApp(pkg.id) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OmmeshAvatar(name = pkg.name, size = 38.dp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(pkg.name, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = pkg.description.ifBlank { "v${pkg.version}" },
                                    color = c.textMuted,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OmmeshIconButton(onClick = { MiniAppsStore.uninstall(context, pkg.id) }, size = 32.dp) {
                                OmmeshIcon(OmmeshIcons.Trash, tint = c.textMuted, size = 16.dp)
                            }
                        }
                    }
                }
            }

            OmmeshGroup(
                title = "КАТАЛОГ OMMESH",
                note = state.catalogError?.let { "Не удалось обновить каталог: $it" }
            ) {
                if (filteredCatalog.isEmpty()) {
                    Text(
                        text = if (state.loadingCatalog) "Загрузка каталога…" else "Каталог пуст. Нажмите «Обновить» или «+», чтобы установить .omapp файл.",
                        color = c.textMuted,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(14.dp)
                    )
                } else {
                    filteredCatalog.forEachIndexed { idx, item ->
                        if (idx > 0) OmmeshRowDivider()
                        val inst = state.installed[item.id]
                        val hasUpdate = inst != null && inst.version != item.version
                        val busy = busyId == item.id
                        val kb = max(1, (item.sizeBytes + 512) / 1024)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OmmeshAvatar(name = item.name, size = 40.dp)
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(item.name, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = "v${item.version} · $kb КБ · ${if (item.scope == "standalone") "Офлайн" else "P2P"}",
                                    color = c.textFaint,
                                    fontSize = 11.5.sp
                                )
                                if (item.description.isNotBlank()) {
                                    Text(
                                        text = item.description,
                                        color = c.textMuted,
                                        fontSize = 12.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            OmmeshButton(
                                onClick = {
                                    if (inst != null && !hasUpdate) {
                                        onOpenApp(item.id)
                                    } else {
                                        busyId = item.id
                                        scope.launch {
                                            val res = MiniAppsStore.installFromCatalog(context, item)
                                            busyId = null
                                            res.onSuccess { pkg ->
                                                statusMsg = "Установлено: ${pkg.name}"
                                                onOpenApp(pkg.id)
                                            }.onFailure { err ->
                                                statusMsg = "Ошибка установки: ${err.message}"
                                            }
                                        }
                                    }
                                },
                                variant = if (inst == null || hasUpdate) OmmeshButtonVariant.PRIMARY else OmmeshButtonVariant.DEFAULT,
                                size = OmmeshButtonSize.SM,
                                enabled = !busy
                            ) {
                                Text(
                                    text = when {
                                        busy -> "…"
                                        hasUpdate -> "Обновить"
                                        inst != null -> "Открыть"
                                        else -> "Скачать"
                                    },
                                    color = if (inst == null || hasUpdate) c.accentContrast else c.text,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.navigationBarsPadding())
        }
    }
}

private fun colorHex(color: Color): String = String.format("#%06X", color.toArgb() and 0xFFFFFF)

private fun jsSafeJson(raw: String): String = raw
    .replace("</", "<\\/")
    .replace("\u2028", "\\u2028")
    .replace("\u2029", "\\u2029")

private fun miniAppLook(c: OmmeshColors): String? = when (c.id) {
    "olive" -> "lcd"
    "pebble" -> "classic"
    else -> null
}

private fun miniAppThemeTokens(c: OmmeshColors): LinkedHashMap<String, String> = linkedMapOf(
    "bg" to colorHex(c.bg),
    "panel" to colorHex(c.panel),
    "chrome" to colorHex(c.chrome),
    "elevated" to colorHex(c.elevated),
    "hover" to colorHex(c.hover),
    "selected" to colorHex(c.selected),
    "border" to colorHex(c.border),
    "borderStrong" to colorHex(c.borderStrong),
    "text" to colorHex(c.text),
    "textMuted" to colorHex(c.textMuted),
    "textFaint" to colorHex(c.textFaint),
    "accent" to colorHex(c.accent),
    "accentContrast" to colorHex(c.accentContrast),
    "danger" to colorHex(c.danger),
    "warning" to colorHex(c.warning),
    "success" to colorHex(c.success),
    "bubbleOut" to colorHex(c.bubbleOut),
    "bubbleIn" to colorHex(c.bubbleIn),
    "bubbleText" to colorHex(c.bubbleText),
    "bubbleTextMuted" to colorHex(c.bubbleTextMuted)
)

private fun miniAppThemeJson(c: OmmeshColors, textScale: Float): JSONObject {
    val tokensObj = JSONObject()
    miniAppThemeTokens(c).forEach { (k, v) -> tokensObj.put(k, v) }
    return JSONObject().apply {
        put("id", c.id)
        put("appearance", if (c.isDark) "dark" else "light")
        miniAppLook(c)?.let { put("look", it) }
        put("textScale", textScale.toDouble())
        put("tokens", tokensObj)
    }
}

private fun camelToKebab(name: String): String =
    name.replace(Regex("[A-Z]")) { "-${it.value.lowercase()}" }

private fun buildThemeCssVars(c: OmmeshColors, textScale: Float): String {
    val lines = miniAppThemeTokens(c).entries.joinToString("\n") { (k, v) ->
        "  --${camelToKebab(k)}: $v;"
    }
    return """
        :root {
          color-scheme: ${if (c.isDark) "dark" else "light"};
        $lines
          --text-scale: $textScale;
          --safe-bottom: 0px;
          --safe-left: 0px;
          --safe-right: 0px;
          --keyboard-height: 0px;
        }
    """.trimIndent()
}

private fun contactRouteJson(
    contact: ContactRecord?,
    liveRoute: PeerDataRouteStatus? = null
): JSONObject? {
    if (liveRoute != null) {
        return JSONObject().apply {
            put("mode", liveRoute.mode)
            if (liveRoute.hops != null) put("hops", liveRoute.hops) else put("hops", JSONObject.NULL)
            put("manual", liveRoute.manual)
            put("healthy", liveRoute.healthy)
            put("floodCooldownRemainingMs", liveRoute.floodCooldownRemainingMs)
            put("queuedCount", liveRoute.queuedCount)
            put("airtimeWaitMs", liveRoute.airtimeWaitMs)
            put("channelBusy", liveRoute.channelBusy)
        }
    }
    if (contact == null) return null
    val isFlood = contact.outPathLen == 0xFF
    val hops = if (isFlood) null else (contact.outPathLen and 0x3F)
    return JSONObject().apply {
        put("mode", if (isFlood) "flood" else "direct")
        if (hops != null) put("hops", hops) else put("hops", JSONObject.NULL)
        put("manual", false)
        put("healthy", !isFlood && (hops ?: 0) <= 3)
        put("floodCooldownRemainingMs", 0)
        put("queuedCount", 0)
        put("airtimeWaitMs", 0)
        put("channelBusy", false)
    }
}

private fun contactRouteLabel(contact: ContactRecord): String {
    if (contact.outPathLen == 0xFF) return "Поиск"
    val hops = contact.outPathLen and 0x3F
    return if (hops == 0) "Прямой" else "Через $hops"
}

private fun buildPeerJson(
    prefix: String,
    contact: ContactRecord?,
    liveRoute: PeerDataRouteStatus? = null
): JSONObject = JSONObject().apply {
    val cleanPrefix = prefix.lowercase().take(12)
    put("keyPrefix", cleanPrefix)
    put("name", contact?.name?.ifBlank { cleanPrefix.take(8) } ?: cleanPrefix.take(8))
    put("supportsPeerData", JSONObject.NULL)
    contactRouteJson(contact, liveRoute)?.let { put("route", it) }
}

private fun buildGrantedPeersJson(
    context: android.content.Context,
    appSlug: String,
    snapshot: SessionSnapshot,
    routeLookup: (String) -> PeerDataRouteStatus? = { null }
): JSONArray {
    val arr = JSONArray()
    val grants = MiniAppsStore.grantedPeers(context, appSlug)
    for (prefix in grants) {
        val found = snapshot.contacts.find { it.publicKey.lowercase().startsWith(prefix) }
        arr.put(buildPeerJson(prefix, found, routeLookup(prefix)))
    }
    return arr
}

private fun buildRadioJson(snapshot: SessionSnapshot): JSONObject {
    val connected = snapshot.status == SessionStatus.READY
    val supportsPeerData = connected && (snapshot.mcrs?.supportsPeerData == true)
    return JSONObject().apply {
        put("connected", connected)
        put("maxPayloadBytes", 150)
        put("maxFloodPayloadBytes", 64)
        put("supportsPeerData", supportsPeerData)
        snapshot.selfInfo?.let { self ->
            put("sf", self.spreadingFactor)
            put("bwHz", self.bandwidthHz)
            put("cr", self.codingRate)
        }
    }
}

private fun buildSelfJson(snapshot: SessionSnapshot): Any {
    val self = snapshot.selfInfo ?: return JSONObject.NULL
    return JSONObject().apply {
        put("keyPrefix", self.publicKey.take(12).lowercase())
        put("name", self.name)
    }
}

/**
 * Isolated offline WebView host for an installed `.omapp` mini-app:
 * blocks all external network requests (`connect-src 'none'`), injects exact Ommesh theme CSS
 * variables + `data-appearance` / `data-look` attributes, exposes the full `window.ommesh` SDK
 * bridge (scoped KV storage, native contact picker `peers.pick()`, granted peers, and live MCRS v2
 * `peerData` TX/RX transport).
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MiniAppHostScreen(
    pkg: MiniAppPackage,
    snapshot: SessionSnapshot = SessionSnapshot(),
    textScale: Float = 1f,
    peerDataPackets: Flow<PeerDataPacket> = emptyFlow(),
    peerDataDeliveries: Flow<PeerDataDelivery> = emptyFlow(),
    onSendPeerData: (String, Int, ByteArray, PeerDataSendOptions, (Result<PeerDataSendOutcome>) -> Unit) -> Unit = { _, _, _, _, cb ->
        cb(Result.failure(IllegalStateException("peerData unavailable")))
    },
    onCancelPeerData: (String, Int, String?) -> Unit = { _, _, _ -> },
    onPeerDataRouteStatus: (String) -> PeerDataRouteStatus? = { null },
    onUninstall: () -> Unit,
    onBack: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val latestSnapshot by rememberUpdatedState(snapshot)
    val latestOnSendPeerData by rememberUpdatedState(onSendPeerData)
    val latestOnCancelPeerData by rememberUpdatedState(onCancelPeerData)
    val latestOnRouteStatus by rememberUpdatedState(onPeerDataRouteStatus)
    val latestOnBack by rememberUpdatedState(onBack)

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            webViewRef?.let { wv ->
                runCatching {
                    wv.stopLoading()
                    wv.removeJavascriptInterface("OmmeshNative")
                    wv.destroy()
                }
            }
            webViewRef = null
        }
    }
    var pendingPickReqId by remember { mutableStateOf<Int?>(null) }
    var pickerQuery by remember { mutableStateOf("") }

    fun evalJs(script: String) {
        mainHandler.post {
            webViewRef?.evaluateJavascript(script, null)
        }
    }

    fun pushGrantedPeers() {
        val peersJson = jsSafeJson(
            buildGrantedPeersJson(context, pkg.id, latestSnapshot, latestOnRouteStatus).toString()
        )
        evalJs("window.__ommeshHost && window.__ommeshHost.setPeers($peersJson);")
    }

    fun finishPick(contact: ContactRecord?) {
        val reqId = pendingPickReqId ?: return
        pendingPickReqId = null
        if (contact == null) {
            evalJs("window.__ommeshHost && window.__ommeshHost.resolvePick($reqId, null);")
            return
        }
        val prefix = contact.publicKey.take(12).lowercase()
        MiniAppsStore.grantPeer(context, pkg.id, prefix)
        val peerJson = jsSafeJson(buildPeerJson(prefix, contact, latestOnRouteStatus(prefix)).toString())
        val peersJson = jsSafeJson(
            buildGrantedPeersJson(context, pkg.id, latestSnapshot, latestOnRouteStatus).toString()
        )
        evalJs(
            "window.__ommeshHost && (window.__ommeshHost.setPeers($peersJson), window.__ommeshHost.resolvePick($reqId, $peerJson));"
        )
    }

    // Live theme sync without reloading the mini-app
    LaunchedEffect(c.id, c.isDark, textScale, webViewRef) {
        if (webViewRef != null) {
            val themeJson = jsSafeJson(miniAppThemeJson(c, textScale).toString())
            evalJs("window.__ommeshHost && window.__ommeshHost.setTheme($themeJson);")
        }
    }

    // Live radio/self/peers route sync without reloading the mini-app
    LaunchedEffect(snapshot.status, snapshot.mcrs, snapshot.selfInfo, snapshot.contacts, webViewRef) {
        if (webViewRef != null) {
            val radioJson = jsSafeJson(buildRadioJson(snapshot).toString())
            val selfJson = jsSafeJson(buildSelfJson(snapshot).toString())
            val peersJson = jsSafeJson(
                buildGrantedPeersJson(context, pkg.id, snapshot, latestOnRouteStatus).toString()
            )
            evalJs(
                "window.__ommeshHost && window.__ommeshHost.syncState($selfJson, $radioJson, $peersJson);"
            )
        }
    }

    // Stream incoming MCRS v2 peerData packets for this mini-app into the WebView
    LaunchedEffect(pkg.id, pkg.appId, peerDataPackets) {
        if (pkg.appId == 0) return@LaunchedEffect
        peerDataPackets.collect { pkt ->
            if (pkt.appId != pkg.appId) return@collect
            val prefix = pkt.senderPrefix.lowercase().take(12)
            MiniAppsStore.grantPeer(context, pkg.id, prefix)
            val contact = latestSnapshot.contacts.find { it.publicKey.lowercase().startsWith(prefix) }
            val peerName = contact?.name?.ifBlank { prefix.take(8) } ?: prefix.take(8)
            val obj = JSONObject().apply {
                put("peerPrefix", prefix)
                put("peerName", peerName)
                put("payloadB64", Base64.encodeToString(pkt.payload, Base64.NO_WRAP))
                put("timestamp", pkt.timestamp)
                put("snr", pkt.snr)
                if (pkt.hops != null) put("hops", pkt.hops) else put("hops", JSONObject.NULL)
            }
            pushGrantedPeers()
            evalJs("window.__ommeshHost && window.__ommeshHost.onPacket(${jsSafeJson(obj.toString())});")
        }
    }

    // Stream MCRS v2 peerData delivery updates (sent / delivered / failed) into the WebView
    LaunchedEffect(pkg.id, pkg.appId, peerDataDeliveries) {
        if (pkg.appId == 0) return@LaunchedEffect
        peerDataDeliveries.collect { upd ->
            if (upd.appId != pkg.appId) return@collect
            val obj = JSONObject().apply {
                put("packetId", upd.packetId)
                put("peerPrefix", upd.peerPrefix.lowercase().take(12))
                put("status", upd.status)
                put("attempt", upd.attempt)
                upd.flood?.let { put("flood", it) }
                upd.rttMs?.let { put("rttMs", it) }
                upd.retryAfterMs?.let { put("retryAfterMs", it) }
                upd.reason?.let { put("reason", it) }
                upd.error?.let { put("error", it) }
            }
            evalJs("window.__ommeshHost && window.__ommeshHost.onDelivery(${jsSafeJson(obj.toString())});")
        }
    }

    val selfKeyForLoad = snapshot.selfInfo?.publicKey.orEmpty()
    val sandboxHtml = remember(pkg.id, pkg.version, pkg.html, selfKeyForLoad) {
        val baseStyle = """
            ${buildThemeCssVars(c, textScale)}
            * { box-sizing: border-box; }
            html, body {
              margin: 0;
              padding: 0;
              width: 100%;
              height: 100%;
              background: var(--bg);
              color: var(--text);
              font-family: var(--font-ui, "IBM Plex Sans", ui-sans-serif, system-ui, -apple-system, "Segoe UI", Roboto, sans-serif);
              font-size: calc(14px * var(--text-scale, 1));
              -webkit-font-smoothing: antialiased;
              -webkit-tap-highlight-color: transparent;
              overscroll-behavior: contain;
            }
            :root[data-look] *,
            :root[data-look] *::before,
            :root[data-look] *::after {
              border-radius: 0 !important;
            }
            :root[data-look="lcd"] {
              --font-ui: ui-monospace, "Cascadia Mono", Consolas, monospace;
            }
            :root[data-look="classic"] {
              --font-ui: Tahoma, Verdana, "Segoe UI", sans-serif;
            }
        """.trimIndent()
        val csp = "default-src 'none'; script-src 'unsafe-inline' blob:; style-src 'unsafe-inline'; img-src data: blob:; font-src data:; connect-src 'none'; form-action 'none'; frame-src 'none';"
        val initialCtxJson = jsSafeJson(
            JSONObject().apply {
                put("appId", pkg.appId)
                put("self", buildSelfJson(snapshot))
                put("locale", "ru")
                put("theme", miniAppThemeJson(c, textScale))
                put("viewport", JSONObject().apply {
                    put("width", 360)
                    put("height", 640)
                    put("safeBottom", 0)
                    put("safeLeft", 0)
                    put("safeRight", 0)
                    put("keyboardHeight", 0)
                    put("keyboardOpen", false)
                    put("mobile", true)
                })
                put("radio", buildRadioJson(snapshot))
                put("initialActivityId", JSONObject.NULL)
                put("grantedPeers", buildGrantedPeersJson(context, pkg.id, snapshot, latestOnRouteStatus))
            }.toString()
        )
        val sdkShim = """
            <script>
            (function(){
              var ctx = $initialCtxJson;
              ctx.viewport.width = window.innerWidth || 360;
              ctx.viewport.height = window.innerHeight || 640;

              var nextReqId = 1;
              var pendingPicks = {};
              var pendingSends = {};
              var onPkt = new Set(), onDel = new Set(), onTheme = new Set(), onVp = new Set(), onAct = new Set(), onPeers = new Set();
              var pktQueue = [], delQueue = [];

              function applyTheme(theme) {
                if (!theme) return;
                var root = document.documentElement;
                root.dataset.appearance = theme.appearance || "dark";
                if (theme.look) root.dataset.look = theme.look;
                else delete root.dataset.look;
                root.style.colorScheme = theme.appearance || "dark";
                root.style.setProperty("--text-scale", String(theme.textScale || 1));
                if (theme.tokens) {
                  for (var k in theme.tokens) {
                    if (Object.prototype.hasOwnProperty.call(theme.tokens, k)) {
                      var cssName = "--" + k.replace(/[A-Z]/g, function (m) { return "-" + m.toLowerCase(); });
                      root.style.setProperty(cssName, theme.tokens[k]);
                    }
                  }
                }
              }

              function applyViewport(vp) {
                if (!vp) return;
                var root = document.documentElement;
                root.style.setProperty("--safe-bottom", Math.max(0, Math.round(vp.safeBottom || 0)) + "px");
                root.style.setProperty("--safe-left", Math.max(0, Math.round(vp.safeLeft || 0)) + "px");
                root.style.setProperty("--safe-right", Math.max(0, Math.round(vp.safeRight || 0)) + "px");
                root.style.setProperty("--keyboard-height", Math.max(0, Math.round(vp.keyboardHeight || 0)) + "px");
                root.dataset.keyboard = vp.keyboardOpen ? "open" : "closed";
                root.dataset.mobile = vp.mobile ? "1" : "0";
              }

              function bytesToB64(arr) {
                var u8 = arr instanceof Uint8Array ? arr : new Uint8Array(arr);
                var s = "";
                for (var i = 0; i < u8.length; i++) s += String.fromCharCode(u8[i]);
                return btoa(s);
              }

              function b64ToBytes(b64) {
                var bin = atob(b64 || "");
                var out = new Uint8Array(bin.length);
                for (var i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
                return out;
              }

              applyTheme(ctx.theme);
              applyViewport(ctx.viewport);

              window.__ommeshHost = {
                setTheme: function(theme) {
                  ctx = Object.assign({}, ctx, { theme: theme });
                  applyTheme(theme);
                  onTheme.forEach(function(fn){ try { fn(theme); } catch(e){} });
                },
                syncState: function(selfInfo, radioInfo, peers) {
                  ctx = Object.assign({}, ctx, { self: selfInfo, radio: radioInfo, grantedPeers: peers || [] });
                  onPeers.forEach(function(fn){ try { fn(ctx.grantedPeers); } catch(e){} });
                },
                setPeers: function(peers) {
                  ctx = Object.assign({}, ctx, { grantedPeers: peers || [] });
                  onPeers.forEach(function(fn){ try { fn(ctx.grantedPeers); } catch(e){} });
                },
                resolvePick: function(reqId, peer) {
                  var p = pendingPicks[reqId];
                  if (p) {
                    delete pendingPicks[reqId];
                    p.resolve(peer || null);
                  }
                },
                resolveSend: function(reqId, result, errMsg) {
                  var p = pendingSends[reqId];
                  if (p) {
                    delete pendingSends[reqId];
                    if (errMsg) p.reject(new Error(errMsg));
                    else p.resolve(result);
                  }
                },
                onPacket: function(raw) {
                  if (!raw) return;
                  var pkt = {
                    peerPrefix: raw.peerPrefix,
                    peerName: raw.peerName,
                    payload: b64ToBytes(raw.payloadB64),
                    timestamp: raw.timestamp,
                    snr: raw.snr,
                    hops: raw.hops
                  };
                  if (onPkt.size === 0) {
                    pktQueue.push(pkt);
                    if (pktQueue.length > 64) pktQueue.shift();
                  } else {
                    onPkt.forEach(function(fn){ try { fn(pkt); } catch(e){} });
                  }
                },
                onDelivery: function(upd) {
                  if (!upd) return;
                  if (onDel.size === 0) {
                    delQueue.push(upd);
                    if (delQueue.length > 64) delQueue.shift();
                  } else {
                    onDel.forEach(function(fn){ try { fn(upd); } catch(e){} });
                  }
                }
              };

              var api = {
                get context(){ return ctx; },
                peers: {
                  list: function(){
                    try {
                      var raw = window.OmmeshNative ? window.OmmeshNative.listPeers() : "[]";
                      var list = JSON.parse(raw || "[]");
                      ctx = Object.assign({}, ctx, { grantedPeers: list });
                      return Promise.resolve(list);
                    } catch(e){ return Promise.resolve([]); }
                  },
                  pick: function(options){
                    return new Promise(function(resolve, reject){
                      if (!window.OmmeshNative) { resolve(null); return; }
                      var id = nextReqId++;
                      pendingPicks[id] = { resolve: resolve, reject: reject };
                      try {
                        window.OmmeshNative.pickPeer(id, JSON.stringify(options || {}));
                      } catch(e) {
                        delete pendingPicks[id];
                        reject(e);
                      }
                    });
                  },
                  onChange: function(fn){ onPeers.add(fn); return function(){ onPeers.delete(fn); }; }
                },
                transport: {
                  send: function(peerPrefix, payload, options){
                    return new Promise(function(resolve, reject){
                      if (!window.OmmeshNative) { reject(new Error("peerData unavailable")); return; }
                      var id = nextReqId++;
                      pendingSends[id] = { resolve: resolve, reject: reject };
                      try {
                        var b64 = bytesToB64(payload);
                        window.OmmeshNative.sendPeerData(id, String(peerPrefix || ""), b64, JSON.stringify(options || {}));
                      } catch(e) {
                        delete pendingSends[id];
                        reject(e);
                      }
                    });
                  },
                  routeStatus: function(peerPrefix){
                    try {
                      var raw = window.OmmeshNative ? window.OmmeshNative.routeStatus(String(peerPrefix || "")) : "";
                      return Promise.resolve(raw ? JSON.parse(raw) : null);
                    } catch(e){ return Promise.resolve(null); }
                  },
                  cancel: function(peerPrefix, replaceKey){
                    try {
                      if (window.OmmeshNative) window.OmmeshNative.cancelPeerData(String(peerPrefix || ""), replaceKey ? String(replaceKey) : "");
                    } catch(e){}
                    return Promise.resolve();
                  },
                  onPacket: function(fn){
                    onPkt.add(fn);
                    if (pktQueue.length) {
                      var queued = pktQueue.splice(0, pktQueue.length);
                      Promise.resolve().then(function(){ queued.forEach(function(p){ if (onPkt.has(fn)) fn(p); }); });
                    }
                    return function(){ onPkt.delete(fn); };
                  },
                  onDelivery: function(fn){
                    onDel.add(fn);
                    if (delQueue.length) {
                      var queued = delQueue.splice(0, delQueue.length);
                      Promise.resolve().then(function(){ queued.forEach(function(u){ if (onDel.has(fn)) fn(u); }); });
                    }
                    return function(){ onDel.delete(fn); };
                  }
                },
                storage: {
                  get: function(k){
                    try {
                      var v = window.OmmeshNative ? window.OmmeshNative.kvGet(String(k)) : "";
                      return Promise.resolve(v ? JSON.parse(v) : null);
                    } catch(e){ return Promise.resolve(null); }
                  },
                  set: function(k, v){
                    try { if (window.OmmeshNative) window.OmmeshNative.kvSet(String(k), JSON.stringify(v)); } catch(e){}
                    return Promise.resolve();
                  },
                  delete: function(k){
                    try { if (window.OmmeshNative) window.OmmeshNative.kvDelete(String(k)); } catch(e){}
                    return Promise.resolve();
                  },
                  list: function(){
                    try {
                      var raw = window.OmmeshNative ? window.OmmeshNative.kvList() : "[]";
                      return Promise.resolve(JSON.parse(raw || "[]"));
                    } catch(e){ return Promise.resolve([]); }
                  }
                },
                ui: {
                  setActivities: function(){ return Promise.resolve(); },
                  notify: function(){ return Promise.resolve(); },
                  onThemeChange: function(fn){ onTheme.add(fn); return function(){ onTheme.delete(fn); }; },
                  onViewportChange: function(fn){ onVp.add(fn); return function(){ onVp.delete(fn); }; },
                  onOpenActivity: function(fn){ onAct.add(fn); return function(){ onAct.delete(fn); }; },
                  close: function(){ try { if (window.OmmeshNative) window.OmmeshNative.close(); } catch(e){} }
                }
              };
              window.ommesh = api;
              window.ommeshReady = Promise.resolve(api);
            })();
            </script>
        """.trimIndent()
        val inject = "<meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1,maximum-scale=1,viewport-fit=cover\"><meta http-equiv=\"Content-Security-Policy\" content=\"$csp\"><style>$baseStyle</style>$sdkShim"
        val headMatch = Regex("<head([^>]*)>", RegexOption.IGNORE_CASE).find(pkg.html)
        if (headMatch != null) {
            pkg.html.substring(0, headMatch.range.last + 1) + inject + pkg.html.substring(headMatch.range.last + 1)
        } else {
            val lookAttr = miniAppLook(c)?.let { " data-look=\"$it\"" }.orEmpty()
            "<!doctype html><html data-appearance=\"${if (c.isDark) "dark" else "light"}\"$lookAttr data-mobile=\"1\" data-keyboard=\"closed\"><head>$inject</head><body>${pkg.html}</body></html>"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
    ) {
        OmmeshScreenHead(
            title = pkg.name,
            onBack = onBack,
            actions = {
                OmmeshIconButton(onClick = {
                    onUninstall()
                    onBack()
                }) {
                    OmmeshIcon(OmmeshIcons.Trash, tint = c.textMuted, size = 17.dp)
                }
            }
        )
        HorizontalDivider(color = c.border)
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    webViewRef = this
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = false
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    setBackgroundColor(c.bg.toArgb())
                    addJavascriptInterface(
                        object {
                            @JavascriptInterface
                            fun kvGet(key: String): String = MiniAppsStore.kvGet(ctx, pkg.id, key) ?: ""

                            @JavascriptInterface
                            fun kvSet(key: String, value: String) {
                                MiniAppsStore.kvSet(ctx, pkg.id, key, value)
                            }

                            @JavascriptInterface
                            fun kvDelete(key: String) {
                                MiniAppsStore.kvDelete(ctx, pkg.id, key)
                            }

                            @JavascriptInterface
                            fun kvList(): String {
                                val arr = JSONArray()
                                MiniAppsStore.kvList(ctx, pkg.id).forEach { arr.put(it) }
                                return arr.toString()
                            }

                            @JavascriptInterface
                            fun listPeers(): String =
                                buildGrantedPeersJson(ctx, pkg.id, latestSnapshot, latestOnRouteStatus).toString()

                            @JavascriptInterface
                            fun cancelPeerData(peerPrefix: String, replaceKey: String) {
                                mainHandler.post {
                                    if (!pkg.permissions.contains("peerData") || pkg.appId == 0) return@post
                                    val clean = peerPrefix.trim().lowercase().take(12)
                                    latestOnCancelPeerData(clean, pkg.appId, replaceKey.ifBlank { null })
                                }
                            }

                            @JavascriptInterface
                            fun routeStatus(peerPrefix: String): String {
                                val clean = peerPrefix.trim().lowercase().take(12)
                                val live = latestOnRouteStatus(clean)
                                val found = latestSnapshot.contacts.find {
                                    it.publicKey.lowercase().startsWith(clean)
                                }
                                return contactRouteJson(found, live)?.toString() ?: ""
                            }

                            @JavascriptInterface
                            fun pickPeer(reqId: Int, @Suppress("UNUSED_PARAMETER") optionsJson: String) {
                                mainHandler.post {
                                    // Cancel any superseded pick request cleanly
                                    pendingPickReqId?.let { prev ->
                                        evalJs("window.__ommeshHost && window.__ommeshHost.resolvePick($prev, null);")
                                    }
                                    pickerQuery = ""
                                    pendingPickReqId = reqId
                                }
                            }

                            @JavascriptInterface
                            fun sendPeerData(
                                reqId: Int,
                                peerPrefix: String,
                                payloadB64: String,
                                optionsJson: String
                            ) {
                                mainHandler.post {
                                    if (!pkg.permissions.contains("peerData") || pkg.appId == 0) {
                                        val err = JSONObject.quote("permission denied: peerData")
                                        evalJs("window.__ommeshHost && window.__ommeshHost.resolveSend($reqId, null, $err);")
                                        return@post
                                    }
                                    val clean = peerPrefix.trim().lowercase().take(12)
                                    val bytes = runCatching { Base64.decode(payloadB64, Base64.DEFAULT) }
                                        .getOrElse {
                                            val err = JSONObject.quote("invalid payload")
                                            evalJs("window.__ommeshHost && window.__ommeshHost.resolveSend($reqId, null, $err);")
                                            return@post
                                        }
                                    val opts = runCatching { JSONObject(optionsJson.ifBlank { "{}" }) }
                                        .getOrElse { JSONObject() }
                                    val sendOptions = PeerDataSendOptions(
                                        retry = if (opts.has("retry") && !opts.isNull("retry")) {
                                            opts.optBoolean("retry", true)
                                        } else {
                                            true
                                        },
                                        maxAttempts = if (opts.has("maxAttempts") && !opts.isNull("maxAttempts")) {
                                            opts.optInt("maxAttempts").takeIf { it > 0 }
                                        } else {
                                            null
                                        },
                                        replaceKey = if (opts.has("replaceKey") && !opts.isNull("replaceKey")) {
                                            opts.optString("replaceKey").ifBlank { null }
                                        } else {
                                            null
                                        },
                                        directOnly = opts.optBoolean("directOnly", false)
                                    )
                                    latestOnSendPeerData(clean, pkg.appId, bytes, sendOptions) { res ->
                                        res.fold(
                                            onSuccess = { outcome ->
                                                val resultJson = JSONObject().apply {
                                                    put("packetId", outcome.packetId)
                                                    put("flood", outcome.flood)
                                                    put("estTimeoutMs", outcome.estTimeoutMs)
                                                    put("queued", outcome.queued)
                                                    put("coalesced", outcome.coalesced)
                                                }.toString()
                                                evalJs(
                                                    "window.__ommeshHost && window.__ommeshHost.resolveSend($reqId, ${jsSafeJson(resultJson)}, null);"
                                                )
                                            },
                                            onFailure = { e ->
                                                val err = JSONObject.quote(e.message ?: "peerData unavailable")
                                                evalJs(
                                                    "window.__ommeshHost && window.__ommeshHost.resolveSend($reqId, null, $err);"
                                                )
                                            }
                                        )
                                    }
                                }
                            }

                            @JavascriptInterface
                            fun close() {
                                mainHandler.post { latestOnBack() }
                            }
                        },
                        "OmmeshNative"
                    )
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                            val url = request?.url?.toString().orEmpty()
                            if (url.startsWith("https://miniapp.invalid/")) return null
                            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                        }
                    }
                    loadDataWithBaseURL("https://miniapp.invalid/", sandboxHtml, "text/html", "utf-8", null)
                }
            },
            update = { view ->
                webViewRef = view
                view.setBackgroundColor(c.bg.toArgb())
            },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .navigationBarsPadding()
        )
    }

    if (pendingPickReqId != null) {
        val chatContacts = remember(snapshot.contacts, pickerQuery) {
            val q = pickerQuery.trim().lowercase()
            snapshot.contacts
                .filter { it.type == 1 }
                .filter { ct ->
                    q.isEmpty() ||
                        ct.name.lowercase().contains(q) ||
                        ct.publicKey.lowercase().contains(q)
                }
                .sortedWith(
                    compareByDescending<ContactRecord> { (it.flags and 1) != 0 }
                        .thenByDescending { it.lastAdvert }
                        .thenBy { it.name.ifBlank { it.publicKey }.lowercase() }
                )
        }
        ModalBottomSheet(
            onDismissRequest = { finishPick(null) },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.elevated,
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp),
            dragHandle = {
                Box(
                    modifier = Modifier
                        .padding(top = 10.dp, bottom = 6.dp)
                        .width(38.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(c.borderStrong)
                )
            }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp)
                    .padding(bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Выбрать контакт",
                    color = c.text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "${pkg.name} сможет обмениваться данными с выбранным контактом.",
                    color = c.textMuted,
                    fontSize = 13.sp
                )
                // Search field
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(c.panel)
                        .border(1.dp, c.border, RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OmmeshIcon(OmmeshIcons.Search, tint = c.textFaint, size = 16.dp)
                    Box(modifier = Modifier.weight(1f)) {
                        if (pickerQuery.isEmpty()) {
                            Text("Поиск контакта…", color = c.textFaint, fontSize = 14.sp)
                        }
                        BasicTextField(
                            value = pickerQuery,
                            onValueChange = { pickerQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(color = c.text, fontSize = 14.sp),
                            cursorBrush = SolidColor(c.accent),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (pickerQuery.isNotEmpty()) {
                        OmmeshIconButton(onClick = { pickerQuery = "" }, size = 24.dp) {
                            OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 14.dp)
                        }
                    }
                }

                if (chatContacts.isEmpty()) {
                    Text(
                        text = if (pickerQuery.isNotBlank()) "Никого не найдено" else "Нет сохранённых контактов",
                        color = c.textMuted,
                        fontSize = 13.5.sp,
                        modifier = Modifier.padding(vertical = 18.dp, horizontal = 4.dp)
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 380.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(c.panel)
                            .border(1.dp, c.border, RoundedCornerShape(12.dp))
                            .verticalScroll(rememberScrollState())
                    ) {
                        chatContacts.forEachIndexed { idx, ct ->
                            if (idx > 0) HorizontalDivider(color = c.border, thickness = 1.dp)
                            val display = ct.name.ifBlank { ct.publicKey.take(12) }
                            val prefix = ct.publicKey.take(12).lowercase()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { finishPick(ct) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OmmeshAvatar(name = display, size = 36.dp)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = display,
                                        color = c.text,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = "${contactRouteLabel(ct)} ·",
                                            color = c.textMuted,
                                            fontSize = 12.sp
                                        )
                                        Text(
                                            text = prefix,
                                            color = c.textMuted,
                                            fontSize = 12.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
