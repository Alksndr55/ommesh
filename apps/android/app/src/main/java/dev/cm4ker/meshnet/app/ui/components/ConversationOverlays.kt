package dev.cm4ker.meshnet.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.MessageDirection
import dev.cm4ker.meshnet.app.model.MessageEcho
import dev.cm4ker.meshnet.app.model.MessageRecord
import dev.cm4ker.meshnet.app.model.MessageStatus
import dev.cm4ker.meshnet.app.model.ReactionRecord
import dev.cm4ker.meshnet.app.model.RemovedContactRecord
import dev.cm4ker.meshnet.app.model.isOwnReaction
import dev.cm4ker.meshnet.app.routing.SignalQuality
import dev.cm4ker.meshnet.app.routing.candidatesOfHash
import dev.cm4ker.meshnet.app.routing.snrQuality
import dev.cm4ker.meshnet.app.text.AssembledGroup
import dev.cm4ker.meshnet.app.text.ComposerFormatChoice
import dev.cm4ker.meshnet.app.text.LocalOmmeshLang
import dev.cm4ker.meshnet.app.text.MultipartAssemblyStatus
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.app.text.SharedDomainText
import dev.cm4ker.meshnet.app.text.i18n
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import dev.cm4ker.meshnet.app.ui.theme.ThemeLook
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max

/* ============================================================================
 * 1. Pure Message Spread, Route Parsing, Unread & Tech Helpers
 * ============================================================================ */

@Immutable
data class SpreadFirstHop(
    val hash: String,
    val snr: Double?
)

@Immutable
data class MessageSpread(
    val first: List<SpreadFirstHop>,
    val further: List<String>,
    val farthest: Int,
    val chains: List<List<String>>
)

/**
 * Exact 1-to-1 port of `apps/web/src/lib/echoes.ts#spreadOf`:
 * separates direct first-hop repeaters (loudest first) from deeper relays and multi-hop chains.
 */
fun computeMessageSpread(echoes: List<MessageEcho>): MessageSpread {
    val first = LinkedHashMap<String, Double?>()
    val further = ArrayList<String>()
    val chains = ArrayList<List<String>>()
    var farthest = 0
    for (echo in echoes) {
        val path = if (echo.path.isNotEmpty()) {
            echo.path
        } else {
            parseRouteHashes(echo.pathHex).orEmpty()
        }
        val head = path.firstOrNull() ?: continue
        val rest = if (path.size > 1) path.subList(1, path.size) else emptyList()
        if (!first.containsKey(head)) first[head] = null
        if (rest.isEmpty()) {
            val prev = first[head]
            first[head] = if (prev == null) echo.snr else max(prev, echo.snr)
        } else {
            chains.add(path)
        }
        for (h in rest) {
            if (h !in further) further.add(h)
        }
        if (path.size > farthest) farthest = path.size
    }
    val sortedFirst = first.entries
        .map { (h, s) -> SpreadFirstHop(h, s) }
        .sortedByDescending { it.snr ?: Double.NEGATIVE_INFINITY }
    val onlyFurther = further.filter { !first.containsKey(it) }
    return MessageSpread(
        first = sortedFirst,
        further = onlyFurther,
        farthest = farthest,
        chains = chains
    )
}

/**
 * Parses `MessageRecord.routeHex`:
 * - `null` -> `null` (route unknown)
 * - `""` -> `emptyList()` (0-hop direct)
 * - `"ab cd"` -> `listOf("ab", "cd")`
 */
fun parseRouteHashes(routeHex: String?): List<String>? {
    if (routeHex == null) return null
    val trimmed = routeHex.trim()
    if (trimmed.isEmpty()) return emptyList()
    return trimmed.split(Regex("\\s+")).map { it.lowercase(Locale.US) }.filter { it.isNotEmpty() }
}

/**
 * Finds the index of the first unread INCOMING message matching Web's unread divider logic:
 * walks backward from the end counting only `MessageDirection.IN` messages.
 */
fun firstUnreadIncomingIndex(messages: List<MessageRecord>, unreadCount: Int): Int {
    if (unreadCount <= 0 || messages.isEmpty()) return -1
    var remaining = unreadCount
    var found = -1
    for (i in messages.lastIndex downTo 0) {
        if (messages[i].direction == MessageDirection.IN) {
            found = i
            remaining--
            if (remaining <= 0) break
        }
    }
    return found
}

/** Formats remaining milliseconds as `M:SS` matching `ChatView.tsx#countdown`. */
fun formatRetryCountdown(remainingMs: Long): String {
    val seconds = max(0L, ceil(remainingMs / 1000.0).toLong())
    val m = seconds / 60L
    val s = seconds % 60L
    return "$m:${s.toString().padStart(2, '0')}"
}

/** Exact port of `ChatView.tsx#techOf` (SNR + hops for incoming, flood for outgoing). */
fun formatTechLabel(msg: MessageRecord, lang: String = OmmeshI18n.currentLang): String {
    if (msg.direction == MessageDirection.IN) {
        val bits = ArrayList<String>(2)
        if (msg.snr != null) {
            val signed = String.format(Locale.US, "%+.1f", msg.snr)
            bits.add(OmmeshI18n.t("chats.chat.snr", "value" to signed, lang = lang))
        }
        if (msg.hops != null) {
            bits.add(
                if (msg.hops == 0) OmmeshI18n.t("chats.chat.direct", lang = lang)
                else OmmeshI18n.t("chats.chat.hops", count = msg.hops, lang = lang)
            )
        }
        return bits.joinToString(" · ")
    }
    return if (msg.flood) OmmeshI18n.t("chats.chat.flood", lang = lang) else ""
}

/** Formats multi-selected messages for clipboard/share matching `ChatPick` / `messagePick.ts`. */
fun formatPickedMessagesCopy(
    pickedMessages: List<MessageRecord>,
    isChannel: Boolean,
    peerTitle: String,
    selfName: String?,
    readCyrillic: Boolean,
    lang: String = OmmeshI18n.currentLang
): String {
    if (pickedMessages.isEmpty()) return ""
    fun decode(raw: String): String =
        if (readCyrillic) SharedDomainText.decodeLookalikes(raw) else raw
    if (pickedMessages.size == 1) {
        return decode(pickedMessages[0].text)
    }
    val dayFmt = SimpleDateFormat("dd.MM.yyyy", if (lang == "ru") Locale.forLanguageTag("ru") else Locale.US)
    val timeFmt = SimpleDateFormat("HH:mm", Locale.US)
    return pickedMessages.joinToString("\n\n") { m ->
        val author = when {
            m.direction == MessageDirection.OUT -> selfName?.ifBlank { null } ?: OmmeshI18n.t("chats.pick.you", lang = lang)
            !m.senderName.isNullOrBlank() -> m.senderName
            !isChannel -> peerTitle
            else -> "?"
        }
        val tsMs = if (m.timestamp > 0L) m.timestamp * 1000L else m.receivedAt
        val d = Date(tsMs)
        val head = OmmeshI18n.t(
            "chats.pick.copyHead",
            "name" to author,
            "day" to dayFmt.format(d),
            "time" to timeFmt.format(d),
            lang = lang
        )
        "$head\n${decode(m.text)}"
    }
}

/** Also covers queue errors persisted by earlier Rust clients. */
internal fun transmissionNoticeKey(status: MessageStatus, error: String?): String? = when (status) {
    MessageStatus.QUEUED -> "chats.status.queuedTitle"
    MessageStatus.SENDING -> "chats.details.waitingTx"
    MessageStatus.FAILED -> when (error) {
        "Очередь радио заполнена" -> "common.error.queueFull"
        "Не передано: эфир не освободился за 60 секунд" -> "common.error.queueExpired"
        "Радио не смогло передать сообщение" -> "common.error.queueFailed"
        "Статус передачи неизвестен", "Interrupted before send completed" -> "common.error.queueUnknown"
        "Радио отключилось: статус передачи неизвестен" -> "common.error.queueDisconnected"
        else -> null
    }
    else -> null
}

