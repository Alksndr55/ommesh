package dev.cm4ker.meshnet.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.ui.components.OmmeshAvatar
import dev.cm4ker.meshnet.app.ui.components.OmmeshButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshButtonSize
import dev.cm4ker.meshnet.app.ui.components.OmmeshButtonVariant
import dev.cm4ker.meshnet.app.ui.components.OmmeshGroup
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcon
import dev.cm4ker.meshnet.app.ui.components.OmmeshIconButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcons
import dev.cm4ker.meshnet.app.ui.components.OmmeshLinkRow
import dev.cm4ker.meshnet.app.ui.components.OmmeshRowDivider
import dev.cm4ker.meshnet.app.ui.components.OmmeshSearchField
import dev.cm4ker.meshnet.app.ui.components.bearingCompassRu
import dev.cm4ker.meshnet.app.ui.components.distanceKm
import dev.cm4ker.meshnet.app.ui.components.formatAgo
import dev.cm4ker.meshnet.app.ui.components.formatDistanceRu
import dev.cm4ker.meshnet.app.ui.components.hasValidPosition
import dev.cm4ker.meshnet.app.ui.components.nodeKindRu
import dev.cm4ker.meshnet.app.ui.components.pluralRu
import dev.cm4ker.meshnet.app.ui.components.routeLabelRu
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max

enum class NodeKindFilter(val label: String) {
    ALL("Все"),
    FAVOURITES("Избранные"),
    PEOPLE("Люди"),
    REPEATERS("Репитеры"),
    ROOMS("Комнаты"),
    SENSORS("Датчики")
}

