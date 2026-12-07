package dev.cm4ker.meshnet.app.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.session.OmmeshAppPrefs
import dev.cm4ker.meshnet.app.text.LinkPreviewData
import dev.cm4ker.meshnet.app.text.LinkPreviewKind
import dev.cm4ker.meshnet.app.text.LinkPreviewStore
import dev.cm4ker.meshnet.app.text.LocalOmmeshLang
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.app.text.TextFormat
import dev.cm4ker.meshnet.app.text.i18n
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Shared reactive UI state synchronizing inline [LinkMarkButton]s and [LinkPreviewSection] cards
 * per `(messageId, url)`, matching `apps/web/src/lib/linkPreview.ts` and `LinkPreview.tsx`.
 */
sealed interface LinkPreviewUiEntry {
    data object Loading : LinkPreviewUiEntry
    data class Shown(val data: LinkPreviewData) : LinkPreviewUiEntry
    data object None : LinkPreviewUiEntry
    data class Failed(val reason: String) : LinkPreviewUiEntry
}

object LinkPreviewUiState {
    private val entries = mutableStateMapOf<String, LinkPreviewUiEntry>()
    /** Per `"messageId|url"` explicit fold/unfold flag in `"tap"` mode (`true` = folded away). */
    private val foldedBySlot = mutableStateMapOf<String, Boolean>()

    private fun slotKey(messageId: String, url: String): String = "$messageId|$url"

    fun entryOf(url: String): LinkPreviewUiEntry? {
        entries[url]?.let { return it }
        LinkPreviewStore.peek(url)?.let { cached ->
            return if (cached.kind == LinkPreviewKind.NONE) LinkPreviewUiEntry.None else LinkPreviewUiEntry.Shown(cached)
        }
        LinkPreviewStore.lastFailure(url)?.let { reason ->
            return LinkPreviewUiEntry.Failed(reason)
        }
        return null
    }

    fun open(messageId: String, url: String) {
        foldedBySlot[slotKey(messageId, url)] = false
    }

    fun fold(messageId: String, url: String) {
        foldedBySlot[slotKey(messageId, url)] = true
    }

    fun isFolded(messageId: String, url: String, mode: String): Boolean {
        val defaultFolded = mode != OmmeshAppPrefs.PREVIEW_AUTO
        return foldedBySlot[slotKey(messageId, url)] ?: defaultFolded
    }

    fun isShown(messageId: String, url: String, mode: String): Boolean =
        mode != OmmeshAppPrefs.PREVIEW_OFF && !isFolded(messageId, url, mode)

    fun isCardVisible(messageId: String, url: String, mode: String): Boolean {
        if (mode == OmmeshAppPrefs.PREVIEW_OFF) return false
        val entry = entryOf(url)
        if (entry !is LinkPreviewUiEntry.Shown) return false
        return !isFolded(messageId, url, mode)
    }

    /** Called by inline [LinkMarkButton] or chip tap: opens, folds back, or retries on failure. */
    fun tap(
        url: String,
        messageId: String,
        scope: CoroutineScope,
        onToast: ((String) -> Unit)? = null,
        mode: String = OmmeshAppPrefs.PREVIEW_TAP
    ) {
        val cur = entryOf(url)
        val slot = slotKey(messageId, url)
        when (cur) {
            is LinkPreviewUiEntry.Loading -> return
            is LinkPreviewUiEntry.None -> return
            is LinkPreviewUiEntry.Shown -> {
                foldedBySlot[slot] = !isFolded(messageId, url, mode)
            }
            is LinkPreviewUiEntry.Failed -> {
                foldedBySlot[slot] = false
                entries[url] = LinkPreviewUiEntry.Loading
                scope.launch {
                    val res = LinkPreviewStore.retry(url)
                    applyFetchResult(url, res, manual = true, onToast = onToast)
                }
            }
            null -> {
                foldedBySlot[slot] = false
                entries[url] = LinkPreviewUiEntry.Loading
                scope.launch {
                    val res = LinkPreviewStore.fetch(url, manual = true)
                    applyFetchResult(url, res, manual = true, onToast = onToast)
                }
            }
        }
    }