/** True when an outgoing message is actively running an automatic retry loop. */
fun isMessageRetryLooping(msg: MessageRecord): Boolean =
    msg.direction == MessageDirection.OUT &&
        msg.maxAttempts > 1 &&
        (msg.nextRetryAt != null || (msg.attempt + 1 < msg.maxAttempts &&
            msg.status in setOf(MessageStatus.SENDING, MessageStatus.SENT, MessageStatus.QUEUED, MessageStatus.UNCONFIRMED, MessageStatus.UNHEARD)))

/** True when an outgoing direct message is in its active send-tries cycle (shows `made/total` beside time). */
fun isDirectMessageTrying(msg: MessageRecord, isDirect: Boolean): Boolean =
    isDirect && msg.direction == MessageDirection.OUT && msg.maxAttempts > 1 && (
        isMessageRetryLooping(msg) ||
            msg.status == MessageStatus.SENDING ||
            msg.status == MessageStatus.SENT ||
            msg.status == MessageStatus.QUEUED
        )

/** True when an outgoing direct message spent/stopped its retries without an ack. */
fun isDirectMessageGaveUp(msg: MessageRecord, isDirect: Boolean): Boolean =
    isDirect && msg.direction == MessageDirection.OUT &&
        msg.status == MessageStatus.UNCONFIRMED &&
        !isDirectMessageTrying(msg, isDirect)

/* ============================================================================
 * 2. Display-List Folding for Blocked Senders (`HiddenStrip`)
 * ============================================================================ */

sealed interface ChatDisplayItem {
    val key: String

    data class MessageItem(
        val msgIndex: Int,
        val msg: MessageRecord,
        val fromHidden: Boolean
    ) : ChatDisplayItem {
        override val key: String = msg.id
    }

    data class HiddenRunItem(
        val id: String,
        val names: List<String>,
        val count: Int,
        val open: Boolean,
        val lastMsgId: String = id
    ) : ChatDisplayItem {
        override val key: String = "hidden:$id"
    }
}

/** Snapshot of a visible `LazyColumn` row used to advance the scroll-based read watermark. */
data class VisibleItemMetric(
    val index: Int,
    val offset: Int,
    val size: Int
)

/**
 * Picks the furthest message ID in [displayItems] that the reader has actually seen in the
 * viewport, driving Telegram-style scroll-based unread clearing.
 *
 * A row counts as seen when the list cannot scroll any further down (`!canScrollForward`), or
 * when enough of the row sits inside `[viewportStartOffset, viewportEndOffset]` (at least half
 * of a compact bubble, capped at a quarter of the viewport height for tall messages). Folded
 * [ChatDisplayItem.HiddenRunItem] strips advance through their [ChatDisplayItem.HiddenRunItem.lastMsgId]
 * so blocked senders never pin the unread counter.
 */
fun furthestSeenMessageIdForRead(
    displayItems: List<ChatDisplayItem>,
    visibleItems: List<VisibleItemMetric>,
    viewportStartOffset: Int,
    viewportEndOffset: Int,
    canScrollForward: Boolean
): String? {
    if (displayItems.isEmpty() || visibleItems.isEmpty()) return null
    val viewportHeight = (viewportEndOffset - viewportStartOffset).coerceAtLeast(1)
    val maxThreshold = (viewportHeight / 4).coerceAtLeast(1)
    var bestIndex = -1
    for (vi in visibleItems) {
        if (vi.index !in displayItems.indices) continue
        val seen = !canScrollForward || run {
            val threshold = minOf((vi.size / 2).coerceAtLeast(1), maxThreshold)
            vi.offset + threshold <= viewportEndOffset
        }
        if (seen && vi.index > bestIndex) {
            bestIndex = vi.index
        }
    }
    if (bestIndex < 0) return null
    if (!canScrollForward && bestIndex == displayItems.lastIndex) {
        return when (val last = displayItems[bestIndex]) {
            is ChatDisplayItem.MessageItem -> last.msg.id
            is ChatDisplayItem.HiddenRunItem -> last.lastMsgId
        }
    }
    for (idx in bestIndex downTo 0) {
        when (val item = displayItems[idx]) {
            is ChatDisplayItem.MessageItem -> {
                if (item.msg.direction == MessageDirection.IN) return item.msg.id
            }
            is ChatDisplayItem.HiddenRunItem -> return item.lastMsgId
        }
    }
    return null
}

/**
 * Folds consecutive blocked-sender messages into collapsible `HiddenRunItem` strips (`ChatView.tsx#HiddenStrip`).
 * When a run's `id` is in [unfoldedRunIds], its messages appear right below the strip marked `fromHidden = true`.
 */
fun buildChatDisplayItems(
    messages: List<MessageRecord>,
    isBlocked: (MessageRecord) -> Boolean,
    unfoldedRunIds: Set<String>
): List<ChatDisplayItem> {
    if (messages.isEmpty()) return emptyList()
    val out = ArrayList<ChatDisplayItem>(messages.size)
    var i = 0
    while (i < messages.size) {
        val m = messages[i]
        if (!isBlocked(m)) {
            out.add(ChatDisplayItem.MessageItem(msgIndex = i, msg = m, fromHidden = false))
            i++
            continue
        }
        val start = i
        val names = ArrayList<String>(4)
        while (i < messages.size && isBlocked(messages[i])) {
            val n = messages[i].senderName?.ifBlank { null }
            if (n != null && n !in names) names.add(n)
            i++
        }
        val runId = messages[start].id
        val open = runId in unfoldedRunIds
        out.add(
            ChatDisplayItem.HiddenRunItem(
                id = runId,
                names = names,
                count = i - start,
                open = open,
                lastMsgId = messages[i - 1].id
            )
        )
        if (open) {
            for (j in start until i) {
                out.add(ChatDisplayItem.MessageItem(msgIndex = j, msg = messages[j], fromHidden = true))
            }
        }
    }
    return out
}

