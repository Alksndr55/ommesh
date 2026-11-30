package dev.cm4ker.meshnet.app.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.location.CommunityCell
import dev.cm4ker.meshnet.app.location.CommunityCoverage
import dev.cm4ker.meshnet.app.location.CommunityCoverageStore
import dev.cm4ker.meshnet.app.location.CoverageTone
import dev.cm4ker.meshnet.app.location.LatLon
import dev.cm4ker.meshnet.app.location.PhoneLocationStore
import dev.cm4ker.meshnet.app.location.PlaceFormat
import dev.cm4ker.meshnet.app.location.locateErrorMessageRu
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.routing.EMPTY_OVERLAY
import dev.cm4ker.meshnet.app.routing.HandleKind
import dev.cm4ker.meshnet.app.routing.LineMark
import dev.cm4ker.meshnet.app.routing.LineTone
import dev.cm4ker.meshnet.app.routing.MapHandle
import dev.cm4ker.meshnet.app.routing.MapOverlay
import dev.cm4ker.meshnet.app.routing.MeasuredLeg
import dev.cm4ker.meshnet.app.routing.MeshRoutingTool
import dev.cm4ker.meshnet.app.routing.OverlayLine
import dev.cm4ker.meshnet.app.routing.RoutingEngine
import dev.cm4ker.meshnet.app.routing.contactRoute
import dev.cm4ker.meshnet.app.routing.relayOf
import dev.cm4ker.meshnet.app.routing.routeWordsRu
import dev.cm4ker.meshnet.app.ui.components.CoverageCellPanel
import dev.cm4ker.meshnet.app.ui.components.LosEnd
import dev.cm4ker.meshnet.app.ui.components.MapCameraState
import dev.cm4ker.meshnet.app.ui.components.NeighboursSheetPanel
import dev.cm4ker.meshnet.app.ui.components.OmmeshAvatar
import dev.cm4ker.meshnet.app.ui.components.RouteSheetPanel
import dev.cm4ker.meshnet.app.ui.components.SpanSheetPanel
import dev.cm4ker.meshnet.app.ui.components.WhoHearsPanel
import dev.cm4ker.meshnet.app.ui.components.mapGestures
import dev.cm4ker.meshnet.app.ui.components.rememberMapCameraState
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
import dev.cm4ker.meshnet.app.ui.components.OmmeshSwitch
import dev.cm4ker.meshnet.app.ui.components.OsmTileCache
import dev.cm4ker.meshnet.app.ui.components.bearingCompassRu
import dev.cm4ker.meshnet.app.ui.components.distanceKm
import dev.cm4ker.meshnet.app.ui.components.formatAgo
import dev.cm4ker.meshnet.app.ui.components.formatDistanceRu
import dev.cm4ker.meshnet.app.ui.components.hasValidPosition
import dev.cm4ker.meshnet.app.ui.components.nodeKindRu
import dev.cm4ker.meshnet.app.ui.components.pluralRu
import dev.cm4ker.meshnet.app.ui.components.routeLabelRu
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sinh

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

