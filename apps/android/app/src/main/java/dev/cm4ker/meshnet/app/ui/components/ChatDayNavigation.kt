package dev.cm4ker.meshnet.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.MessageRecord
import dev.cm4ker.meshnet.app.text.i18n
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import dev.cm4ker.meshnet.app.ui.theme.ThemeLook
import kotlinx.coroutines.delay
import kotlin.math.min

/**
 * A single calendar day in a chat's history, matching `ChatDay` in
 * `apps/web/src/lib/conversations.ts#daysIn`.
 */
@Immutable
data class ChatDay(
    val id: String,
    val atSec: Long,
    val dayBucket: Long,
    val count: Int,
    val fromIndex: Int,
    val label: String
)

/**
 * Computed position of the floating date chip over a scrolled chat list,
 * matching `DayPlace` in `apps/web/src/lib/floatingDay.ts#placeDay`.
 */
@Immutable
data class FloatingDayPlacement(
    val dayIndex: Int,
    val shiftPx: Float,
    val coversInline: Boolean
)

/** Groups chat messages into ordered calendar days with message counts (1-to-1 with `daysIn`). */
fun computeChatDays(
    messages: List<MessageRecord>,
    tzOffsetSec: Long,
    labelOf: (Long) -> String = { ts -> formatDayLabel(ts) }
): List<ChatDay> {
    if (messages.isEmpty()) return emptyList()
    val out = ArrayList<ChatDay>(16)
    val labelCache = HashMap<Long, String>(16)
    var curId = ""
    var curAt = 0L
    var curBucket = Long.MIN_VALUE
    var curFrom = 0
    var curCount = 0

    for (i in messages.indices) {
        val m = messages[i]
        val bucket = if (m.timestamp > 0L) (m.timestamp + tzOffsetSec) / 86_400L else -1L
        val startsNew = curCount == 0 || (m.timestamp > 0L && bucket != curBucket)
        if (startsNew) {
            if (curCount > 0) {
                val lbl = if (curAt > 0L) labelCache.getOrPut(curBucket) { labelOf(curAt) } else ""
                out.add(ChatDay(curId, curAt, curBucket, curCount, curFrom, lbl))
            }
            curId = m.id
            curAt = m.timestamp
            curBucket = bucket
            curFrom = i
            curCount = 1
        } else {
            curCount++
        }
    }
    if (curCount > 0) {
        val lbl = if (curAt > 0L) labelCache.getOrPut(curBucket) { labelOf(curAt) } else ""
        out.add(ChatDay(curId, curAt, curBucket, curCount, curFrom, lbl))
    }
    return out.filter { it.label.isNotEmpty() }
}

/**
 * Binary-searches the index in [days] containing message [messageIndex],
 * or `-1` when [days] is empty or [messageIndex] precedes the first day.
 */