@Composable
fun HiddenSenderStrip(
    run: ChatDisplayItem.HiddenRunItem,
    onToggle: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    val namesStr = run.names.joinToString(", ")
    val shape = c.shape(14.dp)
    Row(
        modifier = modifier
            .padding(start = 34.dp, top = 4.dp, bottom = 4.dp)
            .clip(shape)
            .background(c.panel.copy(alpha = 0.85f))
            .border(1.dp, c.borderStrong, shape)
            .clickable { onToggle(run.id) }
            .padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        OmmeshIcon(OmmeshIcons.Block, tint = c.textMuted, size = 13.dp)
        Text(
            text = if (run.open) {
                i18n("chats.blocked.fold", "names" to namesStr)
            } else {
                i18n("chats.blocked.strip", "names" to namesStr, "count" to run.count)
            },
            color = c.textMuted,
            fontSize = 11.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/* ============================================================================
 * 3. Exhaustive BubbleMetaRow (All 7 MessageStatus + Echo Count + Retry Spin)
 *    & UnrelayedBubbleStrip (Countdown + Stop / Dual Retry / Error)
 * ============================================================================ */

private val META_TEXT_STYLE = TextStyle(
    fontSize = 11.sp,
    lineHeight = 13.sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.None
    )
)

@Composable
fun BubbleMetaRow(
    timeStr: String,
    isOut: Boolean,
    status: MessageStatus,
    faintColor: Color,
    accentColor: Color,
    dangerColor: Color,
    modifier: Modifier = Modifier,
    echoCount: Int = 0,
    attempt: Int = 0,
    maxAttempts: Int = 0,
    nextRetryAt: Long? = null,
    isDirectTrying: Boolean = false,
    hideOutStatus: Boolean = false,
    partsBadgeText: String? = null,
    partsBadgeBg: Color = Color.Transparent,
    partsBadgeColor: Color = faintColor
) {
    val c = LocalOmmeshColors.current
    val spinTransition = if (isDirectTrying && nextRetryAt != null) {
        rememberInfiniteTransition(label = "retrySpin")
    } else null
    val spinAngle = spinTransition?.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "retryAngle"
    )?.value ?: 0f

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (!partsBadgeText.isNullOrEmpty()) {
            Box(
                modifier = Modifier
                    .clip(c.shape(7.dp))
                    .background(partsBadgeBg)
                    .padding(horizontal = 5.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = partsBadgeText,
                    color = partsBadgeColor,
                    fontSize = 10.sp,
                    lineHeight = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        if (timeStr.isNotEmpty()) {
            Text(text = timeStr, color = faintColor, style = META_TEXT_STYLE)
        }
        if (isOut && !hideOutStatus) {
            if (isDirectTrying && maxAttempts > 1) {
                val made = (attempt + 1).coerceIn(1, maxAttempts)
                val waiting = nextRetryAt == null && made < maxAttempts
                Text(
                    text = "$made/$maxAttempts",
                    color = faintColor,
                    style = META_TEXT_STYLE.copy(fontFeatureSettings = "tnum")
                )
                OmmeshIcon(
                    imageVector = if (waiting) OmmeshIcons.LinkOff else OmmeshIcons.Refresh,
                    tint = faintColor,
                    size = 11.dp,
                    modifier = if (!waiting) Modifier.rotate(spinAngle) else Modifier
                )
            } else {
                when (status) {
                    MessageStatus.QUEUED -> {
                        OmmeshIcon(OmmeshIcons.Clock, tint = faintColor, size = 12.dp)
                        Text(
                            text = i18n("chats.status.queued"),
                            color = faintColor,
                            style = META_TEXT_STYLE
                        )
                    }
                    MessageStatus.SENDING -> {
                        OmmeshIcon(OmmeshIcons.Clock, tint = faintColor, size = 12.dp)
                    }
                    MessageStatus.SENT, MessageStatus.UNCONFIRMED -> {
                        if (echoCount > 0) {
                            OmmeshIcon(OmmeshIcons.DoubleCheck, tint = accentColor, size = 14.dp)
                            Text(
                                text = echoCount.toString(),
                                color = accentColor,
                                style = META_TEXT_STYLE.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    fontFeatureSettings = "tnum"
                                )
                            )
                        } else {
                            OmmeshIcon(OmmeshIcons.Check, tint = faintColor, size = 13.dp)
                        }
                    }
                    MessageStatus.DELIVERED -> {
                        OmmeshIcon(OmmeshIcons.DoubleCheck, tint = accentColor, size = 14.dp)
                        if (echoCount > 0) {
                            Text(
                                text = echoCount.toString(),
                                color = accentColor,
                                style = META_TEXT_STYLE.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    fontFeatureSettings = "tnum"
                                )
                            )
                        }
                    }
                    MessageStatus.UNHEARD -> {
                        OmmeshIcon(OmmeshIcons.Alert, tint = dangerColor, size = 13.dp)
                    }
                    MessageStatus.FAILED -> {
                        OmmeshIcon(OmmeshIcons.Alert, tint = dangerColor, size = 13.dp)
                    }
                }
            }
        }
    }
}

/**
 * Bottom action/status strip inside outgoing bubbles for:
 * - Active auto-retry loop (live 1s `M:SS` countdown + Stop button),
 * - Channel `UNHEARD` dual strip (`Send again` | `Keep trying`),
 * - DM `UNCONFIRMED` gave-up (`No answer on N tries · Send again`),
 * - `FAILED` error bar with Retry tap.
 */
@Composable
fun UnrelayedBubbleStrip(
    msg: MessageRecord,
    isDirect: Boolean,
    dangerColor: Color,
    mutedColor: Color,
    onRetryOnce: () -> Unit,
    onKeepTrying: () -> Unit,
    onCancelRetry: () -> Unit
) {
    val looping = isMessageRetryLooping(msg)
    val needsClock = looping && msg.nextRetryAt != null
    var nowMs by remember(msg.id, needsClock) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(msg.id, needsClock) {
        if (!needsClock) return@LaunchedEffect
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1_000L)
        }
    }

    HorizontalDivider(
        color = dangerColor.copy(alpha = 0.32f),
        thickness = 1.dp
    )

    // Channel UNHEARD (not looping): dual strip — "Again" | "Keep trying"
    if (!looping && !isDirect && msg.status == MessageStatus.UNHEARD) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 34.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onRetryOnce)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)
            ) {
                OmmeshIcon(OmmeshIcons.Send, tint = dangerColor, size = 12.dp)
                Text(
                    text = i18n("chats.strip.again"),
                    color = dangerColor,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(22.dp)
                    .background(dangerColor.copy(alpha = 0.25f))
            )
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onKeepTrying)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally)
            ) {
                OmmeshIcon(OmmeshIcons.Refresh, tint = dangerColor, size = 12.dp)
                Text(
                    text = i18n("chats.message.keepTrying"),
                    color = dangerColor,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        return
    }

    // Active retry loop (countdown + Stop button)
    if (looping) {
        val made = (msg.attempt + 1).coerceIn(1, msg.maxAttempts.coerceAtLeast(1))
        val total = msg.maxAttempts.coerceAtLeast(made)
        val waitingRadio = msg.nextRetryAt == null && msg.status != MessageStatus.SENDING
        val label = when {
            waitingRadio -> i18n("chats.strip.waiting", "made" to made, "total" to total)
            msg.status == MessageStatus.SENDING -> i18n("chats.strip.sending", "made" to made, "total" to total)
            else -> i18n(
                "chats.strip.next",
                "made" to made,
                "total" to total,
                "time" to formatRetryCountdown((msg.nextRetryAt ?: nowMs) - nowMs)
            )
        }
        val stripTint = if (isDirect) mutedColor else dangerColor
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onCancelRetry)
                .padding(horizontal = 11.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OmmeshIcon(
                imageVector = if (waitingRadio) OmmeshIcons.LinkOff else OmmeshIcons.Refresh,
                tint = stripTint,
                size = 12.dp
            )
            Text(
                text = label,
                color = stripTint,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                style = TextStyle(fontFeatureSettings = "tnum"),
                modifier = Modifier.weight(1f)
            )
            OmmeshIcon(
                imageVector = OmmeshIcons.Stop,
                tint = stripTint,
                size = 13.dp
            )
        }
        return
    }

    // Gave up UNCONFIRMED or FAILED
    val failure = transmissionNoticeKey(msg.status, msg.error)
    val label = when {
        msg.status == MessageStatus.FAILED && failure != null -> i18n(failure)
        msg.status == MessageStatus.FAILED && !msg.error.isNullOrBlank() -> msg.error
        msg.status == MessageStatus.FAILED -> i18n("chats.status.failed") + " " + i18n("chats.message.retry")
        else -> i18n("chats.strip.noAnswer", count = (msg.attempt + 1).coerceAtLeast(1))
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onRetryOnce)
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        OmmeshIcon(OmmeshIcons.Alert, tint = dangerColor, size = 13.dp)
        Text(
            text = label,
            color = dangerColor,
            fontSize = 11.5.sp,
            lineHeight = 15.sp,
            modifier = Modifier.weight(1f)
        )
    }
}

/* ============================================================================
 * 4. Full MessageDetails Sheet (`apps/web/src/components/MessageDetails.tsx`)
 * ============================================================================ */

private val DETAIL_CLOCK_FMT = object : ThreadLocal<SimpleDateFormat>() {
    override fun initialValue(): SimpleDateFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
}

private fun detailDateClock(ms: Long, lang: String): String {
    val fmt = SimpleDateFormat("d MMM yyyy, HH:mm:ss", if (lang == "ru") Locale.forLanguageTag("ru") else Locale.US)
    return fmt.format(Date(ms))
}