private val SILENT_DAY_OPTIONS = listOf(
    null to "Не скрывать",
    7 to "7 дней",
    14 to "14 дней",
    30 to "30 дней"
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun NodesScreen(
    snapshot: SessionSnapshot,
    routingEngine: RoutingEngine? = null,
    selectedProfileKey: String? = null,
    onSelectProfile: ((String?) -> Unit)? = null,
    mutedIds: Set<String> = emptySet(),
    onToggleMute: (String) -> Unit = {},
    onSendLogin: (String, String) -> Unit = { _, _ -> },
    onSendCli: (String, String) -> Unit = { _, _ -> },
    onOpenConsole: (String) -> Unit = {},
    onOpenConversation: (String) -> Unit,
    onOpenProfile: ((String) -> Unit)? = null,
    onResetContactPath: (String) -> Unit = {},
    onRemoveContact: (String) -> Unit = {},
    onSetPosition: (Double, Double) -> Unit = { _, _ -> },
    onSendAdvert: (Boolean) -> Unit = {}
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val mapPrefs = remember(context) { context.getSharedPreferences("ommesh_map_prefs", Context.MODE_PRIVATE) }

    var query by rememberSaveable { mutableStateOf("") }
    var kindFilter by rememberSaveable { mutableStateOf(NodeKindFilter.ALL) }
    var sortOrder by rememberSaveable { mutableStateOf(NodeSortOrder.RECENT) }
    var pinnedFirst by rememberSaveable { mutableStateOf(true) }
    var silentDays by rememberSaveable { mutableStateOf<Int?>(null) }
    var filterOpen by remember { mutableStateOf(false) }
    var directOnly by rememberSaveable { mutableStateOf(false) }
    var grouping by remember { mutableStateOf(mapPrefs.getBoolean("grouping_on", true)) }
    var showLinks by rememberSaveable { mutableStateOf(true) }
    var selectedNode by remember { mutableStateOf<ContactRecord?>(null) }
    var internalProfileKey by remember { mutableStateOf<String?>(null) }
    val activeProfileKey = if (onSelectProfile != null) selectedProfileKey else internalProfileKey
    val setActiveProfileKey: (String?) -> Unit = { key ->
        if (onSelectProfile != null) onSelectProfile(key) else internalProfileKey = key
    }
    val activeProfileContact = remember(activeProfileKey, snapshot.contacts) {
        activeProfileKey?.let { key ->
            snapshot.contacts.find { it.publicKey.equals(key, ignoreCase = true) }
        }
    }
    var groupNodes by remember { mutableStateOf<List<ContactRecord>?>(null) }
    var pickedCoverageCellId by remember { mutableStateOf<String?>(null) }
    var whoHearsOpen by remember { mutableStateOf(false) }
    var hearsListening by remember { mutableStateOf(false) }
    var hearsProgress by remember { mutableFloatStateOf(0f) }
    var hearsLastAtMs by remember { mutableStateOf<Long?>(null) }
    var locating by remember { mutableStateOf(false) }
    var spotMenu by remember { mutableStateOf<LatLon?>(null) }
    var picking by remember { mutableStateOf(false) }
    var pickedKeys by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmBatchDelete by remember { mutableStateOf(false) }
    var toastMsg by remember { mutableStateOf<String?>(null) }
    var overlayLosPair by remember { mutableStateOf<Triple<LosEnd, LosEnd, MeasuredLeg?>?>(null) }

    val routingState = routingEngine?.state?.collectAsState()?.value
    val activeRoutingTool = routingState?.activeTool
    val activeOverlay = remember(snapshot.contacts, snapshot.selfInfo, snapshot.nodeNeighbours, routingState, activeProfileContact?.publicKey) {
        if (routingEngine != null && routingState != null) {
            routingEngine.computeOverlay(activeProfileContact?.publicKey)
        } else {
            EMPTY_OVERLAY
        }
    }

    val coverageLayer by CommunityCoverageStore.state.collectAsState()
    LaunchedEffect(Unit) {
        CommunityCoverageStore.hydrateIfOn(context)
    }
    LaunchedEffect(coverageLayer.on) {
        if (!coverageLayer.on) pickedCoverageCellId = null
    }

    val self = snapshot.selfInfo
    val selfHasPos = self != null && hasValidPosition(self.lat, self.lon)
    val baseLat = if (selfHasPos) self!!.lat else 55.00
    val baseLon = if (selfHasPos) self!!.lon else 73.37

    // Draw-phase-only geographic camera (0 recompositions during pan/pinch/fling/flyTo!)
    val camera = rememberMapCameraState(baseLat, baseLon, 10.5)
    var camInitialized by remember { mutableStateOf(false) }
    var showPhoneDot by remember { mutableStateOf(false) }

    val phoneState by PhoneLocationStore.state.collectAsState()
    var surveyOpen by remember { mutableStateOf(false) }
    remember(context) { dev.cm4ker.meshnet.app.location.SurveyStore.ensureLoaded(context) }
    val surveyState by dev.cm4ker.meshnet.app.location.SurveyStore.state.collectAsState()

    androidx.compose.runtime.DisposableEffect(surveyState.running) {
        if (surveyState.running) {
            val stopWatch = PhoneLocationStore.startWatch(context)
            onDispose { stopWatch() }
        } else {
            onDispose {}
        }
    }
    LaunchedEffect(surveyState.running, phoneState.fix) {
        val fix = phoneState.fix ?: return@LaunchedEffect
        if (!surveyState.running || snapshot.status != SessionStatus.READY) return@LaunchedEffect
        if (fix.accuracy <= dev.cm4ker.meshnet.app.location.SurveyStore.FIX_M) {
            val direct = snapshot.contacts.filter { it.outPathLen == 0 }
            val recorded = dev.cm4ker.meshnet.app.location.SurveyStore.recordPoint(
                context, fix.lat, fix.lon, fix.accuracy, direct, force = false
            )
            if (recorded) onSendAdvert(false)
        }
    }

    val listState = rememberLazyListState()

    // Smooth GPU-translated 3-detent Pull-Sheet (peek / half / full)
    val sheetFracAnim = remember { Animatable(0.46f) }
    // Separate Pull-Sheet for Node Profile (`PULL_HALF = 0.56f`, `full = 0.92f` matching PullSheet.tsx)
    val profileSheetFracAnim = remember { Animatable(0f) }
    val profileScrollState = rememberScrollState()

    LaunchedEffect(activeRoutingTool) {
        if (activeRoutingTool != null) {
            pickedCoverageCellId = null
            groupNodes = null
            whoHearsOpen = false
            surveyOpen = false
            if (sheetFracAnim.value < 0.44f) {
                sheetFracAnim.animateTo(0.50f, tween(210))
            }
        }
    }

    LaunchedEffect(toastMsg) {
        if (toastMsg != null) {
            delay(2_200)
            toastMsg = null
        }
    }

    val filterChanged = kindFilter != NodeKindFilter.ALL ||
        sortOrder != NodeSortOrder.RECENT ||
        !pinnedFirst ||
        silentDays != null ||
        directOnly

    val nowSec = System.currentTimeMillis() / 1000L
    val filteredNodes = remember(snapshot.contacts, query, kindFilter, sortOrder, pinnedFirst, silentDays, directOnly, self) {
        val q = query.trim().lowercase()
        val cutoffSec = silentDays?.let { nowSec - it * 86_400L }
        val base = snapshot.contacts.filter { node ->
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
            val matchesSilent = q.isNotEmpty() || cutoffSec == null || node.lastAdvert == 0L || node.lastAdvert >= cutoffSec
            matchesQuery && matchesKind && matchesDirect && matchesSilent
        }
        val comparator = when (sortOrder) {
            NodeSortOrder.RECENT -> compareByDescending<ContactRecord> { it.lastAdvert }
                .thenBy { it.name.lowercase() }
            NodeSortOrder.NEAR -> compareBy<ContactRecord> { node ->
                if (selfHasPos && hasValidPosition(node.lat, node.lon)) {
                    distanceKm(self!!.lat, self.lon, node.lat, node.lon)
                } else Double.MAX_VALUE
            }
            NodeSortOrder.NAME -> compareBy<ContactRecord> { it.name.lowercase() }
        }
        if (pinnedFirst) {
            base.sortedWith(compareByDescending<ContactRecord> { (it.flags and 1) != 0 }.then(comparator))
        } else {
            base.sortedWith(comparator)
        }
    }

    fun settleSheet(velocityYPxPerSec: Float = 0f) {
        val cur = sheetFracAnim.value
        val detents = listOf(0.14f, 0.46f, 0.92f)
        val target = when {
            velocityYPxPerSec < -550f -> detents.firstOrNull { it > cur + 0.03f } ?: 0.92f
            velocityYPxPerSec > 550f -> detents.lastOrNull { it < cur - 0.03f } ?: 0.14f
            else -> detents.minBy { abs(it - cur) }
        }
        scope.launch { sheetFracAnim.animateTo(target, tween(210)) }
    }

    fun dismissProfileSheet() {
        scope.launch {
            profileSheetFracAnim.animateTo(0f, tween(200, easing = FastOutSlowInEasing))
            setActiveProfileKey(null)
        }
    }

    fun settleProfileSheet(velocityYPxPerSec: Float = 0f) {
        val cur = profileSheetFracAnim.value
        val half = 0.56f
        val full = 0.92f
        val target = when {
            velocityYPxPerSec < -550f -> if (cur < half - 0.02f) half else full
            velocityYPxPerSec > 550f -> if (cur > half + 0.02f) half else 0f
            cur < half - 0.14f -> 0f
            abs(cur - half) <= abs(cur - full) -> half
            else -> full
        }
        if (target <= 0.01f) {
            dismissProfileSheet()
        } else {
            scope.launch { profileSheetFracAnim.animateTo(target, tween(210, easing = FastOutSlowInEasing)) }
        }
    }

    fun locatePhone(viewW: Float, viewH: Float) {
        if (locating) return
        locating = true
        val coverFrac = if (activeProfileContact != null) profileSheetFracAnim.value else sheetFracAnim.value
        scope.launch {
            val res = PhoneLocationStore.locateOnce(context)
            locating = false
            res.onSuccess { fix ->
                showPhoneDot = true
                val visibleCenterY = max(140f, (1f - coverFrac) * viewH) / 2f
                camera.easeTo(fix.lat, fix.lon, max(14.0, camera.zoom), viewW, viewH, density.density, scope, viewW / 2f, visibleCenterY)
            }.onFailure {
                toastMsg = locateErrorMessageRu(PhoneLocationStore.state.value.problem)
                if (selfHasPos) {
                    val visibleCenterY = max(140f, (1f - coverFrac) * viewH) / 2f
                    camera.easeTo(self!!.lat, self.lon, max(13.0, camera.zoom), viewW, viewH, density.density, scope, viewW / 2f, visibleCenterY)
                }
            }
        }
    }

    var pendingLocateSize by remember { mutableStateOf(1080f to 1600f) }
    val locPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) {
            locatePhone(pendingLocateSize.first.coerceAtLeast(400f), pendingLocateSize.second.coerceAtLeast(800f))
        } else {
            toastMsg = "Нет доступа к местоположению."
        }
    }

    fun fitAllNodes(viewW: Float, viewH: Float) {
        val pts = buildList {
            if (selfHasPos) add(LatLon(self!!.lat, self.lon))
            filteredNodes.filter { hasValidPosition(it.lat, it.lon) }.forEach { add(LatLon(it.lat, it.lon)) }
        }
        val coverFrac = if (activeProfileContact != null) profileSheetFracAnim.value else sheetFracAnim.value
        camera.fitPoints(pts, baseLat, baseLon, viewW, viewH, density.density, coverFrac, scope)
    }

    fun startWhoHearsAsk() {
        if (hearsListening || snapshot.status != SessionStatus.READY) return
        onSendAdvert(false)
        hearsListening = true
        hearsProgress = 0f
        hearsLastAtMs = System.currentTimeMillis()
        scope.launch {
            val totalMs = 8_000L
            val stepMs = 100L
            var elapsed = 0L
            while (elapsed < totalMs && hearsListening) {
                delay(stepMs)
                elapsed += stepMs
                hearsProgress = (elapsed.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
            }
            hearsListening = false
            hearsProgress = 0f
        }
    }

    // Back button steps: close active routing tool -> dismiss profile sheet -> exit picking -> close map tool/group -> fold full sheet to half
    BackHandler(enabled = activeRoutingTool != null || activeProfileContact != null || picking || groupNodes != null || pickedCoverageCellId != null || whoHearsOpen || sheetFracAnim.value > 0.75f) {
        when {
            activeRoutingTool != null -> {
                if (activeRoutingTool is MeshRoutingTool.Route && activeRoutingTool.draft != null) {
                    routingEngine?.cancelRouteEdit()
                } else {
                    routingEngine?.closeTool()
                }
            }
            activeProfileContact != null -> dismissProfileSheet()
            picking -> {
                picking = false
                pickedKeys = emptySet()
            }
            pickedCoverageCellId != null -> pickedCoverageCellId = null
            whoHearsOpen -> whoHearsOpen = false
            groupNodes != null -> groupNodes = null
            else -> scope.launch { sheetFracAnim.animateTo(0.46f, tween(210)) }
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(if (c.isDark) Color(0xFF14181C) else Color(0xFFE7ECEF))
    ) {
        val totalHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
        val totalWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val fullSheetH = maxHeight * 0.92f
        val fullSheetHPx = totalHeightPx * 0.92f
        val peekFrac = 0.14f
        val fullFrac = 0.92f

        // Center initial view on radio in the visible top half above the half-open list sheet (once measured)
        LaunchedEffect(totalWidthPx, totalHeightPx) {
            if (!camInitialized && totalHeightPx > 100f) {
                camInitialized = true
                val visibleCenterY = max(140f, (1f - sheetFracAnim.value) * totalHeightPx) / 2f
                camera.snapPointTo(baseLat, baseLon, camera.zoom, totalWidthPx, totalHeightPx, density.density, totalWidthPx / 2f, visibleCenterY)
            }
        }

        // When a node profile is opened or swapped: slide Profile PullSheet to half (placed) or full (unplaced),
        // scroll to top, and smoothly ease the map camera so the selected node sits centered in the visible top 44%!
        LaunchedEffect(activeProfileContact?.publicKey) {
            val contact = activeProfileContact
            if (contact != null) {
                profileScrollState.scrollTo(0)
                val placed = hasValidPosition(contact.lat, contact.lon)
                val targetDetent = if (placed) 0.56f else 0.92f
                if (placed) {
                    val visibleCenterY = max(120f, (1f - 0.56f) * totalHeightPx) / 2f
                    camera.easeTo(contact.lat, contact.lon, max(camera.zoom, 12.2), totalWidthPx, totalHeightPx, density.density, scope, totalWidthPx / 2f, visibleCenterY)
                }
                profileSheetFracAnim.animateTo(targetDetent, tween(230, easing = FastOutSlowInEasing))
            } else {
                profileSheetFracAnim.snapTo(0f)
            }
        }

        // NestedScrollConnection: dragging the list pulls the sheet up from peek/half,
        // and pulls it down from full when scrolled to the top!
        val sheetNestedScroll = remember(totalHeightPx) {
            object : NestedScrollConnection {
                override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                    val dy = available.y
                    val cur = sheetFracAnim.value
                    // Pulling UP while sheet is below full -> expand sheet instead of scrolling list
                    if (dy < 0f && cur < fullFrac - 0.005f) {
                        val deltaFrac = -dy / totalHeightPx
                        val next = (cur + deltaFrac).coerceIn(peekFrac, fullFrac)
                        scope.launch { sheetFracAnim.snapTo(next) }
                        return Offset(0f, dy)
                    }
                    // Pulling DOWN while sheet is below full -> collapse sheet
                    if (dy > 0f && cur < fullFrac - 0.005f) {
                        val deltaFrac = -dy / totalHeightPx
                        val next = (cur + deltaFrac).coerceIn(peekFrac, fullFrac)
                        scope.launch { sheetFracAnim.snapTo(next) }
                        return Offset(0f, dy)
                    }
                    return Offset.Zero
                }

                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    // At top of list in full detent, pulling DOWN collapses sheet!
                    if (available.y > 0f) {
                        val cur = sheetFracAnim.value
                        val deltaFrac = -available.y / totalHeightPx
                        val next = (cur + deltaFrac).coerceIn(peekFrac, fullFrac)
                        scope.launch { sheetFracAnim.snapTo(next) }
                        return Offset(0f, available.y)
                    }
                    return Offset.Zero
                }

                override suspend fun onPreFling(available: Velocity): Velocity {
                    val cur = sheetFracAnim.value
                    if (cur < fullFrac - 0.01f) {
                        settleSheet(available.y)
                        return available
                    }
                    return Velocity.Zero
                }

                override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                    val cur = sheetFracAnim.value
                    if (cur < fullFrac - 0.01f && cur > peekFrac + 0.01f) {
                        settleSheet(available.y)
                    }
                    return Velocity.Zero
                }
            }
        }

        // Full-bleed Mesh Map Canvas behind the GPU-translated sheets (strictly clipped, 0 recompositions on pan/pinch/fling!)
        Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
            MeshMapCanvas(
                snapshot = snapshot,
                nodes = filteredNodes,
                selectedNodeKey = when (activeRoutingTool) {
                    is MeshRoutingTool.Route -> activeRoutingTool.key
                    is MeshRoutingTool.Span -> activeRoutingTool.to ?: activeRoutingTool.from
                    is MeshRoutingTool.Neighbours -> activeRoutingTool.link ?: activeRoutingTool.key
                    null -> activeProfileContact?.publicKey
                },
                overlay = activeOverlay,
                showLinks = (showLinks || whoHearsOpen) && activeOverlay.lines.isEmpty(),
                highlightDirect = whoHearsOpen,
                communityCoverage = if (coverageLayer.on) coverageLayer.data else null,
                pickedCoverageCellId = pickedCoverageCellId,
                grouping = grouping && activeRoutingTool == null,
                phoneFix = if (showPhoneDot) phoneState.fix?.let { LatLon(it.lat, it.lon) } else null,
                camera = camera,
                scope = scope,
                onTapEmpty = {
                    when {
                        activeRoutingTool != null -> {}
                        activeProfileContact != null -> dismissProfileSheet()
                        pickedCoverageCellId != null -> pickedCoverageCellId = null
                        groupNodes != null -> groupNodes = null
                    }
                },
                onSelectNode = { node ->
                    val tool = activeRoutingTool
                    when {
                        tool is MeshRoutingTool.Route && tool.draft != null && routingEngine != null -> {
                            val nk = node.publicKey.lowercase()
                            if (nk == tool.key) {
                                toastMsg = "Это конечная точка маршрута"
                            } else if (node.type != 2) {
                                toastMsg = "Сообщения передают дальше только репитеры."
                            } else {
                                val resolvedDraft = tool.draft.map { h ->
                                    snapshot.contacts.find { it.publicKey.equals(h, ignoreCase = true) }?.publicKey?.lowercase()
                                        ?: relayOf(h, snapshot.contacts, tool.key)?.publicKey?.lowercase()
                                        ?: h.lowercase()
                                }
                                val next = if (nk in resolvedDraft) {
                                    resolvedDraft.filter { it != nk }
                                } else {
                                    resolvedDraft + nk
                                }
                                routingEngine.editRoute(tool.key, next)
                            }
                        }
                        tool is MeshRoutingTool.Span && routingEngine != null -> {
                            val nk = node.publicKey.lowercase()
                            if (node.type != 2) {
                                toastMsg = "Выберите репитер: трассировку передают дальше только они."
                            } else if (nk != tool.from) {
                                routingEngine.openSpan(tool.from, nk)
                            }
                        }
                        tool is MeshRoutingTool.Neighbours && routingEngine != null -> {
                            val nk = node.publicKey.lowercase()
                            if (nk != tool.key) {
                                routingEngine.setNeighbourLink(nk)
                            }
                        }
                        else -> {
                            groupNodes = null
                            pickedCoverageCellId = null
                            whoHearsOpen = false
                            setActiveProfileKey(node.publicKey)
                        }
                    }
                },
                onSelectOverlayLine = { line ->
                    val tool = activeRoutingTool
                    if (tool is MeshRoutingTool.Neighbours && line.neighbourKey != null && routingEngine != null) {
                        routingEngine.setNeighbourLink(line.neighbourKey)
                    } else if (line.tappable) {
                        overlayLosPair = Triple(line.from, line.to, line.measured)
                    }
                },
                onDropHandle = { handle, targetRepeater ->
                    val engine = routingEngine ?: return@MeshMapCanvas
                    val routeKey = when (val t = activeRoutingTool) {
                        is MeshRoutingTool.Route -> t.key
                        else -> activeProfileContact?.publicKey?.lowercase()
                    } ?: return@MeshMapCanvas
                    val baseRelays = handle.relays.map { h ->
                        snapshot.contacts.find { it.publicKey.equals(h, ignoreCase = true) }?.publicKey?.lowercase()
                            ?: relayOf(h, snapshot.contacts, routeKey)?.publicKey?.lowercase()
                            ?: h.lowercase()
                    }.toMutableList()
                    if (targetRepeater != null) {
                        val rk = targetRepeater.publicKey.lowercase()
                        if (rk == routeKey) return@MeshMapCanvas
                        if (targetRepeater.type != 2) {
                            toastMsg = "Сообщения передают дальше только репитеры."
                            return@MeshMapCanvas
                        }
                        if (handle.kind == HandleKind.HOP) {
                            if (handle.index in baseRelays.indices) {
                                baseRelays.removeAll { it == rk && it != baseRelays[handle.index] }
                                val idx = handle.index.coerceIn(0, baseRelays.lastIndex)
                                baseRelays[idx] = rk
                            }
                        } else {
                            if (rk !in baseRelays) {
                                baseRelays.add(handle.index.coerceIn(0, baseRelays.size), rk)
                            }
                        }
                        setActiveProfileKey(null)
                        engine.editRoute(routeKey, baseRelays)
                    } else if (handle.kind == HandleKind.HOP && handle.index in baseRelays.indices) {
                        // Dragging a hop handle off onto empty space removes it from the route!
                        baseRelays.removeAt(handle.index)
                        setActiveProfileKey(null)
                        engine.editRoute(routeKey, baseRelays)
                    }
                },
                onSelectGroup = { members ->
                    // Exact web MapView.tsx:43 SAME_SPOT_M = 25m: zoom in if spread > 25m, else show "В одном месте"
                    val placedMembers = members.filter { hasValidPosition(it.lat, it.lon) }
                    val spreadM = if (placedMembers.size >= 2) {
                        var maxKm = 0.0
                        for (i in placedMembers.indices) {
                            for (j in i + 1 until placedMembers.size) {
                                val d = distanceKm(placedMembers[i].lat, placedMembers[i].lon, placedMembers[j].lat, placedMembers[j].lon)
                                if (d > maxKm) maxKm = d
                            }
                        }
                        maxKm * 1000.0
                    } else 0.0
                    if (spreadM > 25.0 && camera.zoom < 17.5) {
                        val coverFrac = if (activeProfileContact != null) profileSheetFracAnim.value else sheetFracAnim.value
                        camera.fitPoints(
                            pts = placedMembers.map { LatLon(it.lat, it.lon) },
                            fallbackLat = baseLat,
                            fallbackLon = baseLon,
                            viewW = totalWidthPx,
                            viewH = totalHeightPx,
                            density = density.density,
                            coverBottomFrac = coverFrac,
                            scope = scope,
                            minZoom = max(camera.zoom + 1.5, 11.5),
                            maxZoom = 17.5
                        )
                    } else {
                        if (activeProfileContact != null) setActiveProfileKey(null)
                        pickedCoverageCellId = null
                        whoHearsOpen = false
                        groupNodes = members
                        scope.launch { sheetFracAnim.animateTo(0.46f, tween(210)) }
                    }
                },
                onSelectCoverageCell = { cell ->
                    if (activeProfileContact != null) setActiveProfileKey(null)
                    groupNodes = null
                    whoHearsOpen = false
                    pickedCoverageCellId = cell.id
                    scope.launch { sheetFracAnim.animateTo(0.50f, tween(210)) }
                },
                onLongPressMap = { pt ->
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    spotMenu = pt
                },
                modifier = Modifier.fillMaxSize().clipToBounds()
            )

            // OSM attribution (top-left)
            Text(
                text = "© участники OpenStreetMap",
                color = c.textMuted.copy(alpha = 0.8f),
                fontSize = 10.sp,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(start = 8.dp, top = 6.dp)
            )

            // Floating "Поставить радио сюда" pill when phone fix is shown and far from radio (> 50m)
            val pFix = if (showPhoneDot) phoneState.fix else null
            val showPutHere = pFix != null && (!selfHasPos || distanceKm(pFix.lat, pFix.lon, self!!.lat, self.lon) * 1000.0 > 50.0)
            if (showPutHere && pFix != null) {
                Surface(
                    color = c.elevated.copy(alpha = 0.95f),
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, c.borderStrong),
                    shadowElevation = 4.dp,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(top = 10.dp)
                        .clickable {
                            onSetPosition(pFix.lat, pFix.lon)
                            toastMsg = "Радио перемещено сюда"
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OmmeshIcon(OmmeshIcons.Location, tint = c.accent, size = 15.dp)
                        Text("Поставить радио сюда", color = c.text, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }

            // Top-right floating map controls (1-to-1 with MapView.tsx:1493-1534)
            Column(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 8.dp, end = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 1. Group / Ungroup markers (GroupIcon)
                MapControlButton(
                    icon = OmmeshIcons.Group,
                    active = grouping,
                    onClick = {
                        grouping = !grouping
                        mapPrefs.edit().putBoolean("grouping_on", grouping).apply()
                    }
                )
                // 2. Community coverage honeycomb layer (CoverageIcon — nw.ommesh.ru/api/coverage)
                MapControlButton(
                    icon = OmmeshIcons.Coverage,
                    active = coverageLayer.on,
                    loading = coverageLayer.loading,
                    onClick = {
                        scope.launch {
                            val msg = CommunityCoverageStore.toggle(context)
                            if (msg != null) toastMsg = msg
                        }
                    }
                )
                // 3. Who hears me (WavesIcon — opens/closes WhoHearsPanel)
                MapControlButton(
                    icon = OmmeshIcons.Waves,
                    active = whoHearsOpen,
                    onClick = {
                        if (whoHearsOpen) {
                            whoHearsOpen = false
                        } else {
                            pickedCoverageCellId = null
                            groupNodes = null
                            whoHearsOpen = true
                            scope.launch { sheetFracAnim.animateTo(0.46f, tween(210)) }
                        }
                    }
                )
                // 4. Fit all nodes in visible area above sheet (FitIcon)
                MapControlButton(
                    icon = OmmeshIcons.Fit,
                    active = false,
                    onClick = { fitAllNodes(totalWidthPx, totalHeightPx) }
                )
                // 5. Where am I (LocateIcon — phone GPS or fallback to radio)
                MapControlButton(
                    icon = OmmeshIcons.Locate,
                    active = showPhoneDot,
                    loading = locating,
                    onClick = {
                        if (PhoneLocationStore.hasPermission(context)) {
                            locatePhone(totalWidthPx, totalHeightPx)
                        } else {
                            pendingLocateSize = totalWidthPx to totalHeightPx
                            locPermLauncher.launch(
                                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                            )
                        }
                    }
                )
            }
        }

        // Bottom: GPU-translated 3-detent Pull-Sheet (slides down out of sight while Node Profile PullSheet is open!)
        val listHiddenForProfile = activeProfileContact != null && activeRoutingTool == null
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(fullSheetH)
                .align(Alignment.BottomCenter)
                .graphicsLayer {
                    val visPx = if (listHiddenForProfile) 0f else sheetFracAnim.value * totalHeightPx
                    translationY = if (listHiddenForProfile) fullSheetHPx + 48f else (fullSheetHPx - visPx).coerceAtLeast(0f)
                }
                .shadow(12.dp, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                .background(c.bg)
        ) {
            // Entire sheet header (grab handle + search/pick bar) is draggable!
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(totalHeightPx) {
                        var lastDy = 0f
                        detectVerticalDragGestures(
                            onVerticalDrag = { _, dragAmount ->
                                lastDy = dragAmount
                                val deltaFrac = -dragAmount / totalHeightPx
                                scope.launch {
                                    sheetFracAnim.snapTo((sheetFracAnim.value + deltaFrac).coerceIn(peekFrac, fullFrac))
                                }
                            },
                            onDragEnd = {
                                settleSheet(lastDy * 60f)
                            }
                        )
                    }
            ) {
                // Grab handle pill (tap steps peek -> half -> full -> half)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            val next = when {
                                sheetFracAnim.value < 0.30f -> 0.46f
                                sheetFracAnim.value < 0.72f -> 0.92f
                                else -> 0.46f
                            }
                            scope.launch { sheetFracAnim.animateTo(next, tween(210)) }
                        }
                        .padding(top = 10.dp, bottom = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 36.dp, height = 4.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(c.borderStrong)
                    )
                }

                if (picking) {
                    // Multi-select header (`MeshPickHead` in Mesh.tsx)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OmmeshIconButton(onClick = {
                            picking = false
                            pickedKeys = emptySet()
                        }) {
                            OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                        }
                        Text(
                            text = "${pickedKeys.size} выбрано",
                            color = c.text,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        val allPicked = filteredNodes.isNotEmpty() && pickedKeys.size >= filteredNodes.size
                        Text(
                            text = if (allPicked) "Снять все" else "Выбрать все",
                            color = c.accent,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    pickedKeys = if (allPicked) emptySet() else filteredNodes.map { it.publicKey }.toSet()
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }
                } else if (activeRoutingTool != null || pickedCoverageCellId != null || whoHearsOpen || surveyOpen) {
                    // Tool panels render their own header inside the sheet body
                } else if (groupNodes != null) {
                    val members = groupNodes!!
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 8.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "В одном месте · ${members.size}",
                            color = c.text,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        OmmeshIconButton(onClick = { groupNodes = null }) {
                            OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                        }
                    }
                } else {
                    // Search + Filter button row (focusing search auto-expands sheet to full!)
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
                            trailingNote = if (filterChanged || query.isNotBlank()) {
                                "${filteredNodes.size} из ${snapshot.contacts.size}"
                            } else {
                                pluralRu(snapshot.contacts.size, "узел", "узла", "узлов")
                            },
                            noteHighlighted = filterChanged || query.isNotBlank(),
                            modifier = Modifier
                                .weight(1f)
                                .onFocusChanged { st ->
                                    if (st.isFocused && sheetFracAnim.value < 0.85f) {
                                        scope.launch { sheetFracAnim.animateTo(0.92f, tween(220)) }
                                    }
                                }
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
                }
            }

            // Active filter chips strip
            if (!picking && activeRoutingTool == null && groupNodes == null && pickedCoverageCellId == null && !whoHearsOpen && !surveyOpen && filterChanged) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (kindFilter != NodeKindFilter.ALL) {
                        FilterChipPill(label = "${kindFilter.label} ×", selected = true) { kindFilter = NodeKindFilter.ALL }
                    }
                    if (sortOrder != NodeSortOrder.RECENT) {
                        FilterChipPill(label = "${sortOrder.label} ×", selected = true) { sortOrder = NodeSortOrder.RECENT }
                    }
                    if (directOnly) {
                        FilterChipPill(label = "Напрямую ×", selected = true) { directOnly = false }
                    }
                }
            }

            // Sheet body: Active Routing Tool / CoverageCellPanel / WhoHearsPanel / GroupList / NodeList
            val pickedCell = remember(pickedCoverageCellId, coverageLayer.data) {
                pickedCoverageCellId?.let { CommunityCoverageStore.findCell(coverageLayer.data, it) }
            }
            if (activeRoutingTool != null && routingEngine != null) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .nestedScroll(sheetNestedScroll)
                        .verticalScroll(rememberScrollState())
                ) {
                    when (activeRoutingTool) {
                        is MeshRoutingTool.Route -> RouteSheetPanel(
                            tool = activeRoutingTool,
                            snapshot = snapshot,
                            routingEngine = routingEngine,
                            onOpenLos = { a, b, measured -> overlayLosPair = Triple(a, b, measured) },
                            onToast = { toastMsg = it },
                            onClose = { routingEngine.closeTool() }
                        )
                        is MeshRoutingTool.Span -> SpanSheetPanel(
                            tool = activeRoutingTool,
                            snapshot = snapshot,
                            routingEngine = routingEngine,
                            onOpenLos = { a, b, measured -> overlayLosPair = Triple(a, b, measured) },
                            onClose = { routingEngine.closeTool() }
                        )
                        is MeshRoutingTool.Neighbours -> NeighboursSheetPanel(
                            tool = activeRoutingTool,
                            snapshot = snapshot,
                            routingEngine = routingEngine,
                            onOpenProfile = { key ->
                                routingEngine.closeAllTools()
                                setActiveProfileKey(key)
                            },
                            onOpenLos = { a, b, measured -> overlayLosPair = Triple(a, b, measured) },
                            onClose = { routingEngine.closeTool() }
                        )
                    }
                }
            } else if (pickedCell != null) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .nestedScroll(sheetNestedScroll)
                        .verticalScroll(rememberScrollState())
                ) {
                    CoverageCellPanel(
                        cell = pickedCell,
                        layer = coverageLayer,
                        contacts = snapshot.contacts,
                        onRefresh = {
                            scope.launch {
                                val msg = CommunityCoverageStore.refresh(context)
                                if (msg != null) toastMsg = msg
                            }
                        },
                        onSelectContact = { key ->
                            pickedCoverageCellId = null
                            setActiveProfileKey(key)
                        },
                        onClose = { pickedCoverageCellId = null }
                    )
                }
            } else if (surveyOpen) {
                val directNodes = remember(snapshot.contacts) {
                    snapshot.contacts.filter { it.outPathLen == 0 }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .nestedScroll(sheetNestedScroll)
                        .verticalScroll(rememberScrollState())
                ) {
                    dev.cm4ker.meshnet.app.ui.components.SurveyPanel(
                        online = snapshot.status == SessionStatus.READY,
                        surveyState = surveyState,
                        phoneFix = phoneState.fix,
                        onStart = {
                            dev.cm4ker.meshnet.app.location.SurveyStore.start(context)
                            toastMsg = "Замер покрытия запущен"
                        },
                        onStop = {
                            dev.cm4ker.meshnet.app.location.SurveyStore.stop(context)
                            toastMsg = "Замер остановлен"
                        },
                        onSampleNow = {
                            val fix = phoneState.fix
                            if (fix != null) {
                                onSendAdvert(false)
                                dev.cm4ker.meshnet.app.location.SurveyStore.recordPoint(
                                    context, fix.lat, fix.lon, fix.accuracy, directNodes, force = true
                                )
                                toastMsg = "Точка записана"
                            }
                        },
                        onExportGeoJson = { rec ->
                            val geo = dev.cm4ker.meshnet.app.location.SurveyStore.toGeoJson(rec)
                            val sendIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "application/geo+json"
                                putExtra(android.content.Intent.EXTRA_TEXT, geo)
                            }
                            runCatching { context.startActivity(android.content.Intent.createChooser(sendIntent, "Экспорт замера (GeoJSON)")) }
                        },
                        onDelete = { id ->
                            dev.cm4ker.meshnet.app.location.SurveyStore.delete(context, id)
                            toastMsg = "Замер удалён"
                        },
                        onClose = { surveyOpen = false }
                    )
                }
            } else if (whoHearsOpen) {
                val directNodes = remember(snapshot.contacts) {
                    snapshot.contacts
                        .filter { it.outPathLen == 0 }
                        .sortedByDescending { it.lastAdvert }
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .nestedScroll(sheetNestedScroll)
                        .verticalScroll(rememberScrollState())
                ) {
                    WhoHearsPanel(
                        online = snapshot.status == SessionStatus.READY,
                        listening = hearsListening,
                        listenProgress = hearsProgress,
                        lastAskedAtMs = hearsLastAtMs,
                        directNodes = directNodes,
                        onAskNow = { startWhoHearsAsk() },
                        onOpenSurvey = {
                            whoHearsOpen = false
                            surveyOpen = true
                        },
                        onSelectContact = { key ->
                            whoHearsOpen = false
                            setActiveProfileKey(key)
                        },
                        onClose = { whoHearsOpen = false }
                    )
                }
            } else {
                val shownList = groupNodes ?: filteredNodes
                if (shownList.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (snapshot.contacts.isEmpty()) "Узлы ещё не обнаружены" else "Никого не нашлось",
                            color = c.textMuted,
                            fontSize = 14.sp
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .nestedScroll(sheetNestedScroll)
                    ) {
                        items(shownList, key = { it.publicKey }) { node ->
                            NodeListRow(
                                node = node,
                                selfLat = self?.lat ?: 0.0,
                                selfLon = self?.lon ?: 0.0,
                                selfHasPos = selfHasPos,
                                picking = picking,
                                picked = node.publicKey in pickedKeys,
                                onClick = {
                                    if (picking) {
                                        pickedKeys = if (node.publicKey in pickedKeys) pickedKeys - node.publicKey else pickedKeys + node.publicKey
                                        if (pickedKeys.isEmpty()) picking = false
                                    } else {
                                        groupNodes = null
                                        setActiveProfileKey(node.publicKey)
                                    }
                                },
                                onLongClick = {
                                    if (groupNodes == null) {
                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        picking = true
                                        pickedKeys = pickedKeys + node.publicKey
                                    }
                                }
                            )
                        }
                        item { Spacer(Modifier.height(24.dp)) }
                    }
                }
            }

            // Multi-select bottom action bar (`MeshPickBar`)
            if (picking) {
                HorizontalDivider(color = c.border, thickness = 1.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(c.bg)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = pluralRu(pickedKeys.size, "узел", "узла", "узлов"),
                        color = c.textMuted,
                        fontSize = 13.sp
                    )
                    OmmeshButton(
                        onClick = { if (pickedKeys.isNotEmpty()) confirmBatchDelete = true },
                        variant = OmmeshButtonVariant.DANGER,
                        enabled = pickedKeys.isNotEmpty()
                    ) {
                        Text("Удалить", color = c.danger, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        // Web-style Node Profile PullSheet (`PullSheet` in Workspace.tsx:307-318) over the live Mesh map!
        val profileContact = activeProfileContact
        if (profileContact != null && activeRoutingTool == null) {
            val profileNestedScroll = remember(totalHeightPx) {
                object : NestedScrollConnection {
                    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                        val dy = available.y
                        val cur = profileSheetFracAnim.value
                        if (dy < 0f && cur < fullFrac - 0.005f) {
                            val next = (cur - dy / totalHeightPx).coerceIn(0f, fullFrac)
                            scope.launch { profileSheetFracAnim.snapTo(next) }
                            return Offset(0f, dy)
                        }
                        if (dy > 0f && cur < fullFrac - 0.005f) {
                            val next = (cur - dy / totalHeightPx).coerceIn(0f, fullFrac)
                            scope.launch { profileSheetFracAnim.snapTo(next) }
                            return Offset(0f, dy)
                        }
                        return Offset.Zero
                    }

                    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                        if (available.y > 0f) {
                            val next = (profileSheetFracAnim.value - available.y / totalHeightPx).coerceIn(0f, fullFrac)
                            scope.launch { profileSheetFracAnim.snapTo(next) }
                            return Offset(0f, available.y)
                        }
                        return Offset.Zero
                    }

                    override suspend fun onPreFling(available: Velocity): Velocity {
                        val cur = profileSheetFracAnim.value
                        if (cur < fullFrac - 0.01f) {
                            settleProfileSheet(available.y)
                            return available
                        }
                        return Velocity.Zero
                    }

                    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                        val cur = profileSheetFracAnim.value
                        if (cur < fullFrac - 0.01f) {
                            settleProfileSheet(available.y)
                        }
                        return Velocity.Zero
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(fullSheetH)
                    .align(Alignment.BottomCenter)
                    .graphicsLayer {
                        val visPx = profileSheetFracAnim.value * totalHeightPx
                        translationY = (fullSheetHPx - visPx).coerceAtLeast(0f)
                    }
                    .shadow(14.dp, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                    .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                    .background(c.bg)
            ) {
                // Grab handle pill (tap toggles half <-> full; drag pulls up/down/dismisses!)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .pointerInput(totalHeightPx) {
                            var lastDy = 0f
                            detectVerticalDragGestures(
                                onVerticalDrag = { _, dragAmount ->
                                    lastDy = dragAmount
                                    val next = (profileSheetFracAnim.value - dragAmount / totalHeightPx).coerceIn(0f, fullFrac)
                                    scope.launch { profileSheetFracAnim.snapTo(next) }
                                },
                                onDragEnd = { settleProfileSheet(lastDy * 60f) }
                            )
                        }
                        .clickable {
                            val next = if (profileSheetFracAnim.value < 0.72f) 0.92f else 0.56f
                            scope.launch { profileSheetFracAnim.animateTo(next, tween(210, easing = FastOutSlowInEasing)) }
                        }
                        .padding(top = 10.dp, bottom = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 36.dp, height = 4.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(c.borderStrong)
                    )
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    NodeProfileScreen(
                        contact = profileContact,
                        selfInfo = snapshot.selfInfo,
                        snapshot = snapshot,
                        routingEngine = routingEngine,
                        login = snapshot.logins[profileContact.publicKey.lowercase()],
                        online = snapshot.status == SessionStatus.READY,
                        muted = profileContact.conversationId in mutedIds,
                        sheetMode = true,
                        mapBeside = true,
                        scrollState = profileScrollState,
                        scrollModifier = Modifier.nestedScroll(profileNestedScroll),
                        onToggleMute = { onToggleMute(profileContact.conversationId) },
                        onOpenChat = {
                            val convId = profileContact.conversationId
                            setActiveProfileKey(null)
                            onOpenConversation(convId)
                        },
                        onShowOnMap = null,
                        onOpenRoute = routingEngine?.let { engine ->
                            {
                                val pk = profileContact.publicKey
                                setActiveProfileKey(null)
                                engine.openRoute(pk)
                            }
                        },
                        onOpenSpan = routingEngine?.let { engine ->
                            {
                                val pk = profileContact.publicKey
                                setActiveProfileKey(null)
                                engine.openSpan(pk)
                            }
                        },
                        onOpenNeighbours = routingEngine?.let { engine ->
                            {
                                val pk = profileContact.publicKey
                                setActiveProfileKey(null)
                                engine.openNeighbours(pk)
                            }
                        },
                        onSendLogin = { pwd -> onSendLogin(profileContact.publicKey, pwd) },
                        onSendCli = { cmd -> onSendCli(profileContact.publicKey, cmd) },
                        onOpenConsole = { onOpenConsole(profileContact.publicKey) },
                        onResetPath = { onResetContactPath(profileContact.publicKey) },
                        onRemoveContact = {
                            onRemoveContact(profileContact.publicKey)
                            setActiveProfileKey(null)
                        },
                        onBack = { dismissProfileSheet() }
                    )
                }
            }
        }

        // Toast overlay
        AnimatedVisibility(
            visible = toastMsg != null,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(200)),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 20.dp)
        ) {
            Surface(
                color = c.elevated.copy(alpha = 0.96f),
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, c.borderStrong),
                shadowElevation = 4.dp
            ) {
                Text(
                    text = toastMsg.orEmpty(),
                    color = c.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                )
            }
        }
    }

    // Long-press on map spot menu (`openSpotMenu` in Mesh.tsx:717-743)
    var spotLosTarget by remember { mutableStateOf<LatLon?>(null) }
    val spot = spotMenu
    if (spot != null) {
        val coordsText = PlaceFormat.coordsText(spot.lat, spot.lon)
        val selfInfo = snapshot.selfInfo
        val selfHasPos = selfInfo != null && hasValidPosition(selfInfo.lat, selfInfo.lon)
        ModalBottomSheet(
            onDismissRequest = { spotMenu = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.elevated,
            dragHandle = null
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(top = 14.dp, bottom = 18.dp)
            ) {
                Text(
                    text = coordsText,
                    color = c.textMuted,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
                if (selfHasPos) {
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Radio,
                        label = "Прямая видимость сюда",
                        hint = "Профиль высот и зона Френеля от вашего радио",
                        showChevron = false,
                        onClick = {
                            spotLosTarget = spot
                            spotMenu = null
                        }
                    )
                }
                OmmeshLinkRow(
                    icon = OmmeshIcons.Location,
                    label = "Поставить это радио сюда",
                    showChevron = false,
                    onClick = {
                        onSetPosition(spot.lat, spot.lon)
                        toastMsg = "Радио перемещено сюда"
                        spotMenu = null
                    }
                )
                OmmeshLinkRow(
                    icon = OmmeshIcons.Copy,
                    label = "Копировать координаты",
                    showChevron = false,
                    onClick = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("coords", coordsText))
                        toastMsg = "Скопировано"
                        spotMenu = null
                    }
                )
            }
        }
    }

    val activeOverlayLos = overlayLosPair
    val ovSelf = snapshot.selfInfo
    if (activeOverlayLos != null && ovSelf != null) {
        dev.cm4ker.meshnet.app.ui.components.LosViewSheet(
            from = activeOverlayLos.first,
            to = activeOverlayLos.second,
            radio = dev.cm4ker.meshnet.app.location.LinkRadio(
                frequencyKhz = if (ovSelf.frequencyKhz > 0) ovSelf.frequencyKhz.toDouble() else 869_525.0,
                bandwidthHz = if (ovSelf.bandwidthHz > 0) ovSelf.bandwidthHz.toDouble() else 250_000.0,
                spreadingFactor = if (ovSelf.spreadingFactor in 5..12) ovSelf.spreadingFactor else 11,
                codingRate = if (ovSelf.codingRate in 5..8) ovSelf.codingRate else 5,
                txPowerDbm = if (ovSelf.txPower > 0) ovSelf.txPower.toDouble() else 22.0
            ),
            onDismiss = { overlayLosPair = null }
        )
    }

    val losSpot = spotLosTarget
    val losSelf = snapshot.selfInfo
    if (losSpot != null && losSelf != null && hasValidPosition(losSelf.lat, losSelf.lon)) {
        dev.cm4ker.meshnet.app.ui.components.LosViewSheet(
            from = dev.cm4ker.meshnet.app.ui.components.LosEnd(
                name = losSelf.name.ifBlank { "Вы" },
                lat = losSelf.lat,
                lon = losSelf.lon,
                key = "self",
                defaultHeightM = 2.0
            ),
            to = dev.cm4ker.meshnet.app.ui.components.LosEnd(
                name = "Точка на карте",
                lat = losSpot.lat,
                lon = losSpot.lon,
                key = null,
                defaultHeightM = 2.0
            ),
            radio = dev.cm4ker.meshnet.app.location.LinkRadio(
                frequencyKhz = if (losSelf.frequencyKhz > 0) losSelf.frequencyKhz.toDouble() else 869_525.0,
                bandwidthHz = if (losSelf.bandwidthHz > 0) losSelf.bandwidthHz.toDouble() else 250_000.0,
                spreadingFactor = if (losSelf.spreadingFactor in 5..12) losSelf.spreadingFactor else 11,
                codingRate = if (losSelf.codingRate in 5..8) losSelf.codingRate else 5,
                txPowerDbm = if (losSelf.txPower > 0) losSelf.txPower.toDouble() else 22.0
            ),
            onDismiss = { spotLosTarget = null }
        )
    }

    // Batch delete confirmation
    if (confirmBatchDelete) {
        AlertDialog(
            onDismissRequest = { confirmBatchDelete = false },
            containerColor = c.elevated,
            titleContentColor = c.text,
            textContentColor = c.textMuted,
            title = { Text("Удалить ${pluralRu(pickedKeys.size, "узел", "узла", "узлов")}?", fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
            text = { Text("Выбранные контакты будут удалены из радио.", fontSize = 13.sp) },
            confirmButton = {
                OmmeshButton(
                    onClick = {
                        val toRemove = pickedKeys.toList()
                        confirmBatchDelete = false
                        picking = false
                        pickedKeys = emptySet()
                        toRemove.forEach { onRemoveContact(it) }
                        toastMsg = "Удалено: ${toRemove.size}"
                    },
                    variant = OmmeshButtonVariant.DANGER
                ) {
                    Text("Удалить", color = c.danger, fontSize = 13.sp)
                }
            },
            dismissButton = {
                OmmeshButton(onClick = { confirmBatchDelete = false }) {
                    Text("Отмена", color = c.text, fontSize = 13.sp)
                }
            }
        )
    }

    // Filter & Sort Bottom Sheet (1-to-1 with FilterSheetHost in Mesh.tsx)
    if (filterOpen) {
        val unplaced = remember(snapshot.contacts) { snapshot.contacts.count { !hasValidPosition(it.lat, it.lon) } }
        val countNote = pluralRu(snapshot.contacts.size, "узел", "узла", "узлов") +
            if (unplaced > 0) " · $unplaced без координат" else ""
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
                verticalArrangement = Arrangement.spacedBy(14.dp)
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
                    OmmeshRowDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val idx = SILENT_DAY_OPTIONS.indexOfFirst { it.first == silentDays }
                                silentDays = SILENT_DAY_OPTIONS[(idx + 1) % SILENT_DAY_OPTIONS.size].first
                            }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Скрывать молчащие", color = c.text, fontSize = 13.5.sp)
                        Text(
                            text = SILENT_DAY_OPTIONS.firstOrNull { it.first == silentDays }?.second ?: "Не скрывать",
                            color = c.accent,
                            fontSize = 13.sp
                        )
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
                OmmeshGroup(note = countNote) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { pinnedFirst = !pinnedFirst }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Избранные сверху", color = c.text, fontSize = 13.5.sp)
                        OmmeshSwitch(checked = pinnedFirst, onCheckedChange = { pinnedFirst = it })
                    }
                    if (filterChanged) {
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            label = "Сбросить фильтр",
                            showChevron = false,
                            onClick = {
                                kindFilter = NodeKindFilter.ALL
                                sortOrder = NodeSortOrder.RECENT
                                pinnedFirst = true
                                silentDays = null
                                directOnly = false
                                filterOpen = false
                            }
                        )
                    }
                }
            }
        }
    }

    // Fallback Node Profile Bottom Sheet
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
                    OmmeshAvatar(name = node.name.ifBlank { node.publicKey.take(8) }, size = 48.dp, nodeType = node.type)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(node.name.ifBlank { node.publicKey.take(10) }, color = c.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(nodeKindRu(node.type), color = c.textMuted, fontSize = 12.5.sp)
                    }
                    OmmeshIconButton(onClick = { selectedNode = null }) {
                        OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                    }
                }
                if (node.type == 1 || node.type == 3) {
                    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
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
                OmmeshGroup {
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Refresh,
                        label = "Сбросить маршрут",
                        showChevron = false,
                        onClick = { onResetContactPath(node.publicKey); selectedNode = null }
                    )
                    OmmeshRowDivider()
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Trash,
                        label = "Удалить контакт",
                        danger = true,
                        showChevron = false,
                        onClick = { onRemoveContact(node.publicKey); selectedNode = null }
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
    loading: Boolean = false,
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
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = if (active) c.accent else c.textMuted
            )
        } else {
            OmmeshIcon(icon, tint = if (active) c.accent else c.text, size = 18.dp)
        }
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NodeListRow(
    node: ContactRecord,
    selfLat: Double,
    selfLon: Double,
    selfHasPos: Boolean,
    picking: Boolean = false,
    picked: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit = {}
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
            .background(if (picked) c.accentSubtle else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (picking) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(if (picked) c.accent else Color.Transparent)
                    .border(1.5.dp, if (picked) c.accent else c.textMuted, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (picked) {
                    OmmeshIcon(OmmeshIcons.Check, tint = c.accentContrast, size = 13.dp)
                }
            }
        }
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

private data class MapCluster(
    val x: Float,
    val y: Float,
    val members: List<ContactRecord>
)

@Composable
private fun MeshMapCanvas(
    snapshot: SessionSnapshot,
    nodes: List<ContactRecord>,
    selectedNodeKey: String?,
    overlay: MapOverlay = EMPTY_OVERLAY,
    showLinks: Boolean,
    highlightDirect: Boolean,
    communityCoverage: CommunityCoverage?,
    pickedCoverageCellId: String?,
    grouping: Boolean,
    phoneFix: LatLon?,
    camera: MapCameraState,
    scope: kotlinx.coroutines.CoroutineScope,
    onTapEmpty: () -> Unit,
    onSelectNode: (ContactRecord) -> Unit,
    onSelectGroup: (List<ContactRecord>) -> Unit,
    onSelectCoverageCell: (CommunityCell) -> Unit,
    onSelectOverlayLine: (OverlayLine) -> Unit = {},
    onDropHandle: (MapHandle, ContactRecord?) -> Unit = { _, _ -> },
    onLongPressMap: (LatLon) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val self = snapshot.selfInfo
    val selfHasPos = self != null && hasValidPosition(self.lat, self.lon)

    val mapBg = if (c.isDark) Color(0xFF161A1E) else Color(0xFFE7ECEF)
    val diamondFill = if (c.isDark) Color(0xFFE6EDF3) else Color(0xFF242529)
    val diamondDot = if (c.isDark) Color(0xFF161A1E) else Color(0xFFFAFAFA)

    val placedNodes = remember(nodes) { nodes.filter { hasValidPosition(it.lat, it.lon) } }
    val dstRect = remember { android.graphics.RectF() }
    val srcRect = remember { android.graphics.Rect() }

    // Live handle drag state (drawn as rubber-band on canvas without recomposing outer screen)
    var draggingHandle by remember { mutableStateOf<MapHandle?>(null) }
    var dragFinger by remember { mutableStateOf<Offset?>(null) }

    val currentNodes by rememberUpdatedState(placedNodes)
    val currentOverlay by rememberUpdatedState(overlay)
    val currentGrouping by rememberUpdatedState(grouping)
    val currentCoverage by rememberUpdatedState(communityCoverage)
    val currentOnTapEmpty by rememberUpdatedState(onTapEmpty)
    val currentOnSelect by rememberUpdatedState(onSelectNode)
    val currentOnSelectGroup by rememberUpdatedState(onSelectGroup)
    val currentOnSelectCell by rememberUpdatedState(onSelectCoverageCell)
    val currentOnSelectLine by rememberUpdatedState(onSelectOverlayLine)
    val currentOnDropHandle by rememberUpdatedState(onDropHandle)
    val currentOnLongPress by rememberUpdatedState(onLongPressMap)

    val dashEffect = remember(density) {
        androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f * density, 7f * density), 0f)
    }
    val shortDashEffect = remember(density) {
        androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(5f * density, 5f * density), 0f)
    }
    val badgePaint = remember(c.text, density) {
        android.graphics.Paint().apply {
            isAntiAlias = true
            color = c.text.toArgb()
            textSize = 11.5f * density
            textAlign = android.graphics.Paint.Align.CENTER
            isFakeBoldText = true
            setShadowLayer(4f, 0f, 1f, if (c.isDark) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        }
    }
    val numberPaint = remember(c.accentContrast, density) {
        android.graphics.Paint().apply {
            isAntiAlias = true
            color = c.accentContrast.toArgb()
            textSize = 11f * density
            textAlign = android.graphics.Paint.Align.CENTER
            isFakeBoldText = true
        }
    }

    fun pointToSegmentDistSq(p: Offset, a: Offset, b: Offset): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 0.001f) {
            val ex = p.x - a.x
            val ey = p.y - a.y
            return ex * ex + ey * ey
        }
        val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq).coerceIn(0f, 1f)
        val px = a.x + t * dx
        val py = a.y + t * dy
        val ex = p.x - px
        val ey = p.y - py
        return ex * ex + ey * ey
    }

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
    val clusterCountPaint = remember(c.accentContrast) {
        android.graphics.Paint().apply {
            isAntiAlias = true
            color = c.accentContrast.toArgb()
            textSize = 32f
            textAlign = android.graphics.Paint.Align.CENTER
            isFakeBoldText = true
        }
    }

    val tileSizePx = 256f * density

    fun buildClusters(w: Float, h: Float, cLat: Double, cLon: Double, z: Double, doGroup: Boolean, list: List<ContactRecord>): List<MapCluster> {
        val cx = w / 2f
        val cy = h / 2f
        val mapZoom = z.coerceIn(3.0, 18.5)
        val cTx = OsmTileCache.lonToTileX(cLon, mapZoom)
        val cTy = OsmTileCache.latToTileY(cLat, mapZoom)
        val threshold = if (doGroup) 44f * density else 10f * density
        val out = ArrayList<MutableList<Pair<Offset, ContactRecord>>>()
        for (n in list) {
            val px = cx + ((OsmTileCache.lonToTileX(n.lon, mapZoom) - cTx) * tileSizePx).toFloat()
            val py = cy + ((OsmTileCache.latToTileY(n.lat, mapZoom) - cTy) * tileSizePx).toFloat()
            val pos = Offset(px, py)
            val existing = out.firstOrNull { grp -> hypot(grp[0].first.x - px, grp[0].first.y - py) < threshold }
            if (existing != null) existing.add(pos to n)
            else out.add(mutableListOf(pos to n))
        }
        return out.map { grp ->
            val avgX = grp.map { it.first.x }.average().toFloat()
            val avgY = grp.map { it.first.y }.average().toFloat()
            MapCluster(avgX, avgY, grp.map { it.second })
        }
    }

    Canvas(
        modifier = modifier
            .clipToBounds()
            .mapGestures(
                camera = camera,
                density = density,
                scope = scope,
                tryStartHandleDrag = { downOffset, w, h ->
                    val handles = currentOverlay.handles
                    if (handles.isEmpty()) {
                        false
                    } else {
                        val hitR = 26f * density
                        var bestH: MapHandle? = null
                        var bestD = hitR
                        for (hd in handles) {
                            val pt = camera.project(hd.lat, hd.lon, w, h, density)
                            val d = hypot(downOffset.x - pt.x, downOffset.y - pt.y)
                            if (d < bestD) {
                                bestD = d
                                bestH = hd
                            }
                        }
                        if (bestH != null) {
                            draggingHandle = bestH
                            dragFinger = downOffset
                            true
                        } else false
                    }
                },
                onHandleDrag = { pos, _, _ ->
                    dragFinger = pos
                },
                onHandleDragEnd = { endPos, w, h ->
                    val hd = draggingHandle
                    draggingHandle = null
                    dragFinger = null
                    if (hd != null) {
                        val snapR = 42f * density
                        var nearestRep: ContactRecord? = null
                        var bestD = snapR
                        for (n in currentNodes) {
                            if (n.type != 2) continue
                            val pt = camera.project(n.lat, n.lon, w, h, density)
                            val d = hypot(endPos.x - pt.x, endPos.y - pt.y)
                            if (d < bestD) {
                                bestD = d
                                nearestRep = n
                            }
                        }
                        currentOnDropHandle(hd, nearestRep)
                    }
                },
                onHandleDragCancel = {
                    draggingHandle = null
                    dragFinger = null
                },
                onTap = { tapOffset, w, h ->
                    val clusters = buildClusters(w, h, camera.lat, camera.lon, camera.zoom, currentGrouping, currentNodes)
                    val hitRadiusSq = (32f * density) * (32f * density)
                    var best: MapCluster? = null
                    var bestDistSq = hitRadiusSq
                    for (cl in clusters) {
                        val dx = tapOffset.x - cl.x
                        val dy = tapOffset.y - cl.y
                        val dSq = dx * dx + dy * dy
                        if (dSq < bestDistSq) {
                            bestDistSq = dSq
                            best = cl
                        }
                    }
                    if (best != null) {
                        if (best.members.size == 1) currentOnSelect(best.members[0])
                        else currentOnSelectGroup(best.members)
                    } else {
                        // Hit-test tappable overlay lines (route legs & neighbour links)
                        val lineHitSq = (18f * density) * (18f * density)
                        var hitLine: OverlayLine? = null
                        var bestLineSq = lineHitSq
                        for (ln in currentOverlay.lines) {
                            if (!ln.tappable) continue
                            val a = camera.project(ln.from.lat, ln.from.lon, w, h, density)
                            val b = camera.project(ln.to.lat, ln.to.lon, w, h, density)
                            val dSq = pointToSegmentDistSq(tapOffset, a, b)
                            if (dSq < bestLineSq) {
                                bestLineSq = dSq
                                hitLine = ln
                            }
                        }
                        if (hitLine != null) {
                            currentOnSelectLine(hitLine)
                            return@mapGestures
                        }

                        var hitAnyCell = false
                        val cov = currentCoverage
                        if (cov != null) {
                            val mapZoom = camera.zoom.coerceIn(3.0, 18.5)
                            val lvl = CommunityCoverageStore.pickLevel(cov, mapZoom, camera.lat)
                            if (lvl != null) {
                                val metresPerPx = (156_543.033_92 * cos(camera.lat * PI / 180.0)) / (2.0.pow(mapZoom) * density)
                                val cellRadiusPx = (lvl.cellM / 1.7320508 / metresPerPx).toFloat().coerceAtLeast(14f * density)
                                val hitCell = lvl.cells.minByOrNull { cell ->
                                    val p = camera.project(cell.lat, cell.lon, w, h, density)
                                    hypot(tapOffset.x - p.x, tapOffset.y - p.y)
                                }
                                if (hitCell != null) {
                                    val p = camera.project(hitCell.lat, hitCell.lon, w, h, density)
                                    if (hypot(tapOffset.x - p.x, tapOffset.y - p.y) <= cellRadiusPx) {
                                        hitAnyCell = true
                                        currentOnSelectCell(hitCell)
                                    }
                                }
                            }
                        }
                        if (!hitAnyCell) {
                            currentOnTapEmpty()
                        }
                    }
                },
                onLongPress = { offset, w, h ->
                    currentOnLongPress(camera.unproject(offset.x, offset.y, w, h, density))
                }
            )
    ) {
        @Suppress("UNUSED_VARIABLE")
        val redrawVersion = OsmTileCache.tileVersion.intValue

        val w = size.width
        val h = size.height
        val camLat = camera.lat
        val camLon = camera.lon
        val mapZoom = camera.zoom.coerceIn(3.0, 18.5)

        fun project(lat: Double, lon: Double): Offset = camera.project(lat, lon, w, h, density)

        drawRect(mapBg)

        OsmTileCache.drawMapTiles(
            nativeCanvas = drawContext.canvas.nativeCanvas,
            context = context,
            w = w,
            h = h,
            camLat = camLat,
            camLon = camLon,
            camZoom = mapZoom,
            density = density,
            isDark = c.isDark,
            dst = dstRect,
            src = srcRect
        )

        val nativeCanvas = drawContext.canvas.nativeCanvas

        // Community coverage honeycomb hexagons (`nw.ommesh.ru/api/coverage`)
        if (communityCoverage != null) {
            val lvl = CommunityCoverageStore.pickLevel(communityCoverage, mapZoom, camLat)
            if (lvl != null) {
                val padPx = 80f * density
                for (cell in lvl.cells) {
                    val centerPt = project(cell.lat, cell.lon)
                    if (centerPt.x < -padPx || centerPt.x > w + padPx || centerPt.y < -padPx || centerPt.y > h + padPx) continue
                    val verts = CommunityCoverageStore.hexVertices(cell.lat, cell.lon, lvl.cellM)
                    val hexPath = Path()
                    verts.forEachIndexed { idx, v ->
                        val vp = project(v.lat, v.lon)
                        if (idx == 0) hexPath.moveTo(vp.x, vp.y) else hexPath.lineTo(vp.x, vp.y)
                    }
                    hexPath.close()
                    val baseColor = when (cell.tone) {
                        CoverageTone.GOOD -> c.success
                        CoverageTone.FAIR -> c.warning
                        CoverageTone.WEAK -> c.danger
                        CoverageTone.NONE -> c.textMuted
                    }
                    val isPicked = cell.id == pickedCoverageCellId
                    drawPath(hexPath, color = baseColor.copy(alpha = if (isPicked) 0.42f else 0.24f))
                    drawPath(
                        hexPath,
                        color = if (isPicked) c.text else baseColor.copy(alpha = 0.65f),
                        style = Stroke(width = if (isPicked) 2.5.dp.toPx() else 1.dp.toPx())
                    )
                }
            }
        }

        val selfPos = if (selfHasPos) project(self!!.lat, self.lon) else null

        // Neighbour filter distance rings
        for (ring in overlay.rings) {
            val center = project(ring.lat, ring.lon)
            val metresPerPx = (156_543.033_92 * cos(ring.lat * PI / 180.0)) / (2.0.pow(mapZoom) * density)
            val radiusPx = ((ring.km * 1000.0) / metresPerPx).toFloat()
            if (radiusPx > 8f && radiusPx < max(w, h) * 3f) {
                drawCircle(
                    color = c.accent.copy(alpha = 0.45f),
                    radius = radiusPx,
                    center = center,
                    style = Stroke(width = 1.5f * density, pathEffect = dashEffect)
                )
                nativeCanvas.drawText(ring.label, center.x, center.y - radiusPx - 6f * density, badgePaint)
            }
        }

        // Flood discovery expanding pulse rings
        overlay.pulse?.let { pulsePt ->
            val pCenter = project(pulsePt.lat, pulsePt.lon)
            drawCircle(c.accent.copy(alpha = 0.20f), radius = 38f * density, center = pCenter, style = Stroke(width = 2.5f * density))
            drawCircle(c.accent.copy(alpha = 0.12f), radius = 64f * density, center = pCenter, style = Stroke(width = 2f * density))
            drawCircle(c.accent.copy(alpha = 0.07f), radius = 92f * density, center = pCenter, style = Stroke(width = 1.5f * density))
        }

        // Active routing overlay lines (routes, traces, detours, back-paths, spans, neighbours)
        for (ln in overlay.lines) {
            val a = project(ln.from.lat, ln.from.lon)
            val b = project(ln.to.lat, ln.to.lon)
            val baseColor = when (ln.tone) {
                LineTone.GOOD -> c.success
                LineTone.FAIR -> c.warning
                LineTone.WEAK, LineTone.FAIL -> c.danger
                LineTone.FLIGHT, LineTone.FOUND, LineTone.PLAIN, LineTone.DEST, LineTone.LOOK -> c.accent
                LineTone.BACK, LineTone.UNKNOWN, LineTone.WAS -> c.textMuted
            }
            val alpha = when {
                ln.tone == LineTone.WAS -> 0.32f
                ln.mark == LineMark.ON -> 0.96f
                ln.mark == LineMark.STALE_DIM -> 0.16f
                ln.mark == LineMark.DIM -> 0.24f
                ln.mark == LineMark.STALE -> 0.42f
                ln.tone == LineTone.BACK -> 0.72f
                else -> 0.88f
            }
            val strokeW = when {
                ln.mark == LineMark.ON -> 4.2f * density
                ln.tone == LineTone.WAS -> 2.0f * density
                ln.tone == LineTone.FOUND -> 3.6f * density
                else -> 3.0f * density
            }
            val effect = when (ln.tone) {
                LineTone.FLIGHT, LineTone.BACK, LineTone.DEST, LineTone.UNKNOWN -> dashEffect
                LineTone.WAS -> shortDashEffect
                else -> null
            }
            drawLine(
                color = baseColor.copy(alpha = alpha),
                start = a,
                end = b,
                strokeWidth = strokeW,
                pathEffect = effect
            )
            val midLabel = ln.label ?: ln.note
            if (!midLabel.isNullOrBlank()) {
                val mx = (a.x + b.x) / 2f
                val my = (a.y + b.y) / 2f - 6f * density
                nativeCanvas.drawText(midLabel, mx, my, badgePaint)
            }
        }

        // Off-map route continuation tail badge
        overlay.tail?.let { tail ->
            val tp = project(tail.lat, tail.lon)
            nativeCanvas.drawText("› ${tail.text}", tp.x + 16f * density, tp.y + 24f * density, badgePaint)
        }

        // Draggable route handles (gap midpoints & hop rings)
        for (hd in overlay.handles) {
            val hp = project(hd.lat, hd.lon)
            if (hd.kind == HandleKind.GAP) {
                drawCircle(c.elevated, radius = 8f * density, center = hp)
                drawCircle(c.accent, radius = 8f * density, center = hp, style = Stroke(width = 1.8f * density))
                val arm = 3.5f * density
                drawLine(c.accent, Offset(hp.x - arm, hp.y), Offset(hp.x + arm, hp.y), strokeWidth = 1.6f * density)
                drawLine(c.accent, Offset(hp.x, hp.y - arm), Offset(hp.x, hp.y + arm), strokeWidth = 1.6f * density)
            } else {
                drawCircle(c.accent.copy(alpha = 0.25f), radius = 15f * density, center = hp)
                drawCircle(c.accent, radius = 12f * density, center = hp, style = Stroke(width = 2.2f * density))
            }
        }

        // Rubber-band line while dragging a handle
        val activeDrag = draggingHandle
        val finger = dragFinger
        if (activeDrag != null && finger != null) {
            activeDrag.from?.let { fEnd ->
                val fp = project(fEnd.lat, fEnd.lon)
                drawLine(c.accent, fp, finger, strokeWidth = 3f * density, pathEffect = dashEffect)
            }
            activeDrag.to?.let { tEnd ->
                val tp = project(tEnd.lat, tEnd.lon)
                drawLine(c.accent, finger, tp, strokeWidth = 3f * density, pathEffect = dashEffect)
            }
            drawCircle(c.accent.copy(alpha = 0.28f), radius = 18f * density, center = finger)
            drawCircle(c.accent, radius = 8f * density, center = finger)
        }

        if (showLinks && selfPos != null) {
            for (n in placedNodes) {
                val isSelected = selectedNodeKey != null && n.publicKey.equals(selectedNodeKey, ignoreCase = true)
                if (highlightDirect && n.outPathLen != 0 && !isSelected) continue
                val p = project(n.lat, n.lon)
                drawLine(
                    color = when {
                        isSelected -> c.accent.copy(alpha = 0.85f)
                        highlightDirect -> c.success.copy(alpha = 0.65f)
                        else -> c.accent.copy(alpha = 0.28f)
                    },
                    start = selfPos,
                    end = p,
                    strokeWidth = if (isSelected) 4.5f else if (highlightDirect) 3f else 2f
                )
            }
        }

        // Phone GPS blue dot (when Locate pressed)
        if (phoneFix != null) {
            val mp = project(phoneFix.lat, phoneFix.lon)
            drawCircle(c.accent.copy(alpha = 0.24f), radius = 18.dp.toPx(), center = mp)
            drawCircle(c.bg, radius = 8.dp.toPx(), center = mp)
            drawCircle(c.accent, radius = 6.dp.toPx(), center = mp)
        }

        // Self radio beacon (projected at its true geographic lat/lon!)
        if (selfPos != null) {
            drawCircle(c.accent.copy(alpha = 0.24f), radius = 52f, center = selfPos)
            drawCircle(c.accent.copy(alpha = 0.72f), radius = 32f, center = selfPos)
            drawCircle(c.bg, radius = 14f, center = selfPos)
            drawCircle(c.text, radius = 14f, center = selfPos, style = Stroke(width = 4f))

            val selfName = self?.name?.ifBlank { "Радио" } ?: "Радио"
            nativeCanvas.drawText(selfName, selfPos.x + 22f, selfPos.y + 10f, labelPaint)
        }

        // Placed node markers or grouped cluster badges
        val clusters = buildClusters(w, h, camLat, camLon, mapZoom, grouping, placedNodes)
        for (cl in clusters) {
            val p = Offset(cl.x, cl.y)
            if (cl.members.size > 1) {
                val hasSelected = selectedNodeKey != null && cl.members.any { it.publicKey.equals(selectedNodeKey, ignoreCase = true) }
                val r = 18.dp.toPx()
                if (hasSelected) {
                    drawCircle(c.accent.copy(alpha = 0.30f), radius = r + 7.dp.toPx(), center = p)
                }
                drawCircle(c.accent, radius = r, center = p)
                drawCircle(c.bg, radius = r, center = p, style = Stroke(width = 2.dp.toPx()))
                nativeCanvas.drawText("${cl.members.size}", p.x, p.y + 11f, clusterCountPaint)
            } else {
                val n = cl.members[0]
                val isSelected = selectedNodeKey != null && n.publicKey.equals(selectedNodeKey, ignoreCase = true)
                val r = if (isSelected) 21f else 18f
                if (isSelected) {
                    drawCircle(c.accent.copy(alpha = 0.26f), radius = 38f, center = p)
                    drawCircle(c.accent, radius = 26f, center = p, style = Stroke(width = 3.5f))
                }
                val diamond = Path().apply {
                    moveTo(p.x, p.y - r)
                    lineTo(p.x + r, p.y)
                    lineTo(p.x, p.y + r)
                    lineTo(p.x - r, p.y)
                    close()
                }
                drawPath(diamond, color = if (isSelected) c.accent else diamondFill)
                drawCircle(diamondDot, radius = 4.5f, center = p)

                // Numbered order badge for relays in an active route draft
                val relayOrder = overlay.numbers[n.publicKey.lowercase()]
                if (relayOrder != null) {
                    val bx = p.x + r * 0.85f
                    val by = p.y - r * 0.85f
                    val br = 9f * density
                    drawCircle(c.accent, radius = br, center = Offset(bx, by))
                    drawCircle(c.bg, radius = br, center = Offset(bx, by), style = Stroke(width = 1.5f * density))
                    nativeCanvas.drawText("$relayOrder", bx, by + 4f * density, numberPaint)
                }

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
}