    /** Automatic background fetch in `"auto"` mode (skips previously failed URLs). */
    suspend fun autoFetch(url: String) {
        val cur = entryOf(url)
        if (cur != null) return
        entries[url] = LinkPreviewUiEntry.Loading
        val res = LinkPreviewStore.fetch(url, manual = false)
        applyFetchResult(url, res, manual = false, onToast = null)
    }

    private fun applyFetchResult(
        url: String,
        res: LinkPreviewData?,
        manual: Boolean,
        onToast: ((String) -> Unit)?
    ) {
        if (res != null) {
            if (res.kind == LinkPreviewKind.NONE) {
                entries[url] = LinkPreviewUiEntry.None
                if (manual) onToast?.invoke(OmmeshI18n.t("chats.preview.none"))
            } else {
                entries[url] = LinkPreviewUiEntry.Shown(res)
            }
        } else {
            val reason = LinkPreviewStore.lastFailure(url)
            if (reason != null) {
                entries[url] = LinkPreviewUiEntry.Failed(reason)
                if (manual) onToast?.invoke(LinkPreviewStore.refusalText(reason))
            } else {
                // Rate-limited auto fetch: revert to idle so user can still tap manually
                entries.remove(url)
            }
        }
    }

    fun resetForTest() {
        entries.clear()
        foldedBySlot.clear()
    }
}

/**
 * Exact 1-to-1 port of `LinkMark` (`apps/web/src/components/LinkPreview.tsx:17-81`):
 * inline button placed directly after a link for opening, folding back, spinning, or retrying.
 */
@Composable
fun LinkMarkButton(
    url: String,
    messageId: String,
    previewMode: String,
    accentColor: Color,
    mutedColor: Color,
    onToast: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val entry = LinkPreviewUiState.entryOf(url)
    val isFailed = entry is LinkPreviewUiEntry.Failed
    val isLoading = entry is LinkPreviewUiEntry.Loading
    val isGone = entry is LinkPreviewUiEntry.None
    val quiet = previewMode == OmmeshAppPrefs.PREVIEW_AUTO && !isFailed

    if (isGone || quiet) return

    val isOpen = entry is LinkPreviewUiEntry.Shown && !LinkPreviewUiState.isFolded(messageId, url, previewMode)
    val label = when {
        isLoading -> i18n("chats.preview.loading")
        isFailed -> i18n("chats.preview.retry")
        isOpen -> i18n("chats.preview.hide")
        else -> i18n("chats.preview.show")
    }
    val c = LocalOmmeshColors.current
    val tint = when {
        isFailed -> c.warning
        isOpen -> accentColor
        else -> mutedColor
    }

    Box(
        modifier = modifier
            .size(18.dp)
            .clip(c.shape(4.dp))
            .semantics { contentDescription = label }
            .clickable { LinkPreviewUiState.tap(url, messageId, scope, onToast, previewMode) },
        contentAlignment = Alignment.Center
    ) {
        when {
            isLoading -> OmmeshSpinner(size = 11.dp, strokeWidth = 1.6.dp, color = accentColor)
            isFailed -> OmmeshIcon(OmmeshIcons.Refresh, tint = tint, size = 13.dp)
            else -> OmmeshIcon(OmmeshIcons.Preview, tint = tint, size = 13.dp)
        }
    }
}

/**
 * Builds Compose `InlineTextContent` map entries for inline [LinkMarkButton]s after allowed URLs
 * inside a message bubble (`TextFormat.LINK_MARK_PREFIX + url`).
 */
@Composable
fun rememberLinkMarkInlineContent(
    urls: List<String>,
    messageId: String,
    previewMode: String,
    accentColor: Color,
    mutedColor: Color,
    onToast: ((String) -> Unit)? = null
): Map<String, InlineTextContent> {
    if (urls.isEmpty() || previewMode == OmmeshAppPrefs.PREVIEW_OFF) return emptyMap()
    return remember(urls, messageId, previewMode, accentColor, mutedColor) {
        val map = LinkedHashMap<String, InlineTextContent>(urls.size)
        for (u in urls) {
            map["${TextFormat.LINK_MARK_PREFIX}$u"] = InlineTextContent(
                placeholder = Placeholder(
                    width = 20.sp,
                    height = 16.sp,
                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter
                )
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    LinkMarkButton(
                        url = u,
                        messageId = messageId,
                        previewMode = previewMode,
                        accentColor = accentColor,
                        mutedColor = mutedColor,
                        onToast = onToast
                    )
                }
            }
        }
        map
    }
}