private fun isSameLocalDay(aMs: Long, bMs: Long): Boolean {
    if (aMs <= 0L || bMs <= 0L) return true
    val ca = Calendar.getInstance().apply { timeInMillis = aMs }
    val cb = Calendar.getInstance().apply { timeInMillis = bMs }
    return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR) &&
        ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MessageDetailsSheet(
    msg: MessageRecord,
    peerName: String,
    isChannel: Boolean,
    contacts: List<ContactRecord>,
    reactions: List<UiReactionGroup>,
    readCyrillic: Boolean,
    onOpenContactProfile: ((String) -> Unit)?,
    onRetryMessage: (String, Boolean) -> Unit,
    onCopyText: (String) -> Unit,
    onDismiss: () -> Unit,
    assembly: AssembledGroup? = null,
    partRecords: List<MessageRecord> = emptyList()
) {
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val isOut = msg.direction == MessageDirection.OUT
    var pickedHash by remember(msg.id) { mutableStateOf<String?>(null) }
    var spreadExpanded by remember(msg.id) { mutableStateOf(false) }
    var copiesExpanded by remember(msg.id) { mutableStateOf(false) }

    val routeHashes = remember(msg.routeHex) { parseRouteHashes(msg.routeHex) }
    val spread = remember(msg.echoes) { computeMessageSpread(msg.echoes) }
    val packedBytes = remember(msg.text) { msg.text.toByteArray(Charsets.UTF_8).size }
    val originalBytes = remember(msg.original, msg.text) {
        val orig = msg.original
        if (!orig.isNullOrEmpty() && orig != msg.text) orig.toByteArray(Charsets.UTF_8).size else null
    }
    val ambiguousCandidates = remember(pickedHash, contacts) {
        val h = pickedHash ?: return@remember emptyList()
        candidatesOfHash(h, contacts)
    }

    @Composable
    fun SnrText(snr: Double?) {
        if (snr == null) {
            Text("—", color = c.textFaint, fontSize = 12.5.sp, fontFamily = FontFamily.Monospace)
            return
        }
        val tone = when (snrQuality(snr)) {
            SignalQuality.GOOD -> c.success
            SignalQuality.FAIR -> c.warning
            SignalQuality.WEAK -> c.danger
        }
        val num = String.format(Locale.US, "%+.1f", snr)
        Text(
            text = "$num ${i18n("chats.details.db")}",
            color = tone,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace
        )
    }

    @Composable
    fun RelayChip(hash: String) {
        val matches = remember(hash, contacts) { candidatesOfHash(hash, contacts) }
        val chipShape = c.shape(6.dp)
        when {
            matches.size == 1 -> {
                val contact = matches[0]
                val label = contact.name.ifBlank { contact.publicKey.take(6) }
                Row(
                    modifier = Modifier
                        .clip(chipShape)
                        .background(c.panel)
                        .border(1.dp, c.border, chipShape)
                        .clickable {
                            onDismiss()
                            onOpenContactProfile?.invoke(contact.publicKey)
                        }
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(label, color = c.accent, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    Text(hash, color = c.textFaint, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                }
            }
            matches.size > 1 -> {
                val selected = pickedHash == hash
                Row(
                    modifier = Modifier
                        .clip(chipShape)
                        .background(if (selected) c.accentSubtle else c.panel)
                        .border(1.dp, if (selected) c.accent else c.borderStrong, chipShape)
                        .clickable { pickedHash = if (selected) null else hash }
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "$hash?",
                        color = if (selected) c.accent else c.text,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            else -> {
                Box(
                    modifier = Modifier
                        .clip(chipShape)
                        .background(c.panel)
                        .padding(horizontal = 7.dp, vertical = 3.dp)
                ) {
                    Text(hash, color = c.textMuted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }

    @Composable
    fun HopChainRow(from: String, hashes: List<String>, to: String) {
        val endShape = c.shape(6.dp)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
            itemVerticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .clip(endShape)
                    .background(c.hover)
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            ) {
                Text(from, color = c.text, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
            }
            hashes.forEach { hash ->
                Text("›", color = c.textFaint, fontSize = 13.sp)
                RelayChip(hash)
            }
            Text("›", color = c.textFaint, fontSize = 13.sp)
            Box(
                modifier = Modifier
                    .clip(endShape)
                    .background(c.hover)
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            ) {
                Text(to, color = c.text, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
            }
        }
    }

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
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = i18n("chats.message.travelled"),
                color = c.text,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold
            )

            // An accepted send may still be waiting for airtime. Show a route only after TX.
            val notice = if (isOut) transmissionNoticeKey(msg.status, msg.error) else null
            val pendingOrFailed = notice != null || (isOut && msg.status == MessageStatus.FAILED)
            val channelHold = msg.error?.takeIf { isOut && isChannel && msg.status == MessageStatus.QUEUED }
            when {
                channelHold != null -> Text(channelHold, color = c.textMuted, fontSize = 13.5.sp)
                pendingOrFailed -> Text(
                    text = if (notice != null) i18n(notice) else msg.error ?: i18n("chats.status.failed"),
                    color = if (msg.status == MessageStatus.FAILED) c.danger else c.textMuted,
                    fontSize = 13.5.sp
                )
                assembly != null && partRecords.isNotEmpty() -> {
                    val recById = remember(partRecords) { partRecords.associateBy { it.id } }
                    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }
                    val leadText = if (assembly.status == MultipartAssemblyStatus.COMPLETE) {
                        i18n("chats.multipart.detailsComplete", "total" to assembly.total)
                    } else {
                        i18n("chats.multipart.detailsPartial", "received" to assembly.received, "total" to assembly.total)
                    }
                    Text(
                        text = leadText,
                        color = c.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        assembly.parts.forEach { part ->
                            val rec = recById[part.messageId]
                            val firstEcho = rec?.echoes?.firstOrNull()
                            val path = remember(firstEcho) {
                                firstEcho?.let { e ->
                                    if (e.path.isNotEmpty()) e.path else parseRouteHashes(e.pathHex).orEmpty()
                                }.orEmpty()
                            }
                            val snr = firstEcho?.snr ?: rec?.snr
                            val outOfOrder = part.arrivalOrder != part.index
                            val rowShape = c.shape(8.dp)
                            val idxShape = c.shape(6.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(rowShape)
                                    .background(c.bg)
                                    .border(1.dp, c.border, rowShape)
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(idxShape)
                                        .background(if (outOfOrder) c.warning.copy(alpha = 0.16f) else c.accent.copy(alpha = 0.14f))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = "${part.index}/${assembly.total}",
                                        color = if (outOfOrder) c.warning else c.accent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    if (path.isNotEmpty()) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                            itemVerticalAlignment = Alignment.CenterVertically
                                        ) {
                                            path.forEachIndexed { j, h ->
                                                if (j > 0) Text("›", color = c.textFaint, fontSize = 12.sp)
                                                RelayChip(h)
                                            }
                                        }
                                    } else if (rec != null && (rec.hops ?: 0) > 0) {
                                        Text(
                                            text = i18n("chats.chat.hops", count = rec.hops ?: 0),
                                            color = c.textMuted,
                                            fontSize = 12.5.sp
                                        )
                                    } else {
                                        Text(
                                            text = i18n("chats.details.heardDirect"),
                                            color = c.textMuted,
                                            fontSize = 12.5.sp
                                        )
                                    }
                                    val arrTime = timeFmt.format(Date(part.receivedAtMs))
                                    val orderText = i18n("chats.multipart.arrivedOrder", "order" to part.arrivalOrder)
                                    Text(
                                        text = "$arrTime · $orderText",
                                        color = c.textFaint,
                                        fontSize = 11.sp
                                    )
                                }
                                SnrText(snr)
                            }
                        }
                    }
                }
                isOut && isChannel -> {
                    if (spread.first.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = i18n("chats.details.heardYou"),
                                color = c.text,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "· ${i18n("chats.details.repeaters", count = spread.first.size)}",
                                color = c.textMuted,
                                fontSize = 13.5.sp
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            spread.first.forEach { hop ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    RelayChip(hop.hash)
                                    SnrText(hop.snr)
                                }
                            }
                        }
                        if (spread.further.isNotEmpty()) {
                            Row(
                                modifier = Modifier
                                    .clip(c.shape(6.dp))
                                    .clickable { spreadExpanded = !spreadExpanded }
                                    .padding(vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = i18n("chats.details.wentOn", "count" to spread.further.size),
                                    color = c.accent,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "· ${i18n("chats.details.hopsOut", count = spread.farthest)} ${if (spreadExpanded) "▴" else "›"}",
                                    color = c.textMuted,
                                    fontSize = 13.sp
                                )
                            }
                            if (spreadExpanded) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    spread.chains.forEach { chain ->
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                            itemVerticalAlignment = Alignment.CenterVertically
                                        ) {
                                            chain.forEachIndexed { j, h ->
                                                if (j > 0) Text("›", color = c.textFaint, fontSize = 12.sp)
                                                RelayChip(h)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        // Unheard / Trying on channel
                        val looping = isMessageRetryLooping(msg)
                        when {
                            looping -> {
                                val made = (msg.attempt + 1).coerceIn(1, msg.maxAttempts.coerceAtLeast(1))
                                Text(
                                    text = i18n("chats.details.tryingAgain", "made" to made, "total" to msg.maxAttempts),
                                    color = c.text,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = i18n(if (msg.nextRetryAt == null) "chats.details.waitingRadio" else "chats.details.stopsAtFirst"),
                                    color = c.textMuted,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp
                                )
                            }
                            msg.status == MessageStatus.UNHEARD -> {
                                Text(
                                    text = if (msg.maxAttempts > 1) {
                                        i18n("chats.details.triesNone", count = msg.maxAttempts)
                                    } else {
                                        i18n("chats.details.noRepeater20")
                                    },
                                    color = c.text,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = i18n("chats.details.mayHaveIt"),
                                    color = c.textMuted,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp
                                )
                            }
                            else -> {
                                Text(
                                    text = i18n("chats.details.noRepeater"),
                                    color = c.textMuted,
                                    fontSize = 13.5.sp,
                                    lineHeight = 19.sp
                                )
                            }
                        }
                    }
                }
                isOut -> {
                    // Outgoing DM / Room
                    when {
                        msg.flood && routeHashes != null -> {
                            Text(
                                text = i18n("chats.details.floodedRoute"),
                                color = c.text,
                                fontSize = 13.5.sp,
                                lineHeight = 19.sp
                            )
                            HopChainRow(i18n("chats.details.you"), routeHashes, peerName)
                        }
                        msg.flood -> {
                            val tail = if (msg.status == MessageStatus.DELIVERED) {
                                i18n("chats.details.noRouteBack")
                            } else {
                                i18n("chats.details.routeComesBack")
                            }
                            Text(
                                text = "${i18n("chats.details.floodedNoRoute")} $tail",
                                color = c.text,
                                fontSize = 13.5.sp,
                                lineHeight = 19.sp
                            )
                        }
                        routeHashes != null -> {
                            Text(
                                text = i18n("chats.details.sentAlong"),
                                color = c.textMuted,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                            HopChainRow(i18n("chats.details.you"), routeHashes, peerName)
                        }
                        !msg.error.isNullOrBlank() -> {
                            Text(msg.error, color = c.danger, fontSize = 13.5.sp, lineHeight = 19.sp)
                        }
                        else -> {
                            Text(
                                text = i18n("chats.details.routeUnknown"),
                                color = c.textMuted,
                                fontSize = 13.5.sp
                            )
                        }
                    }
                }
                msg.echoes.isNotEmpty() -> {
                    // Incoming with echoes (Arrived)
                    val first = msg.echoes.first()
                    val rest = msg.echoes.drop(1)
                    val firstPath = if (first.path.isNotEmpty()) first.path else parseRouteHashes(first.pathHex).orEmpty()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        FlowRow(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            itemVerticalAlignment = Alignment.CenterVertically
                        ) {
                            if (firstPath.isEmpty()) {
                                Text(i18n("chats.details.heardDirect"), color = c.textMuted, fontSize = 13.5.sp)
                            } else {
                                Text(i18n("chats.details.cameVia"), color = c.textMuted, fontSize = 13.sp)
                                firstPath.forEachIndexed { j, h ->
                                    if (j > 0) Text("›", color = c.textFaint, fontSize = 12.sp)
                                    RelayChip(h)
                                }
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        SnrText(first.snr)
                    }
                    if (rest.isNotEmpty()) {
                        Text(
                            text = "${i18n("chats.details.moreCopies", count = rest.size)} ${if (copiesExpanded) "▴" else "›"}",
                            color = c.accent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(c.shape(6.dp))
                                .clickable { copiesExpanded = !copiesExpanded }
                                .padding(vertical = 3.dp)
                        )
                        if (copiesExpanded) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                rest.forEach { echo ->
                                    val p = if (echo.path.isNotEmpty()) echo.path else parseRouteHashes(echo.pathHex).orEmpty()
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        FlowRow(
                                            modifier = Modifier.weight(1f),
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                            itemVerticalAlignment = Alignment.CenterVertically
                                        ) {
                                            if (p.isEmpty()) {
                                                Text(i18n("chats.details.heardDirect"), color = c.textMuted, fontSize = 13.sp)
                                            } else {
                                                p.forEachIndexed { j, h ->
                                                    if (j > 0) Text("›", color = c.textFaint, fontSize = 12.sp)
                                                    RelayChip(h)
                                                }
                                            }
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        SnrText(echo.snr)
                                    }
                                }
                            }
                        }
                    }
                }
                msg.hops == null -> {
                    Text(
                        text = i18n("chats.details.directRoute"),
                        color = c.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = i18n("chats.details.directRouteWhy"),
                        color = c.textMuted,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                }
                else -> {
                    Text(
                        text = i18n("chats.details.routeUnknown"),
                        color = c.text,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = i18n("chats.details.hopCountOnly", "hops" to msg.hops),
                        color = c.textMuted,
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                }
            }

            // Ambiguous hash candidates expansion (`chats.details.couldBe`)
            if (!pendingOrFailed && pickedHash != null && ambiguousCandidates.size > 1) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(c.shape(8.dp))
                        .background(c.panel)
                        .border(1.dp, c.border, c.shape(8.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = i18n("chats.details.couldBe", "hash" to pickedHash!!, count = ambiguousCandidates.size),
                        color = c.textMuted,
                        fontSize = 12.5.sp
                    )
                    ambiguousCandidates.forEach { cand ->
                        val heardMs = if (cand.heardAtSecs > 0L) cand.heardAtSecs * 1000L else null
                        Text(
                            text = i18n(
                                "chats.details.candidate",
                                "name" to cand.name.ifBlank { cand.publicKey.take(6) },
                                "time" to formatAgoMs(heardMs)
                            ),
                            color = c.accent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(c.shape(4.dp))
                                .clickable {
                                    onDismiss()
                                    onOpenContactProfile?.invoke(cand.publicKey)
                                }
                                .padding(vertical = 2.dp)
                        )
                    }
                }
            }

            // Reactions with reactors
            if (reactions.isNotEmpty()) {
                val youWord = i18n("chats.details.you")
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    reactions.forEach { group ->
                        val who = buildList {
                            if (group.mine) add(youWord)
                            addAll(group.names)
                        }.joinToString(", ")
                        Text(
                            text = "${group.emoji}  $who",
                            color = c.textMuted,
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                    }
                }
            }

            // Facts line (bytes, original lookalike bytes, RTT, attempts, sent/received timestamps)
            val bytesStr = i18n("chats.details.bytes", count = packedBytes)
            val bytesWithOrig = if (originalBytes != null) {
                "$bytesStr · ${i18n("chats.details.lookalikes", count = originalBytes)}"
            } else {
                bytesStr
            }
            val facts = if (isOut) {
                buildList {
                    add(bytesWithOrig)
                    if (pendingOrFailed) return@buildList
                    val sentMs = if (msg.sentAt > 0L) msg.sentAt else if (msg.timestamp > 0L) msg.timestamp * 1000L else 0L
                    if (sentMs > 0L) {
                        add(i18n("chats.details.sentAt", "time" to DETAIL_CLOCK_FMT.get()!!.format(Date(sentMs))))
                    }
                    if (msg.roundTripMs != null && msg.roundTripMs > 0L) {
                        val secs = String.format(Locale.US, "%.1f", msg.roundTripMs / 1000.0)
                        add(i18n("chats.details.ackIn", "seconds" to secs))
                    }
                    if (msg.attempt > 0 || msg.maxAttempts > 1) {
                        add(i18n("chats.details.attempts", count = msg.attempt + 1))
                    }
                }
            } else {
                buildList {
                    val sentMs = msg.timestamp * 1000L
                    val recvMs = msg.receivedAt
                    if (sentMs > 0L) {
                        if (isSameLocalDay(sentMs, recvMs)) {
                            add(i18n("chats.details.sentAt", "time" to DETAIL_CLOCK_FMT.get()!!.format(Date(sentMs))))
                        } else {
                            add(i18n("chats.details.sentOnDay", "time" to detailDateClock(sentMs, lang)))
                        }
                    }
                    if (recvMs > 0L) {
                        add(i18n("chats.details.receivedAt", "time" to DETAIL_CLOCK_FMT.get()!!.format(Date(recvMs))))
                    }
                    if (msg.snr != null) {
                        add(i18n("chats.chat.snr", "value" to String.format(Locale.US, "%+.1f", msg.snr)))
                    }
                    add(bytesWithOrig)
                }
            }
            Text(
                text = facts.joinToString(" · "),
                color = c.textFaint,
                fontSize = 12.5.sp,
                lineHeight = 18.sp
            )

            // Actions: Retry (for outgoing) + Copy
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isOut) {
                    OmmeshButton(
                        onClick = {
                            onDismiss()
                            onRetryMessage(msg.id, true)
                        },
                        variant = OmmeshButtonVariant.PRIMARY,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(i18n("chats.message.retryFlood"), color = c.accentContrast, fontSize = 13.sp)
                    }
                }
                OmmeshButton(
                    onClick = {
                        val txt = if (readCyrillic) SharedDomainText.decodeLookalikes(msg.text) else msg.text
                        onDismiss()
                        onCopyText(txt)
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(i18n("common.copy"), color = c.text, fontSize = 13.sp)
                }
            }
        }
    }
}

/* ============================================================================
 * 5. Reactions Parity (Unheard/Waiting Chips, Hold-to-Peek, HoldMenu People)
 * ============================================================================ */

@Immutable
data class UiReactionGroup(
    val emoji: String,
    val count: Int,
    val mine: Boolean,
    val names: List<String>,
    val relays: Int,
    val unheard: Boolean,
    val waiting: Boolean,
    val unread: Boolean
)

@Immutable
data class UiReactor(
    val emoji: String,
    val name: String?,
    val mine: Boolean,
    val relays: Int,
    val unheard: Boolean,
    val waiting: Boolean
)

fun groupUiReactions(
    reactions: List<ReactionRecord>,
    selfName: String?,
    isChannel: Boolean,
    isBlocked: (String) -> Boolean
): List<UiReactionGroup> {
    if (reactions.isEmpty()) return emptyList()
    val grouped = LinkedHashMap<String, MutableList<ReactionRecord>>()
    for (r in reactions) {
        val own = isOwnReaction(r, selfName)
        if (!own && isChannel && isBlocked(r.by)) continue
        grouped.getOrPut(r.emoji) { ArrayList(2) }.add(r)
    }
    return grouped.map { (emoji, list) ->
        var mine = false
        var relays = 0
        var unheard = false
        var waiting = false
        var unread = false
        val names = ArrayList<String>(list.size)
        for (r in list) {
            if (r.unread) unread = true
            if (isOwnReaction(r, selfName)) {
                mine = true
                relays = max(relays, r.relays)
                unheard = r.unheard
                waiting = isChannel && r.relays == 0 && !r.unheard
            } else if (r.by.isNotBlank() && r.by !in names) {
                names.add(r.by)
            }
        }
        UiReactionGroup(
            emoji = emoji,
            count = list.size,
            mine = mine,
            names = names,
            relays = relays,
            unheard = unheard,
            waiting = waiting,
            unread = unread
        )
    }
}

fun buildUiReactors(
    reactions: List<ReactionRecord>,
    selfName: String?,
    isChannel: Boolean,
    isBlocked: (String) -> Boolean
): List<UiReactor> {
    if (reactions.isEmpty()) return emptyList()
    val ownList = ArrayList<UiReactor>(1)
    val others = ArrayList<UiReactor>(reactions.size)
    for (r in reactions) {
        val own = isOwnReaction(r, selfName)
        if (!own && isChannel && isBlocked(r.by)) continue
        val item = UiReactor(
            emoji = r.emoji,
            name = if (own) null else r.by.ifBlank { null },
            mine = own,
            relays = if (own) r.relays else 0,
            unheard = own && r.unheard,
            waiting = own && isChannel && r.relays == 0 && !r.unheard
        )
        if (own) ownList.add(item) else others.add(item)
    }
    return ownList + others
}

private fun carriedLabel(waiting: Boolean, unheard: Boolean, relays: Int, lang: String): String? = when {
    unheard -> OmmeshI18n.t("chats.react.notRelayed", lang = lang)
    waiting -> OmmeshI18n.t("chats.react.waiting", lang = lang)
    relays > 0 -> OmmeshI18n.t("chats.react.relayed", count = relays, lang = lang)
    else -> null
}

private const val REACT_PEEK_MS = 380L

/**
 * Reaction chips row with:
 * - Unheard own chip: dashed border + `Refresh` icon; tap retries via [onRetryReaction]
 * - Waiting own channel chip: outlined border while awaiting repeater echo
 * - Hold-to-peek (380ms): invokes [onPeekChange] while finger stays down, released without toggling!
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReactionChipsRow(
    reactions: List<UiReactionGroup>,
    canReact: Boolean,
    pulseFresh: Boolean = false,
    onToggleReaction: (String) -> Unit,
    onRetryReaction: (String) -> Unit,
    onPeekChange: (UiReactionGroup?) -> Unit
) {
    val c = LocalOmmeshColors.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val latestOnToggle by rememberUpdatedState(onToggleReaction)
    val latestOnRetry by rememberUpdatedState(onRetryReaction)
    val latestOnPeek by rememberUpdatedState(onPeekChange)
    val chipShape = c.shape(12.dp)
    val cornerPx = with(density) { if (c.look == ThemeLook.LCD || c.look == ThemeLook.CLASSIC) 0f else 12.dp.toPx() }
    val dashEffect = remember(density) {
        with(density) { PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.5.dp.toPx())) }
    }

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        reactions.forEach { group ->
            key(group.emoji) {
                val latestGroup by rememberUpdatedState(group)
                val outlined = group.mine && (group.waiting || group.unheard)
                val bg = when {
                    group.unheard -> c.danger.copy(alpha = 0.12f)
                    group.waiting -> c.accentSubtle
                    group.mine -> c.accent
                    pulseFresh && group.unread -> c.accent.copy(alpha = 0.28f)
                    else -> c.accent.copy(alpha = 0.14f)
                }
                val fg = when {
                    group.unheard -> c.danger
                    group.waiting -> c.accent
                    group.mine -> c.accentContrast
                    else -> c.accent
                }

                Row(
                    modifier = Modifier
                        .heightIn(min = 24.dp)
                        .clip(chipShape)
                        .background(bg)
                        .then(
                            when {
                                group.unheard -> Modifier.drawBehind {
                                    val sw = 1.25.dp.toPx()
                                    drawRoundRect(
                                        color = c.danger,
                                        topLeft = Offset(sw / 2f, sw / 2f),
                                        size = Size(size.width - sw, size.height - sw),
                                        cornerRadius = CornerRadius(cornerPx, cornerPx),
                                        style = Stroke(width = sw, pathEffect = dashEffect)
                                    )
                                }
                                outlined -> Modifier.border(1.dp, c.accent, chipShape)
                                pulseFresh && group.unread -> Modifier.border(1.dp, c.accent, chipShape)
                                else -> Modifier
                            }
                        )
                        .then(
                            if (canReact) {
                                Modifier.pointerInput(group.emoji) {
                                    val slopPx = viewConfiguration.touchSlop
                                    awaitEachGesture {
                                        // Consuming down stops the parent bubble's combinedClickable
                                        // from opening MessageDetailsSheet on tap or firing its
                                        // long-press menu while peeking. Vertical scroll and
                                        // horizontal swipe-to-reply still see down because they use
                                        // awaitFirstDown(requireUnconsumed = false).
                                        val down = awaitFirstDown()
                                        down.consume()
                                        val startPos = down.position
                                        var peeked = false
                                        var cancelled = false
                                        val timerJob = scope.launch {
                                            delay(REACT_PEEK_MS)
                                            if (!cancelled) {
                                                peeked = true
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                latestOnPeek(latestGroup)
                                            }
                                        }
                                        try {
                                            while (true) {
                                                val event = awaitPointerEvent()
                                                val change = event.changes.firstOrNull { it.id == down.id }
                                                if (change == null) {
                                                    cancelled = true
                                                    break
                                                }
                                                if (!change.pressed) {
                                                    if (change.changedToUp()) {
                                                        change.consume()
                                                    } else {
                                                        cancelled = true
                                                    }
                                                    break
                                                }
                                                if (peeked) {
                                                    change.consume()
                                                    continue
                                                }
                                                if (
                                                    change.isConsumed ||
                                                    event.changes.count { it.pressed } > 1 ||
                                                    hypot(change.position.x - startPos.x, change.position.y - startPos.y) > slopPx
                                                ) {
                                                    cancelled = true
                                                    break
                                                }
                                            }
                                        } finally {
                                            timerJob.cancel()
                                            if (peeked) latestOnPeek(null)
                                        }
                                        if (!peeked && !cancelled) {
                                            val current = latestGroup
                                            if (current.mine && current.unheard) {
                                                latestOnRetry(current.emoji)
                                            } else {
                                                latestOnToggle(current.emoji)
                                            }
                                        }
                                    }
                                }
                            } else {
                                Modifier
                            }
                        )
                        .padding(start = 6.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(text = group.emoji, fontSize = 14.sp)
                    Text(
                        text = group.count.toString(),
                        color = fg,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (group.mine && group.unheard) {
                        OmmeshIcon(OmmeshIcons.Refresh, tint = fg, size = 11.dp)
                    }
                }
            }
        }
    }
}

/** Floating hold-to-peek tooltip card matching `Reactions.tsx#Peek`. */
@Composable
fun ReactionPeekOverlay(
    group: UiReactionGroup,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val youWord = i18n("chats.details.you")
    val who = remember(group, youWord) {
        buildList {
            if (group.mine) add(youWord)
            addAll(group.names)
        }.joinToString(", ")
    }
    val carried = remember(group, lang) {
        if (group.mine) carriedLabel(group.waiting, group.unheard, group.relays, lang) else null
    }
    Surface(
        color = c.elevated,
        shape = c.shape(16.dp),
        border = BorderStroke(1.dp, c.borderStrong),
        shadowElevation = 12.dp,
        modifier = modifier.widthIn(min = 160.dp, max = 240.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(text = group.emoji, fontSize = 52.sp, lineHeight = 58.sp)
            Text(
                text = i18n("chats.react.count", count = group.count),
                color = c.text,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            if (who.isNotEmpty()) {
                Text(
                    text = who,
                    color = c.textMuted,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!carried.isNullOrBlank()) {
                Text(
                    text = carried,
                    color = if (group.unheard) c.danger else c.textFaint,
                    fontSize = 11.5.sp
                )
            }
        }
    }
}

/**
 * Expandable `"N reactions · You, Alice..."` row + full reactor list inside HoldMenu (`Reactions.tsx#ReactStrip`).
 */
@Composable
fun HoldMenuReactPeopleSection(
    reactors: List<UiReactor>,
    selfName: String?,
    expanded: Boolean,
    onToggleExpanded: (Boolean) -> Unit
) {
    if (reactors.isEmpty()) return
    val c = LocalOmmeshColors.current
    val lang = LocalOmmeshLang.current
    val youWord = i18n("chats.details.you")

    HorizontalDivider(color = c.border, thickness = 1.dp, modifier = Modifier.padding(vertical = 4.dp))
    if (!expanded) {
        val summaryNames = remember(reactors, youWord) {
            reactors.map { it.name ?: youWord }.distinct().joinToString(", ")
        }
        val faceNames = remember(reactors, selfName) {
            reactors.map { it.name ?: selfName.orEmpty() }.filter { it.isNotEmpty() }.distinct().take(3)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onToggleExpanded(true) }
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OmmeshIcon(OmmeshIcons.Smile, tint = c.textMuted, size = 18.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = i18n("chats.react.count", count = reactors.size),
                    color = c.text,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = summaryNames,
                    color = c.textMuted,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy((-6).dp)) {
                faceNames.forEach { n ->
                    OmmeshAvatar(name = n, size = 20.dp)
                }
            }
            OmmeshIcon(OmmeshIcons.ChevronRight, tint = c.textFaint, size = 15.dp)
        }
    } else {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleExpanded(false) }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OmmeshIcon(OmmeshIcons.Back, tint = c.textMuted, size = 17.dp)
                Text(
                    text = i18n("chats.react.count", count = reactors.size),
                    color = c.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                reactors.forEach { person ->
                    val displayName = person.name ?: youWord
                    val avatarName = person.name ?: selfName.orEmpty().ifBlank { youWord }
                    val sub = if (person.mine) carriedLabel(person.waiting, person.unheard, person.relays, lang) else null
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OmmeshAvatar(name = avatarName, size = 28.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = displayName,
                                color = c.text,
                                fontSize = 13.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!sub.isNullOrBlank()) {
                                Text(
                                    text = sub,
                                    color = if (person.unheard) c.danger else c.textMuted,
                                    fontSize = 11.5.sp
                                )
                            }
                        }
                        Text(text = person.emoji, fontSize = 20.sp)
                    }
                }
            }
        }
    }
}