enum class NodeSortOrder(val label: String) {
    RECENT("Недавно слышны"),
    NEAR("Ближе"),
    NAME("По имени")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NodesScreen(
    snapshot: SessionSnapshot,
    onOpenConversation: (String) -> Unit,
    onOpenProfile: ((String) -> Unit)? = null,
    onResetContactPath: (String) -> Unit = {},
    onRemoveContact: (String) -> Unit = {}
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var query by rememberSaveable { mutableStateOf("") }
    var kindFilter by rememberSaveable { mutableStateOf(NodeKindFilter.ALL) }
    var sortOrder by rememberSaveable { mutableStateOf(NodeSortOrder.RECENT) }
    var filterOpen by remember { mutableStateOf(false) }
    var toolsOpen by remember { mutableStateOf(false) }
    var directOnly by rememberSaveable { mutableStateOf(false) }
    // Smooth 3-detent sheet fraction: 0.14 (peek), 0.44 (half), 0.94 (full)
    val sheetFraction = remember { Animatable(0.44f) }
    var selectedNode by remember { mutableStateOf<ContactRecord?>(null) }
    var showLinks by rememberSaveable { mutableStateOf(true) }
    var showCoverage by rememberSaveable { mutableStateOf(false) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var zoom by remember { mutableFloatStateOf(1f) }

    val self = snapshot.selfInfo
    val selfHasPos = self != null && hasValidPosition(self.lat, self.lon)
    val filterChanged = kindFilter != NodeKindFilter.ALL || sortOrder != NodeSortOrder.RECENT || directOnly

    val filteredNodes = remember(snapshot.contacts, query, kindFilter, sortOrder, directOnly, self) {
        val q = query.trim().lowercase()
        snapshot.contacts.filter { node ->
            val matchesQuery = q.isEmpty() ||
                node.name.lowercase().contains(q) ||
                node.publicKey.lowercase().startsWith(q)
            val matchesKind = when (kindFilter) {
                NodeKindFilter.ALL -> true
                NodeKindFilter.FAVOURITES -> (node.flags and 1) != 0
                NodeKindFilter.PEOPLE -> node.type == 1
                NodeKindFilter.REPEATERS -> node.type == 2
                NodeKindFilter.ROOMS -> node.type == 3
                NodeKindFilter.SENSORS -> node.type == 4
            }
            val matchesDirect = !directOnly || node.outPathLen == 0
            matchesQuery && matchesKind && matchesDirect
        }.sortedWith(
            when (sortOrder) {
                NodeSortOrder.RECENT -> compareByDescending<ContactRecord> { (it.flags and 1) != 0 }
                    .thenByDescending { it.lastAdvert }
                    .thenBy { it.name.lowercase() }
                NodeSortOrder.NEAR -> compareBy<ContactRecord> { node ->
                    if (selfHasPos && hasValidPosition(node.lat, node.lon)) {
                        distanceKm(self!!.lat, self.lon, node.lat, node.lon)
                    } else Double.MAX_VALUE
                }
                NodeSortOrder.NAME -> compareBy<ContactRecord> { it.name.lowercase() }
            }
        )
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(if (c.isDark) Color(0xFF14181C) else Color(0xFFE7ECEF))
    ) {
        val totalHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val sheetFrac = sheetFraction.value.coerceIn(0.14f, 0.94f)
        val mapFrac = (1f - sheetFrac).coerceAtLeast(0.06f)

        // Top: Mesh Map Canvas
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(mapFrac + 0.03f)
                .align(Alignment.TopCenter)
        ) {
            MeshMapCanvas(
                snapshot = snapshot,
                nodes = filteredNodes,
                showLinks = showLinks,
                showCoverage = showCoverage,
                panX = panX,
                panY = panY,
                zoom = zoom,
                onTransform = { dx, dy, zoomFactor ->
                    panX += dx
                    panY += dy
                    zoom = (zoom * zoomFactor).coerceIn(0.45f, 3.5f)
                },
                onSelectNode = { node ->
                    if (onOpenProfile != null) onOpenProfile(node.publicKey) else selectedNode = node
                },
                modifier = Modifier.fillMaxSize()
            )

            // OSM attribution (top-left, matching web Mesh.tsx)
            Text(
                text = "© участники OpenStreetMap",
                color = c.textMuted.copy(alpha = 0.8f),
                fontSize = 10.sp,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(start = 8.dp, top = 6.dp)
            )

            // Top-right floating map controls (exact 5 buttons from web Mesh.tsx)
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 8.dp, end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MapControlButton(
                    icon = OmmeshIcons.Group,
                    active = directOnly,
                    onClick = { toolsOpen = true }
                )
                MapControlButton(
                    icon = OmmeshIcons.Radio,
                    active = showCoverage,
                    onClick = { showCoverage = !showCoverage }
                )
                MapControlButton(
                    icon = OmmeshIcons.Waves,
                    active = showLinks,
                    onClick = { showLinks = !showLinks }
                )
                MapControlButton(
                    icon = OmmeshIcons.Fit,
                    active = false,
                    onClick = {
                        panX = 0f
                        panY = 0f
                        zoom = 0.85f
                    }
                )
                MapControlButton(
                    icon = OmmeshIcons.Locate,
                    active = false,
                    onClick = {
                        panX = 0f
                        panY = 0f
                        zoom = 1.15f
                    }
                )
            }
        }

        // Bottom: Smooth 3-detent Pull-Sheet (peek 14% / half 44% / full 94%)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(sheetFrac)
                .align(Alignment.BottomCenter)
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                .background(c.bg)
        ) {
            // Grab handle pill (follows finger 1:1 and snaps to peek / half / full)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(totalHeightPx) {
                        detectVerticalDragGestures(
                            onVerticalDrag = { _, dragAmount ->
                                val deltaFrac = -dragAmount / totalHeightPx
                                scope.launch {
                                    sheetFraction.snapTo((sheetFraction.value + deltaFrac).coerceIn(0.14f, 0.94f))
                                }
                            },
                            onDragEnd = {
                                val detents = listOf(0.14f, 0.44f, 0.94f)
                                val nearest = detents.minBy { abs(it - sheetFraction.value) }
                                scope.launch { sheetFraction.animateTo(nearest, tween(200)) }
                            }
                        )
                    }
                    .clickable {
                        val next = when {
                            sheetFraction.value < 0.30f -> 0.44f
                            sheetFraction.value < 0.70f -> 0.94f
                            else -> 0.44f
                        }
                        scope.launch { sheetFraction.animateTo(next, tween(220)) }
                    }
                    .padding(top = 10.dp, bottom = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 36.dp, height = 4.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(c.borderStrong)
                )
            }

            // Search + Filter button row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OmmeshSearchField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "Найти узел",
                    trailingNote = pluralRu(filteredNodes.size, "узел", "узла", "узлов"),
                    noteHighlighted = filterChanged,
                    modifier = Modifier.weight(1f)
                )
                Box {
                    OmmeshIconButton(
                        onClick = { filterOpen = true },
                        active = filterChanged,
                        size = 36.dp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (filterChanged) c.accentSubtle else c.hover)
                    ) {
                        OmmeshIcon(
                            OmmeshIcons.Sliders,
                            tint = if (filterChanged) c.accent else c.textMuted,
                            size = 17.dp
                        )
                    }
                    if (filterChanged) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = (-4).dp, y = 4.dp)
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(c.accent)
                        )
                    }
                }
            }

            // Active filter chips strip
            if (filterChanged) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (kindFilter != NodeKindFilter.ALL) {
                        FilterChipPill(
                            label = kindFilter.label,
                            selected = true,
                            onClick = { kindFilter = NodeKindFilter.ALL }
                        )
                    }
                    if (sortOrder != NodeSortOrder.RECENT) {
                        FilterChipPill(
                            label = sortOrder.label,
                            selected = true,
                            onClick = { sortOrder = NodeSortOrder.RECENT }
                        )
                    }
                }
            }

            if (filteredNodes.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (snapshot.contacts.isEmpty()) "Узлы ещё не обнаружены" else "Никого не нашлось",
                        color = c.textMuted,
                        fontSize = 14.sp
                    )
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(filteredNodes, key = { it.publicKey }) { node ->
                        NodeListRow(
                            node = node,
                            selfLat = self?.lat ?: 0.0,
                            selfLon = self?.lon ?: 0.0,
                            selfHasPos = selfHasPos,
                            onClick = {
                                if (onOpenProfile != null) onOpenProfile(node.publicKey) else selectedNode = node
                            }
                        )
                    }
                }
            }
        }
    }

    // Filter & Sort Bottom Sheet (matches FilterSheetHost in Mesh.tsx)
    if (filterOpen) {
        ModalBottomSheet(
            onDismissRequest = { filterOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.bg,
            dragHandle = null
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(top = 14.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Фильтр и порядок",
                        color = c.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    OmmeshIconButton(onClick = { filterOpen = false }) {
                        OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                    }
                }
                OmmeshGroup(title = "ПОКАЗЫВАТЬ") {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        NodeKindFilter.entries.forEach { k ->
                            FilterChipPill(
                                label = k.label,
                                selected = kindFilter == k,
                                onClick = { kindFilter = k }
                            )
                        }
                    }
                }
                OmmeshGroup(title = "ПОРЯДОК") {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        NodeSortOrder.entries.forEach { o ->
                            FilterChipPill(
                                label = o.label,
                                selected = sortOrder == o,
                                onClick = { sortOrder = o }
                            )
                        }
                    }
                }
                if (filterChanged) {
                    OmmeshGroup {
                        OmmeshLinkRow(
                            label = "Сбросить фильтр",
                            showChevron = false,
                            onClick = {
                                kindFilter = NodeKindFilter.ALL
                                sortOrder = NodeSortOrder.RECENT
                                directOnly = false
                                filterOpen = false
                            }
                        )
                    }
                }
            }
        }
    }

    // Map Tools Sheet (top-right tools button, matching Mesh.tsx tools menu)
    if (toolsOpen) {
        ModalBottomSheet(
            onDismissRequest = { toolsOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.bg,
            dragHandle = null
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(top = 14.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Инструменты карты",
                        color = c.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    OmmeshIconButton(onClick = { toolsOpen = false }) {
                        OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                    }
                }
                OmmeshGroup {
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Group,
                        label = "Кто меня слышит напрямую",
                        value = if (directOnly) "Вкл" else "Все",
                        showChevron = false,
                        onClick = {
                            directOnly = !directOnly
                            toolsOpen = false
                        }
                    )
                    OmmeshRowDivider()
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Radio,
                        label = "Зоны покрытия репитеров",
                        value = if (showCoverage) "Вкл" else "Выкл",
                        showChevron = false,
                        onClick = {
                            showCoverage = !showCoverage
                            toolsOpen = false
                        }
                    )
                    OmmeshRowDivider()
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Waves,
                        label = "Линии связей",
                        value = if (showLinks) "Вкл" else "Выкл",
                        showChevron = false,
                        onClick = {
                            showLinks = !showLinks
                            toolsOpen = false
                        }
                    )
                    OmmeshRowDivider()
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Fit,
                        label = "Вписать все узлы",
                        showChevron = false,
                        onClick = {
                            panX = 0f
                            panY = 0f
                            zoom = 0.85f
                            toolsOpen = false
                        }
                    )
                }
            }
        }
    }

    // Node Profile Bottom Sheet (matches Profile.tsx)
    val node = selectedNode
    if (node != null) {
        ModalBottomSheet(
            onDismissRequest = { selectedNode = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.bg,
            dragHandle = null
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(top = 14.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OmmeshAvatar(
                        name = node.name.ifBlank { node.publicKey.take(8) },
                        size = 48.dp,
                        nodeType = node.type
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = node.name.ifBlank { node.publicKey.take(10) },
                            color = c.text,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = buildString {
                                append(nodeKindRu(node.type))
                                if (node.lastAdvert > 0) {
                                    append(" · ")
                                    append(formatAgo(node.lastAdvert))
                                }
                            },
                            color = c.textMuted,
                            fontSize = 12.5.sp
                        )
                    }
                    OmmeshIconButton(onClick = { selectedNode = null }) {
                        OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                    }
                }

                // Primary action: Message (for Chat / Room nodes)
                if (node.type == 1 || node.type == 3) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OmmeshButton(
                            onClick = {
                                val convId = node.conversationId
                                selectedNode = null
                                onOpenConversation(convId)
                            },
                            variant = OmmeshButtonVariant.PRIMARY,
                            size = OmmeshButtonSize.LG,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Написать", color = c.accentContrast, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                }

                OmmeshGroup(title = "СВЕДЕНИЯ") {
                    val routeStr = routeLabelRu(node.outPathLen) ?: "маршрут неизвестен"
                    OmmeshLinkRow(label = "Маршрут", value = routeStr, showChevron = false)
                    if (selfHasPos && hasValidPosition(node.lat, node.lon)) {
                        OmmeshRowDivider()
                        val d = distanceKm(self!!.lat, self.lon, node.lat, node.lon)
                        val dir = bearingCompassRu(self.lat, self.lon, node.lat, node.lon)
                        OmmeshLinkRow(
                            label = "Расстояние",
                            value = "${formatDistanceRu(d)} $dir",
                            showChevron = false
                        )
                    }
                    if (hasValidPosition(node.lat, node.lon)) {
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            icon = OmmeshIcons.Location,
                            label = "Координаты",
                            value = String.format(Locale.US, "%.4f, %.4f", node.lat, node.lon),
                            onClick = {
                                val uri = Uri.parse(
                                    String.format(Locale.US, "geo:%.5f,%.5f?q=%.5f,%.5f(%s)", node.lat, node.lon, node.lat, node.lon, Uri.encode(node.name))
                                )
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                            }
                        )
                    }
                    OmmeshRowDivider()
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Refresh,
                        label = "Сбросить маршрут",
                        showChevron = false,
                        onClick = {
                            onResetContactPath(node.publicKey)
                            selectedNode = null
                        }
                    )
                    OmmeshRowDivider()
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Copy,
                        label = "Публичный ключ",
                        value = node.publicKey.take(12).uppercase() + "…",
                        showChevron = false,
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("pubkey", node.publicKey))
                        }
                    )
                    OmmeshRowDivider()
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Send,
                        label = "Поделиться контактом",
                        showChevron = false,
                        onClick = {
                            val shareText = "${node.name.ifBlank { "MeshCore node" }}\nKey: ${node.publicKey}"
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, shareText)
                            }
                            runCatching { context.startActivity(Intent.createChooser(intent, "Поделиться контактом")) }
                        }
                    )
                    OmmeshRowDivider()
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Trash,
                        label = "Удалить контакт",
                        danger = true,
                        showChevron = false,
                        onClick = {
                            onRemoveContact(node.publicKey)
                            selectedNode = null
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun MapControlButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean,
    onClick: () -> Unit
) {
    val c = LocalOmmeshColors.current
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) c.accentSubtle else c.elevated.copy(alpha = 0.92f))
            .border(1.dp, if (active) c.accent.copy(alpha = 0.6f) else c.borderStrong, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        OmmeshIcon(icon, tint = if (active) c.accent else c.text, size = 18.dp)
    }
}

