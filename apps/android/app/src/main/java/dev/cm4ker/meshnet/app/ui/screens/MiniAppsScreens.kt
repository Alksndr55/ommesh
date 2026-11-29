package dev.cm4ker.meshnet.app.ui.screens

import android.annotation.SuppressLint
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.cm4ker.meshnet.app.miniapps.MiniAppPackage
import dev.cm4ker.meshnet.app.miniapps.MiniAppsStore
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
import kotlinx.coroutines.launch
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

/**
 * Isolated offline WebView host for an installed `.omapp` mini-app:
 * blocks all external network requests (`connect-src 'none'`), injects Ommesh theme CSS variables,
 * and exposes a scoped KV storage bridge.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MiniAppHostScreen(
    pkg: MiniAppPackage,
    onUninstall: () -> Unit,
    onBack: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current

    val sandboxHtml = remember(pkg.id, pkg.html, c.isDark, c.bg, c.accent) {
        val cssVars = """
            :root {
              color-scheme: ${if (c.isDark) "dark" else "light"};
              --bg: ${colorHex(c.bg)};
              --panel: ${colorHex(c.panel)};
              --elevated: ${colorHex(c.elevated)};
              --text: ${colorHex(c.text)};
              --text-muted: ${colorHex(c.textMuted)};
              --text-faint: ${colorHex(c.textFaint)};
              --accent: ${colorHex(c.accent)};
              --border: ${colorHex(c.border)};
              --danger: ${colorHex(c.danger)};
              --success: ${colorHex(c.success)};
            }
            html, body { margin: 0; padding: 0; background: var(--bg); color: var(--text); font-family: system-ui, sans-serif; }
        """.trimIndent()
        val csp = "default-src 'none'; script-src 'unsafe-inline' blob:; style-src 'unsafe-inline'; img-src data: blob:; font-src data:; connect-src 'none'; form-action 'none'; frame-src 'none';"
        val sdkShim = """
            <script>
            (function(){
              var ctx = {
                appId: ${pkg.appId},
                self: null,
                locale: "ru",
                theme: { id: "native", appearance: "${if (c.isDark) "dark" else "light"}", textScale: 1, tokens: {} },
                viewport: { width: window.innerWidth || 360, height: window.innerHeight || 640, safeBottom: 0, safeLeft: 0, safeRight: 0, keyboardHeight: 0, keyboardOpen: false, mobile: true },
                radio: { connected: true, maxPayloadBytes: 120, supportsPeerData: false },
                initialActivityId: null,
                grantedPeers: []
              };
              var noop = function(){ return function(){}; };
              var api = {
                get context(){ return ctx; },
                peers: {
                  list: function(){ return Promise.resolve([]); },
                  pick: function(){ return Promise.resolve(null); }
                },
                transport: {
                  send: function(){ return Promise.reject(new Error("peerData unavailable")); },
                  onPacket: noop,
                  onDelivery: noop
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
                  list: function(){ return Promise.resolve([]); }
                },
                ui: {
                  setActivities: function(){ return Promise.resolve(); },
                  notify: function(){ return Promise.resolve(); },
                  onThemeChange: noop,
                  onViewportChange: noop,
                  onOpenActivity: noop,
                  close: function(){}
                }
              };
              window.ommesh = api;
              window.ommeshReady = Promise.resolve(api);
            })();
            </script>
        """.trimIndent()
        val inject = "<meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1,maximum-scale=1\"><meta http-equiv=\"Content-Security-Policy\" content=\"$csp\"><style>$cssVars</style>$sdkShim"
        if (pkg.html.contains("<head", ignoreCase = true)) {
            pkg.html.replaceFirst(Regex("<head([^>]*)>", RegexOption.IGNORE_CASE), "<head$1>$inject")
        } else {
            "<!doctype html><html><head>$inject</head><body>${pkg.html}</body></html>"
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
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .navigationBarsPadding()
        )
    }
}