/* ============================================================================
 * 6. Selection Formatting Toolbar (`B`, `I`, `S`, `</>`, `||`, `∑`)
 * ============================================================================ */

@Composable
fun SelectionFormatToolbar(
    activeChoices: Set<ComposerFormatChoice>,
    onToggleChoice: (ComposerFormatChoice) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    val pillShape = c.shape(10.dp)
    val btnShape = c.shape(7.dp)
    Surface(
        color = c.elevated,
        shape = pillShape,
        border = BorderStroke(1.dp, c.borderStrong),
        shadowElevation = 4.dp,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            ComposerFormatChoice.entries.forEach { choice ->
                val active = choice in activeChoices
                Box(
                    modifier = Modifier
                        .height(30.dp)
                        .widthIn(min = 34.dp)
                        .clip(btnShape)
                        .background(if (active) c.accentSubtle else Color.Transparent)
                        .clickable { onToggleChoice(choice) }
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val fg = if (active) c.accent else c.text
                    when (choice) {
                        ComposerFormatChoice.BOLD -> Text("B", color = fg, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                        ComposerFormatChoice.ITALIC -> Text("I", color = fg, fontSize = 13.5.sp, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Medium)
                        ComposerFormatChoice.STRIKE -> Text("S", color = fg, fontSize = 13.5.sp, textDecoration = TextDecoration.LineThrough)
                        ComposerFormatChoice.CODE -> Text("</>", color = fg, fontSize = 12.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium)
                        ComposerFormatChoice.SPOILER -> Text("||", color = fg, fontSize = 12.5.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
                        ComposerFormatChoice.MATH -> Text("∑", color = fg, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

/* ============================================================================
 * 7. Pull-to-Next-Unread Chat Bar (`NextChat` in ChatView.tsx:1763-1833)
 * ============================================================================ */

@Composable
fun NextChatPullBar(
    pullPx: Float,
    thresholdPx: Float,
    nextUnreadChat: Triple<String, String, Int>?,
    modifier: Modifier = Modifier
) {
    if (pullPx <= 1f) return
    val c = LocalOmmeshColors.current
    val density = LocalDensity.current
    val grown = (pullPx / thresholdPx).coerceIn(0f, 1f)
    val ready = pullPx >= thresholdPx
    val barHeightDp = with(density) { (pullPx + 12.dp.toPx() * grown).toDp() }
    val ringColor = if (ready && nextUnreadChat != null) c.accent else c.textMuted

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(barHeightDp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .scale(0.65f + 0.35f * grown)
                .alpha((grown * 1.8f).coerceIn(0f, 1f)),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier.size(36.dp),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(36.dp)) {
                    val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                    drawCircle(color = c.borderStrong, style = stroke)
                    drawArc(
                        color = ringColor,
                        startAngle = -90f,
                        sweepAngle = 360f * grown,
                        useCenter = false,
                        style = stroke
                    )
                }
                OmmeshIcon(
                    imageVector = if (nextUnreadChat != null) OmmeshIcons.Up else OmmeshIcons.Check,
                    tint = ringColor,
                    size = 17.dp
                )
            }
            if (nextUnreadChat != null) {
                val (nextId, nextTitle, nextUnread) = nextUnreadChat
                val isNextCh = nextId.startsWith("ch:")
                val chAccess = if (isNextCh) {
                    channelAccessOf(nextId.removePrefix("ch:").toIntOrNull() ?: 0, nextTitle)
                } else null
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OmmeshAvatar(name = nextTitle, size = 20.dp, channel = chAccess)
                    Text(
                        text = nextTitle,
                        color = c.text,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 180.dp)
                    )
                    if (nextUnread > 0) {
                        OmmeshBadge(count = nextUnread, compact = true)
                    }
                }
                Text(
                    text = i18n(if (ready) "chats.next.release" else "chats.next.pull"),
                    color = if (ready) c.accent else c.textMuted,
                    fontSize = 11.5.sp
                )
            } else {
                Text(
                    text = i18n("chats.next.none"),
                    color = c.textMuted,
                    fontSize = 12.sp
                )
            }
        }
    }
}

/* ============================================================================
 * 8. All 5 Read-Only / Not-In-Contacts Footers & ByKeyNote
 * ============================================================================ */

@Composable
fun NotContactFooter(
    prefixHex: String,
    online: Boolean,
    onSendAdvert: (() -> Unit)?,
    onAddContact: (() -> Unit)?
) {
    val c = LocalOmmeshColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.bg)
            .navigationBarsPadding()
    ) {
        HorizontalDivider(color = c.border, thickness = 1.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = i18n("chats.composer.notContact"),
                color = c.textMuted,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onSendAdvert != null) {
                    OmmeshButton(
                        onClick = onSendAdvert,
                        enabled = online,
                        size = OmmeshButtonSize.SM
                    ) {
                        OmmeshIcon(OmmeshIcons.Waves, tint = c.text, size = 14.dp)
                        Spacer(Modifier.width(5.dp))
                        Text(i18n("chats.chat.byKeyAdvert"), color = c.text, fontSize = 12.5.sp)
                    }
                }
                if (onAddContact != null && prefixHex.isNotEmpty()) {
                    OmmeshButton(
                        onClick = onAddContact,
                        variant = OmmeshButtonVariant.PRIMARY,
                        size = OmmeshButtonSize.SM
                    ) {
                        OmmeshIcon(OmmeshIcons.PersonAdd, tint = c.accentContrast, size = 14.dp)
                        Spacer(Modifier.width(5.dp))
                        Text(i18n("contacts.notOnRadio.add"), color = c.accentContrast, fontSize = 12.5.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun RemovedContactFooter(
    removed: RemovedContactRecord,
    online: Boolean,
    onPutBack: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val name = removed.contact.name.ifBlank { removed.contact.publicKey.take(6) }
    val detail = when (removed.by) {
        "radio" -> i18n("contacts.notOnRadio.radioDropped", "name" to name)
        else -> i18n("contacts.notOnRadio.takenOffAgo", "name" to name, "time" to formatAgoPhrase(removed.atMs))
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.bg)
            .navigationBarsPadding()
    ) {
        HorizontalDivider(color = c.border, thickness = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = i18n("contacts.notOnRadio.title"),
                    color = c.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = detail,
                    color = c.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            OmmeshButton(
                onClick = onPutBack,
                enabled = online,
                variant = OmmeshButtonVariant.PRIMARY,
                size = OmmeshButtonSize.SM
            ) {
                Text(i18n("contacts.notOnRadio.putBack"), color = c.accentContrast, fontSize = 12.5.sp)
            }
        }
    }
}

@Composable
fun NoChannelFooter(
    keyless: Boolean,
    onAbout: (() -> Unit)?,
    onDelete: (() -> Unit)?
) {
    val c = LocalOmmeshColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.bg)
            .navigationBarsPadding()
    ) {
        HorizontalDivider(color = c.border, thickness = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = i18n(if (keyless) "chats.keyless.title" else "chats.channel.goneTitle"),
                    color = c.text,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = i18n(if (keyless) "chats.keyless.text" else "chats.channel.goneText"),
                    color = c.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
            if (keyless && onAbout != null) {
                OmmeshButton(onClick = onAbout, size = OmmeshButtonSize.SM) {
                    OmmeshIcon(OmmeshIcons.Info, tint = c.text, size = 14.dp)
                    Spacer(Modifier.width(5.dp))
                    Text(i18n("chats.keyless.whence"), color = c.text, fontSize = 12.5.sp)
                }
            } else if (!keyless && onDelete != null) {
                OmmeshButton(onClick = onDelete, size = OmmeshButtonSize.SM) {
                    OmmeshIcon(OmmeshIcons.Trash, tint = c.danger, size = 14.dp)
                    Spacer(Modifier.width(5.dp))
                    Text(i18n("chats.row.deleteChat"), color = c.danger, fontSize = 12.5.sp)
                }
            }
        }
    }
}

@Composable
fun LockedRoomFooter(
    roomName: String,
    onOpenLogin: () -> Unit
) {
    val c = LocalOmmeshColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(c.bg)
            .navigationBarsPadding()
    ) {
        HorizontalDivider(color = c.border, thickness = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenLogin)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
        ) {
            OmmeshIcon(OmmeshIcons.Lock, tint = c.accent, size = 16.dp)
            Text(
                text = i18n("chats.chat.logInToPost", "name" to roomName),
                color = c.accent,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
fun ByKeyNoteCard(
    contactName: String,
    online: Boolean,
    selfKey: String?,
    onSendAdvert: (() -> Unit)?,
    onCopyMyKey: () -> Unit
) {
    val c = LocalOmmeshColors.current
    Surface(
        color = c.panel.copy(alpha = 0.94f),
        shape = c.shape(12.dp),
        border = BorderStroke(1.dp, c.border),
        modifier = Modifier
            .widthIn(max = 320.dp)
            .padding(horizontal = 16.dp)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = i18n("chats.chat.byKeyNote", "name" to contactName),
                color = c.textMuted,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onSendAdvert != null) {
                    OmmeshButton(
                        onClick = onSendAdvert,
                        enabled = online,
                        size = OmmeshButtonSize.SM
                    ) {
                        OmmeshIcon(OmmeshIcons.Waves, tint = c.text, size = 14.dp)
                        Spacer(Modifier.width(5.dp))
                        Text(i18n("chats.chat.byKeyAdvert"), color = c.text, fontSize = 12.sp)
                    }
                }
                OmmeshButton(
                    onClick = onCopyMyKey,
                    enabled = !selfKey.isNullOrBlank(),
                    size = OmmeshButtonSize.SM
                ) {
                    OmmeshIcon(OmmeshIcons.Copy, tint = c.text, size = 14.dp)
                    Spacer(Modifier.width(5.dp))
                    Text(i18n("chats.chat.byKeyMine"), color = c.text, fontSize = 12.sp)
                }
            }
        }
    }
}