@Composable
private fun FilterChipPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val c = LocalOmmeshColors.current
    Box(
        modifier = Modifier
            .height(28.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) c.selected else Color.Transparent)
            .border(1.dp, c.borderStrong, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) c.text else c.textMuted,
            fontSize = 12.sp
        )
    }
}

@Composable
private fun NodeListRow(
    node: ContactRecord,
    selfLat: Double,
    selfLon: Double,
    selfHasPos: Boolean,
    onClick: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val isFav = (node.flags and 1) != 0
    val distStr = remember(node.lat, node.lon, selfLat, selfLon, selfHasPos) {
        if (selfHasPos && hasValidPosition(node.lat, node.lon)) {
            val km = distanceKm(selfLat, selfLon, node.lat, node.lon)
            val dir = bearingCompassRu(selfLat, selfLon, node.lat, node.lon)
            "${formatDistanceRu(km)} $dir"
        } else null
    }
    val routeStr = remember(node.outPathLen) { routeLabelRu(node.outPathLen) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 66.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OmmeshAvatar(
            name = node.name.ifBlank { node.publicKey.take(8) },
            size = 44.dp,
            nodeType = node.type
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = node.name.ifBlank { node.publicKey.take(10) },
                        color = c.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isFav) {
                        OmmeshIcon(OmmeshIcons.StarFilled, tint = c.warning, size = 12.dp)
                    }
                }
                if (node.lastAdvert > 0L) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = formatAgo(node.lastAdvert),
                        color = c.textMuted,
                        fontSize = 11.sp
                    )
                }
            }
            val subtitle = buildAnnotatedString {
                withStyle(SpanStyle(color = c.textMuted)) {
                    append(nodeKindRu(node.type))
                    if (distStr != null) {
                        append(" · ")
                        append(distStr)
                    }
                }
                if (routeStr != null) {
                    withStyle(SpanStyle(color = c.textMuted)) { append(" · ") }
                    withStyle(SpanStyle(color = c.accent)) { append(routeStr) }
                }
            }
            Text(
                text = subtitle,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Tactical dark/light mesh map canvas plotting self beacon + placed nodes as Ommesh diamond markers
 * (matching the visual style of `ref_05_mesh_clean.png`).
 */
@Composable
private fun MeshMapCanvas(
    snapshot: SessionSnapshot,
    nodes: List<ContactRecord>,
    showLinks: Boolean,
    showCoverage: Boolean,
    panX: Float,
    panY: Float,
    zoom: Float,
    onTransform: (Float, Float, Float) -> Unit,
    onSelectNode: (ContactRecord) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val self = snapshot.selfInfo
    val centerLat = if (self != null && hasValidPosition(self.lat, self.lon)) self.lat else 55.00
    val centerLon = if (self != null && hasValidPosition(self.lat, self.lon)) self.lon else 73.37

    val mapBg = if (c.isDark) Color(0xFF161A1E) else Color(0xFFE7ECEF)
    val diamondFill = if (c.isDark) Color(0xFFE6EDF3) else Color(0xFF242529)
    val diamondDot = if (c.isDark) Color(0xFF161A1E) else Color(0xFFFAFAFA)

    val placedNodes = remember(nodes) { nodes.filter { hasValidPosition(it.lat, it.lon) } }
    var tileTick by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    val tilePaint = remember(c.isDark) { dev.cm4ker.meshnet.app.ui.components.OsmTileCache.tilePaint(c.isDark) }

    val currentNodes by rememberUpdatedState(placedNodes)
    val currentPanX by rememberUpdatedState(panX)
    val currentPanY by rememberUpdatedState(panY)
    val currentZoom by rememberUpdatedState(zoom)
    val currentOnSelect by rememberUpdatedState(onSelectNode)

    val labelPaint = remember(c.text) {
        android.graphics.Paint().apply {
            isAntiAlias = true
            color = c.text.toArgb()
            textSize = 32f
            setShadowLayer(4f, 0f, 1f, if (c.isDark) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        }
    }
    val timePaint = remember(c.textMuted) {
        android.graphics.Paint().apply {
            isAntiAlias = true
            color = c.textMuted.toArgb()
            textSize = 28f
            setShadowLayer(4f, 0f, 1f, if (c.isDark) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        }
    }

    val tileSizePx = 256f * density

    Canvas(
        modifier = modifier
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, gestureZoom, _ ->
                    onTransform(pan.x, pan.y, gestureZoom)
                }
            }
            .pointerInput(centerLat, centerLon) {
                detectTapGestures { tapOffset ->
                    val w = size.width.toFloat()
                    val h = size.height.toFloat()
                    val cx = w * 0.48f + currentPanX
                    val cy = h * 0.48f + currentPanY
                    val mapZoom = (10.5 + kotlin.math.ln(currentZoom.toDouble()) / kotlin.math.ln(2.0)).coerceIn(3.0, 17.0)
                    val cTx = dev.cm4ker.meshnet.app.ui.components.OsmTileCache.lonToTileX(centerLon, mapZoom)
                    val cTy = dev.cm4ker.meshnet.app.ui.components.OsmTileCache.latToTileY(centerLat, mapZoom)
                    val hitRadiusSq = 56f * 56f
                    var bestNode: ContactRecord? = null
                    var bestDistSq = hitRadiusSq
                    for (n in currentNodes) {
                        val px = cx + ((dev.cm4ker.meshnet.app.ui.components.OsmTileCache.lonToTileX(n.lon, mapZoom) - cTx) * tileSizePx).toFloat()
                        val py = cy + ((dev.cm4ker.meshnet.app.ui.components.OsmTileCache.latToTileY(n.lat, mapZoom) - cTy) * tileSizePx).toFloat()
                        val dx = tapOffset.x - px
                        val dy = tapOffset.y - py
                        val distSq = dx * dx + dy * dy
                        if (distSq < bestDistSq) {
                            bestDistSq = distSq
                            bestNode = n
                        }
                    }
                    if (bestNode != null) {
                        currentOnSelect(bestNode)
                    }
                }
            }
    ) {
        // Read tileTick to trigger redraw as async OSM tiles finish loading
        @Suppress("UNUSED_VARIABLE")
        val redrawVersion = tileTick

        val w = size.width
        val h = size.height
        val cx = w * 0.48f + panX
        val cy = h * 0.48f + panY
        val mapZoom = (10.5 + kotlin.math.ln(zoom.toDouble()) / kotlin.math.ln(2.0)).coerceIn(3.0, 17.0)
        val tileZ = mapZoom.toInt()
        val scaleFactor = Math.pow(2.0, mapZoom - tileZ).toFloat()
        val tileDrawSize = tileSizePx * scaleFactor

        val cTxAtZ = dev.cm4ker.meshnet.app.ui.components.OsmTileCache.lonToTileX(centerLon, tileZ.toDouble())
        val cTyAtZ = dev.cm4ker.meshnet.app.ui.components.OsmTileCache.latToTileY(centerLat, tileZ.toDouble())
        val cTx = dev.cm4ker.meshnet.app.ui.components.OsmTileCache.lonToTileX(centerLon, mapZoom)
        val cTy = dev.cm4ker.meshnet.app.ui.components.OsmTileCache.latToTileY(centerLat, mapZoom)

        fun project(lat: Double, lon: Double): Offset {
            val dx = ((dev.cm4ker.meshnet.app.ui.components.OsmTileCache.lonToTileX(lon, mapZoom) - cTx) * tileSizePx).toFloat()
            val dy = ((dev.cm4ker.meshnet.app.ui.components.OsmTileCache.latToTileY(lat, mapZoom) - cTy) * tileSizePx).toFloat()
            return Offset(cx + dx, cy + dy)
        }

        drawRect(mapBg)

        // Draw real OpenStreetMap raster tiles (cached on disk for offline field use)
        val minTx = dev.cm4ker.meshnet.app.ui.components.OsmTileCache.tileIndex(cTxAtZ - cx / tileDrawSize) - 1
        val maxTx = dev.cm4ker.meshnet.app.ui.components.OsmTileCache.tileIndex(cTxAtZ + (w - cx) / tileDrawSize) + 1
        val minTy = dev.cm4ker.meshnet.app.ui.components.OsmTileCache.tileIndex(cTyAtZ - cy / tileDrawSize) - 1
        val maxTy = dev.cm4ker.meshnet.app.ui.components.OsmTileCache.tileIndex(cTyAtZ + (h - cy) / tileDrawSize) + 1

        val nativeCanvas = drawContext.canvas.nativeCanvas
        for (ty in minTy..maxTy) {
            for (tx in minTx..maxTx) {
                val bmp = dev.cm4ker.meshnet.app.ui.components.OsmTileCache.getOrFetch(context, tileZ, tx, ty) {
                    tileTick += 1
                }
                if (bmp != null) {
                    val left = cx + ((tx - cTxAtZ) * tileDrawSize).toFloat()
                    val top = cy + ((ty - cTyAtZ) * tileDrawSize).toFloat()
                    val dst = android.graphics.RectF(left, top, left + tileDrawSize + 1f, top + tileDrawSize + 1f)
                    nativeCanvas.drawBitmap(bmp, null, dst, tilePaint)
                }
            }
        }

        // Radio coverage rings (repeaters + self) when Coverage layer is active
        if (showCoverage) {
            val kmPerTile = 40075.016686 * cos(Math.toRadians(centerLat)) / Math.pow(2.0, mapZoom)
            val pxPerKm = (tileSizePx / kmPerTile).toFloat()
            val selfRadiusPx = (3.5f * pxPerKm).coerceIn(40f, 600f)
            drawCircle(c.accent.copy(alpha = 0.09f), radius = selfRadiusPx, center = Offset(cx, cy))
            drawCircle(c.accent.copy(alpha = 0.32f), radius = selfRadiusPx, center = Offset(cx, cy), style = Stroke(width = 2f))
            for (n in placedNodes) {
                if (n.type == 2 || n.type == 3) {
                    val p = project(n.lat, n.lon)
                    val repRadiusPx = (6.0f * pxPerKm).coerceIn(55f, 900f)
                    drawCircle(c.success.copy(alpha = 0.08f), radius = repRadiusPx, center = p)
                    drawCircle(c.success.copy(alpha = 0.30f), radius = repRadiusPx, center = p, style = Stroke(width = 2f))
                }
            }
        }

        // Radio links from self to nodes
        if (showLinks) {
            for (n in placedNodes) {
                val p = project(n.lat, n.lon)
                drawLine(
                    color = c.accent.copy(alpha = 0.28f),
                    start = Offset(cx, cy),
                    end = p,
                    strokeWidth = 2f
                )
            }
        }

        // Self radio beacon (matches ref_05_mesh_clean.png center purple/accent halo)
        drawCircle(c.accent.copy(alpha = 0.24f), radius = 52f, center = Offset(cx, cy))
        drawCircle(c.accent.copy(alpha = 0.72f), radius = 32f, center = Offset(cx, cy))
        drawCircle(c.bg, radius = 14f, center = Offset(cx, cy))
        drawCircle(c.text, radius = 14f, center = Offset(cx, cy), style = Stroke(width = 4f))

        val selfName = self?.name?.ifBlank { "Радио" } ?: "Радио"
        nativeCanvas.drawText(selfName, cx + 22f, cy + 10f, labelPaint)

        // Placed node diamond markers
        for (n in placedNodes) {
            val p = project(n.lat, n.lon)
            val r = 18f
            val diamond = Path().apply {
                moveTo(p.x, p.y - r)
                lineTo(p.x + r, p.y)
                lineTo(p.x, p.y + r)
                lineTo(p.x - r, p.y)
                close()
            }
            drawPath(diamond, color = diamondFill)
            drawCircle(diamondDot, radius = 4.5f, center = p)

            val nameStr = n.name.ifBlank { n.publicKey.take(6) }
            val agoStr = if (n.lastAdvert > 0) " · ${formatAgo(n.lastAdvert)}" else ""
            val nameW = labelPaint.measureText(nameStr)
            val agoW = if (agoStr.isNotEmpty()) timePaint.measureText(agoStr) else 0f
            val totalW = nameW + agoW
            val rightSafeLimit = w - 180f
            val textX = if (p.x + r + 10f + totalW > rightSafeLimit) {
                (p.x - r - 10f - totalW).coerceAtLeast(16f)
            } else {
                p.x + r + 10f
            }
            nativeCanvas.drawText(nameStr, textX, p.y + 10f, labelPaint)
            if (agoStr.isNotEmpty()) {
                nativeCanvas.drawText(agoStr, textX + nameW, p.y + 10f, timePaint)
            }
        }
    }
}