fun findDayIndexForMessage(days: List<ChatDay>, messageIndex: Int): Int {
    if (days.isEmpty() || messageIndex < 0) return -1
    var lo = 0
    var hi = days.lastIndex
    var ans = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (days[mid].fromIndex <= messageIndex) {
            ans = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    return ans
}

/**
 * Exact 1-to-1 port of `placeDay` from `apps/web/src/lib/floatingDay.ts`:
 * determines which day chip floats at [restTopPx], how far up the incoming next day
 * pushes it (`<= 0`), and whether it overlaps its own inline date separator.
 */
fun placeFloatingDay(
    days: List<ChatDay>,
    firstVisibleIndex: Int,
    visibleDayTopsPx: Map<Int, Float>,
    restTopPx: Float,
    pillHeightPx: Float,
    gapPx: Float,
    slackPx: Float = 1f
): FloatingDayPlacement? {
    if (days.isEmpty() || firstVisibleIndex < 0) return null
    val baseIdx = findDayIndexForMessage(days, firstVisibleIndex)
    var active = -1
    // Check visible day headers first (in order) plus the day that already scrolled above the top.
    if (baseIdx >= 0) {
        val baseTop = visibleDayTopsPx[baseIdx]
        if (baseTop == null || baseTop <= restTopPx + slackPx) {
            active = baseIdx
        } else if (baseIdx > 0) {
            active = baseIdx - 1
        }
    }
    // Advance if a later visible day header has also reached or crossed restTopPx.
    var probe = (active + 1).coerceAtLeast(0)
    while (probe < days.size) {
        val top = visibleDayTopsPx[probe] ?: break
        if (top <= restTopPx + slackPx) {
            active = probe
            probe++
        } else {
            break
        }
    }
    if (active < 0) return null
    val nextTop = visibleDayTopsPx[active + 1]
    val shift = if (nextTop == null) 0f else min(0f, nextTop - (restTopPx + pillHeightPx + gapPx))
    val activeTop = visibleDayTopsPx[active]
    val covers = activeTop != null && activeTop > restTopPx - pillHeightPx
    return FloatingDayPlacement(dayIndex = active, shiftPx = shift, coversInline = covers)
}

/**
 * Telegram/Web-style floating date chip (`floatingDay.ts` + `.chat-day` in `chat.css`).
 * Isolated into its own composable so scrolling the chat NEVER recomposes `ConversationScreen`.
 * Appears only during user-driven scrolling, lingers 1200ms after scroll stops, gets pushed up
 * smoothly by the next day header, and opens the "Перейти к дню" sheet on tap.
 */
@Composable
fun ChatFloatingDayOverlay(
    listState: LazyListState,
    days: List<ChatDay>,
    userScrollTickState: IntState,
    onTapDay: (dayIndex: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    if (days.isEmpty()) return
    val c = LocalOmmeshColors.current
    val density = LocalDensity.current
    val restTopPx = with(density) { 8.dp.toPx() }
    val inlineMarginTopPx = with(density) { 8.dp.toPx() }
    val gapPx = with(density) { 4.dp.toPx() }
    val defaultPillH = with(density) { 22.dp.toPx() }
    var pillHeightPx by remember { mutableIntStateOf(defaultPillH.toInt()) }

    val userScrollTick = userScrollTickState.intValue
    var awake by remember { mutableStateOf(false) }
    val isScrolling by remember { derivedStateOf { listState.isScrollInProgress } }

    // Stay awake while user scrolls (and throughout fling inertia), then linger 1200ms like floatingDay.ts.
    LaunchedEffect(userScrollTick) {
        if (userScrollTick == 0) return@LaunchedEffect
        awake = true
    }
    LaunchedEffect(awake, isScrolling, userScrollTick) {
        if (!awake) return@LaunchedEffect
        if (isScrolling) return@LaunchedEffect
        delay(1_200L)
        awake = false
    }

    val dayIndexByFromIndex = remember(days) {
        HashMap<Int, Int>(days.size * 2).apply {
            days.forEachIndexed { idx, d -> put(d.fromIndex, idx) }
        }
    }

    val placement by remember(days, dayIndexByFromIndex, restTopPx, inlineMarginTopPx, gapPx) {
        derivedStateOf {
            val info = listState.layoutInfo
            val visible = info.visibleItemsInfo
            if (visible.isEmpty()) return@derivedStateOf null
            val beforePad = info.beforeContentPadding.toFloat()
            val visibleTops = HashMap<Int, Float>(4)
            for (i in visible.indices) {
                val vi = visible[i]
                val dIdx = dayIndexByFromIndex[vi.index] ?: continue
                visibleTops[dIdx] = vi.offset.toFloat() + beforePad + inlineMarginTopPx
            }
            placeFloatingDay(
                days = days,
                firstVisibleIndex = visible[0].index,
                visibleDayTopsPx = visibleTops,
                restTopPx = restTopPx,
                pillHeightPx = pillHeightPx.toFloat().coerceAtLeast(1f),
                gapPx = gapPx
            )
        }
    }

    var lastDayIndex by remember(days) { mutableIntStateOf(-1) }
    val curPlacement = placement
    if (curPlacement != null) {
        lastDayIndex = curPlacement.dayIndex
    }
    val visibleNow = awake && curPlacement != null
    val alpha by animateFloatAsState(
        targetValue = if (visibleNow) 1f else 0f,
        animationSpec = tween(durationMillis = 200),
        label = "floatingDayAlpha"
    )
    if (alpha <= 0.01f || lastDayIndex !in days.indices) return

    val activeDay = days[lastDayIndex]
    val shiftPx = curPlacement?.shiftPx ?: 0f
    val isLcd = c.look == ThemeLook.LCD
    val pillShape = c.shape(10.dp)

    // Clip slot at the top edge under the header so the incoming next day pushes the chip cleanly out of sight.
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp)
            .clipToBounds()
            .padding(top = 8.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        Surface(
            color = if (isLcd) c.bg else c.panel,
            shape = pillShape,
            border = if (isLcd) BorderStroke(1.dp, c.text) else BorderStroke(0.5.dp, c.border),
            shadowElevation = if (isLcd) 0.dp else 3.dp,
            modifier = Modifier
                .onSizeChanged { sz -> if (sz.height > 0) pillHeightPx = sz.height }
                .graphicsLayer {
                    this.alpha = alpha
                    translationY = shiftPx
                }
                .then(
                    if (visibleNow) {
                        Modifier.clickable {
                            awake = false
                            onTapDay(lastDayIndex)
                        }
                    } else {
                        Modifier
                    }
                )
        ) {
            Text(
                text = activeDay.label,
                color = c.textMuted,
                fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
    }
}

/**
 * Bottom sheet "Перейти к дню" opened by tapping the floating or inline chat date chip
 * (1-to-1 with `ChatView.tsx#pickDay` & `Menu.tsx#Sheet`).
 * Lists all chat days newest-first with exact Russian message counts and marks the current day.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatDaysSheet(
    days: List<ChatDay>,
    currentDayIndex: Int,
    onSelectDay: (ChatDay) -> Unit,
    onDismiss: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val maxListH = (LocalConfiguration.current.screenHeightDp * 0.62f).dp
    val reversedDays = remember(days) { days.asReversed() }
    val currentId = days.getOrNull(currentDayIndex)?.id

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.elevated,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 4.dp)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(c.shape(2.dp))
                    .background(c.borderStrong)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = i18n("chats.chat.toDay"),
                color = c.text,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 2.dp)
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxListH)
                    .clip(c.shape(12.dp))
                    .background(c.panel)
                    .border(1.dp, c.border, c.shape(12.dp))
            ) {
                LazyColumn(modifier = Modifier.fillMaxWidth()) {
                    items(
                        items = reversedDays,
                        key = { "${it.id}_${it.dayBucket}" }
                    ) { day ->
                        val isCurrent = currentId != null && day.id == currentId
                        val countLabel = i18n("chats.chat.dayCount", count = day.count)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectDay(day) }
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = day.label,
                                    color = c.text,
                                    fontSize = 14.5.sp,
                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = countLabel,
                                    color = c.textMuted,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (isCurrent) {
                                OmmeshIcon(
                                    imageVector = OmmeshIcons.Check,
                                    tint = c.accent,
                                    size = 18.dp
                                )
                            }
                        }
                        if (day.id != reversedDays.lastOrNull()?.id) {
                            Box(modifier = Modifier.padding(horizontal = 14.dp)) {
                                OmmeshRowDivider()
                            }
                        }
                    }
                }
            }
        }
    }
}
