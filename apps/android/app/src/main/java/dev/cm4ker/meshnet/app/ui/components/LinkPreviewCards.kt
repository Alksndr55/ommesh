package dev.cm4ker.meshnet.app.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.text.LinkPreviewData
import dev.cm4ker.meshnet.app.text.LinkPreviewKind
import dev.cm4ker.meshnet.app.text.LinkPreviewStore
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import kotlinx.coroutines.delay

/**
 * 1-to-1 port of `apps/web/src/components/LinkPreview.tsx` (`LinkCards` / `LinkCard`).
 * Shows a compact "Показать превью" chip when auto-previews are disabled, or fetches and renders
 * picture, file, and page cards directly inside the message bubble.
 */
@Composable
fun LinkPreviewSection(
    urls: List<String>,
    autoLoad: Boolean,
    textColor: Color,
    mutedColor: Color,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    if (urls.isEmpty()) return
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val initialCached = remember(urls) { urls.mapNotNull { LinkPreviewStore.peek(it) } }
    val allCached = initialCached.size == urls.size
    var requested by remember(urls, autoLoad) {
        mutableStateOf(autoLoad || initialCached.isNotEmpty())
    }
    var loading by remember(urls, requested) { mutableStateOf(false) }
    var items by remember(urls) { mutableStateOf(initialCached) }

    if (requested && !allCached) {
        LaunchedEffect(urls, requested) {
            val already = urls.mapNotNull { LinkPreviewStore.peek(it) }
            if (already.size == urls.size) {
                items = already
                return@LaunchedEffect
            }
            // Debounce uncached network fetches so 120fps flings cancel before opening HTTP sockets
            delay(120)
            loading = true
            val fetched = ArrayList<LinkPreviewData>(urls.size)
            for (u in urls) {
                val res = LinkPreviewStore.fetch(u)
                if (res != null) fetched.add(res)
            }
            items = fetched
            loading = false
        }
    }

    fun openUrl(u: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
        }
    }

    if (!requested) {
        Row(
            modifier = modifier
                .padding(top = 6.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(c.text.copy(alpha = 0.08f))
                .border(1.dp, c.text.copy(alpha = 0.14f), RoundedCornerShape(10.dp))
                .clickable { requested = true }
                .padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            OmmeshIcon(OmmeshIcons.Attach, tint = accentColor, size = 13.dp)
            Text(
                text = "Показать превью",
                color = accentColor,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium
            )
        }
        return
    }

    val visible = items.filter { it.kind != LinkPreviewKind.NONE }
    if (loading && visible.isEmpty()) {
        Text(
            text = "Загрузка превью…",
            color = mutedColor,
            fontSize = 11.5.sp,
            modifier = modifier.padding(top = 6.dp)
        )
        return
    }
    if (visible.isEmpty()) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        visible.forEach { card ->
            when (card.kind) {
                LinkPreviewKind.PICTURE -> {
                    val imgBmp = card.imageBitmap
                    if (imgBmp != null) {
                        Box(
                            modifier = Modifier
                                .widthIn(max = 256.dp)
                                .fillMaxWidth()
                                .heightIn(min = 80.dp, max = 200.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(c.panel)
                                .clickable { openUrl(card.url) }
                        ) {
                            Image(
                                bitmap = imgBmp,
                                contentDescription = card.title ?: card.host,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 200.dp)
                            )
                        }
                    }
                }
                LinkPreviewKind.FILE -> {
                    val file = card.file
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(c.text.copy(alpha = 0.08f))
                            .border(1.dp, c.text.copy(alpha = 0.12f), RoundedCornerShape(10.dp))
                            .clickable { openUrl(card.url) }
                            .padding(horizontal = 9.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(accentColor.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = (file?.ext?.take(4)?.ifBlank { "FILE" } ?: "FILE"),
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
                                file?.size?.takeIf { it > 0 }?.let { LinkPreviewStore.formatFileSizeRu(it) },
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
                LinkPreviewKind.PAGE -> {
                    val imgBmp = card.imageBitmap
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(c.text.copy(alpha = 0.08f))
                            .border(1.dp, c.text.copy(alpha = 0.12f), RoundedCornerShape(10.dp))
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
                                if (card.video && card.durationSec != null) {
                                    Text(
                                        text = LinkPreviewStore.formatDuration(card.durationSec),
                                        color = Color.White,
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(6.dp)
                                            .clip(RoundedCornerShape(4.dp))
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
                                        .clip(RoundedCornerShape(7.dp))
                                )
                            }
                        }
                    }
                }
                LinkPreviewKind.NONE -> Unit
            }
        }
    }
}