/**
 * 1-to-1 port of `apps/web/src/components/LinkPreview.tsx` (`LinkCards` / `LinkCard`).
 * Renders picture, file (including `PICTURE` fallback without bitmap), and page/video cards
 * with centered Play overlay, fold/unfold/retry support, full i18n, and `c.shape(...)`.
 */
@Composable
fun LinkPreviewSection(
    urls: List<String>,
    autoLoad: Boolean,
    textColor: Color,
    mutedColor: Color,
    accentColor: Color,
    modifier: Modifier = Modifier,
    messageId: String = "",
    previewMode: String = if (autoLoad) OmmeshAppPrefs.PREVIEW_AUTO else OmmeshAppPrefs.PREVIEW_TAP,
    inlineMarksActive: Boolean = false,
    onToast: ((String) -> Unit)? = null
) {
    if (urls.isEmpty() || previewMode == OmmeshAppPrefs.PREVIEW_OFF) return
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // In "auto" mode, debounce uncached network fetches so 120fps flings cancel before opening HTTP sockets
    if (previewMode == OmmeshAppPrefs.PREVIEW_AUTO) {
        LaunchedEffect(urls, previewMode) {
            val needFetch = urls.filter { LinkPreviewUiState.entryOf(it) == null }
            if (needFetch.isEmpty()) return@LaunchedEffect
            delay(120)
            for (u in needFetch) {
                LinkPreviewUiState.autoFetch(u)
            }
        }
    }

    fun openUrl(u: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
        }
    }

    val openCards = urls.mapNotNull { u ->
        if (LinkPreviewUiState.isCardVisible(messageId, u, previewMode)) {
            (LinkPreviewUiState.entryOf(u) as? LinkPreviewUiEntry.Shown)?.data
        } else null
    }

    val anyLoading = urls.any { LinkPreviewUiState.entryOf(it) is LinkPreviewUiEntry.Loading }
    val failedUrls = urls.filter { LinkPreviewUiState.entryOf(it) is LinkPreviewUiEntry.Failed }
    val unopenedTapUrls = if (previewMode == OmmeshAppPrefs.PREVIEW_TAP) {
        urls.filter { u ->
            val e = LinkPreviewUiState.entryOf(u)
            e == null || (e is LinkPreviewUiEntry.Shown && LinkPreviewUiState.isFolded(messageId, u, previewMode))
        }
    } else emptyList()

    // Legacy chip fallback when inline LinkMarks aren't mounted in the bubble text
    val showLegacyChips = !inlineMarksActive && previewMode == OmmeshAppPrefs.PREVIEW_TAP && (unopenedTapUrls.isNotEmpty() || openCards.isNotEmpty())
    val showRetryChip = !inlineMarksActive && failedUrls.isNotEmpty()

    if (openCards.isEmpty() && !anyLoading && !showLegacyChips && !showRetryChip) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (showLegacyChips && unopenedTapUrls.isNotEmpty()) {
            val chipShape = c.shape(10.dp)
            Row(
                modifier = Modifier
                    .clip(chipShape)
                    .background(c.text.copy(alpha = 0.08f))
                    .border(1.dp, c.text.copy(alpha = 0.14f), chipShape)
                    .clickable {
                        unopenedTapUrls.forEach { u -> LinkPreviewUiState.tap(u, messageId, scope, onToast) }
                    }
                    .padding(horizontal = 9.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                OmmeshIcon(OmmeshIcons.Preview, tint = accentColor, size = 13.dp)
                Text(
                    text = i18n("chats.preview.show"),
                    color = accentColor,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        if (anyLoading && openCards.isEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OmmeshSpinner(size = 11.dp, strokeWidth = 1.6.dp, color = mutedColor)
                Text(
                    text = i18n("chats.preview.loading"),
                    color = mutedColor,
                    fontSize = 11.5.sp
                )
            }
        }

        if (showRetryChip) {
            val chipShape = c.shape(10.dp)
            Row(
                modifier = Modifier
                    .clip(chipShape)
                    .background(c.text.copy(alpha = 0.08f))
                    .border(1.dp, c.warning.copy(alpha = 0.35f), chipShape)
                    .clickable {
                        failedUrls.forEach { u -> LinkPreviewUiState.tap(u, messageId, scope, onToast) }
                    }
                    .padding(horizontal = 9.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                OmmeshIcon(OmmeshIcons.Refresh, tint = c.warning, size = 13.dp)
                Text(
                    text = i18n("chats.preview.retry"),
                    color = c.warning,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        openCards.forEach { card ->
            val cardShape = c.shape(10.dp)
            when {
                card.kind == LinkPreviewKind.PICTURE && card.imageBitmap != null -> {
                    Box(
                        modifier = Modifier
                            .widthIn(max = 256.dp)
                            .fillMaxWidth()
                            .heightIn(min = 80.dp, max = 200.dp)
                            .clip(cardShape)
                            .background(c.panel)
                            .clickable { openUrl(card.url) }
                    ) {
                        Image(
                            bitmap = card.imageBitmap,
                            contentDescription = i18n("chats.preview.picture", "host" to card.host),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 200.dp)
                        )
                    }
                }
                // `FILE` card, AND fallback for `PICTURE` when imageBitmap is missing (`LinkPreview.tsx:141`)
                card.kind == LinkPreviewKind.FILE || card.kind == LinkPreviewKind.PICTURE -> {
                    val file = card.file
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(cardShape)
                            .background(c.text.copy(alpha = 0.08f))
                            .border(1.dp, c.text.copy(alpha = 0.12f), cardShape)
                            .clickable { openUrl(card.url) }
                            .padding(horizontal = 9.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(c.shape(8.dp))
                                .background(accentColor.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = (file?.mark?.take(4)?.ifBlank { "FILE" } ?: "FILE"),
                                color = accentColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = file?.name?.ifBlank { card.title ?: card.host } ?: card.host,
                                color = textColor,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val meta = listOfNotNull(
                                file?.size?.takeIf { it > 0 }?.let { LinkPreviewStore.formatFileSize(it, lang) },
                                card.host.ifBlank { null }
                            ).joinToString(" · ")
                            if (meta.isNotEmpty()) {
                                Text(
                                    text = meta,
                                    color = mutedColor,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                card.kind == LinkPreviewKind.PAGE -> {
                    val imgBmp = card.imageBitmap
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(cardShape)
                            .background(c.text.copy(alpha = 0.08f))
                            .border(1.dp, c.text.copy(alpha = 0.12f), cardShape)
                            .clickable { openUrl(card.url) }
                    ) {
                        if (imgBmp != null && card.large) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 148.dp)
                            ) {
                                Image(
                                    bitmap = imgBmp,
                                    contentDescription = card.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 148.dp)
                                )
                                // Centered Play icon overlay for video cards (`LinkPreview.tsx:165-171`)
                                if (card.video) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.Center)
                                            .size(38.dp)
                                            .clip(c.shape(999.dp))
                                            .background(Color.Black.copy(alpha = 0.62f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Canvas(modifier = Modifier.size(18.dp)) {
                                            val sx = size.width / 24f
                                            val sy = size.height / 24f
                                            val tri = Path().apply {
                                                moveTo(8f * sx, 5f * sy)
                                                lineTo(8f * sx, 19f * sy)
                                                lineTo(19f * sx, 12f * sy)
                                                close()
                                            }
                                            drawPath(path = tri, color = Color.White)
                                        }
                                    }
                                }
                                if (card.video && card.durationSec != null) {
                                    Text(
                                        text = LinkPreviewStore.formatDuration(card.durationSec),
                                        color = Color.White,
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(6.dp)
                                            .clip(c.shape(4.dp))
                                            .background(Color.Black.copy(alpha = 0.72f))
                                            .padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                if (card.host.isNotBlank()) {
                                    Text(
                                        text = card.host,
                                        color = accentColor,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (!card.title.isNullOrBlank()) {
                                    Text(
                                        text = card.title,
                                        color = textColor,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        lineHeight = 16.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (!card.description.isNullOrBlank()) {
                                    Text(
                                        text = card.description,
                                        color = mutedColor,
                                        fontSize = 11.5.sp,
                                        lineHeight = 15.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (imgBmp != null && !card.large) {
                                Image(
                                    bitmap = imgBmp,
                                    contentDescription = card.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(c.shape(7.dp))
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
