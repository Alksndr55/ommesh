package dev.cm4ker.meshnet.app.ui.screens

import android.Manifest
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.Shader
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animate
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
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.R
import dev.cm4ker.meshnet.app.attachments.AttachErrorCode
import dev.cm4ker.meshnet.app.attachments.AttachException
import dev.cm4ker.meshnet.app.attachments.AttachKind
import dev.cm4ker.meshnet.app.attachments.AttachmentsEngine
import dev.cm4ker.meshnet.app.attachments.PickedAttachment
import dev.cm4ker.meshnet.app.location.LatLon
import dev.cm4ker.meshnet.app.location.LocateProblem
import dev.cm4ker.meshnet.app.location.PhoneLocationStore
import dev.cm4ker.meshnet.app.location.PlaceDraft
import dev.cm4ker.meshnet.app.location.PlaceDraftStore
import dev.cm4ker.meshnet.app.location.PlaceFormat
import dev.cm4ker.meshnet.app.location.PlaceMessageResult
import dev.cm4ker.meshnet.app.location.PlaceSource
import dev.cm4ker.meshnet.app.location.hasValidCoords
import dev.cm4ker.meshnet.app.location.locateErrorMessageRu
import dev.cm4ker.meshnet.app.model.ChunkedMessageList
import dev.cm4ker.meshnet.app.model.MessageDirection
import dev.cm4ker.meshnet.app.model.MessageRecord
import dev.cm4ker.meshnet.app.model.MessageStatus
import dev.cm4ker.meshnet.app.model.ReactionGroup
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.model.groupReactions
import dev.cm4ker.meshnet.app.model.ownReactionEmoji
import dev.cm4ker.meshnet.app.text.ComposerEngine
import dev.cm4ker.meshnet.app.text.SharedDomainText
import dev.cm4ker.meshnet.app.text.TextFormat
import dev.cm4ker.meshnet.app.ui.components.AttachComposerBar
import dev.cm4ker.meshnet.app.ui.components.AttachMenuSheet
import dev.cm4ker.meshnet.app.ui.components.ChannelAccess
import dev.cm4ker.meshnet.app.ui.components.HoldRingButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshAvatar
import dev.cm4ker.meshnet.app.ui.components.OmmeshBadge
import dev.cm4ker.meshnet.app.ui.components.OmmeshEmojiPicker
import dev.cm4ker.meshnet.app.ui.components.OmmeshGroup
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcon
import dev.cm4ker.meshnet.app.ui.components.OmmeshIconButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcons
import dev.cm4ker.meshnet.app.ui.components.OmmeshLinkRow
import dev.cm4ker.meshnet.app.ui.components.OmmeshRowDivider
import dev.cm4ker.meshnet.app.ui.components.OmmeshScreenHead
import dev.cm4ker.meshnet.app.ui.components.OmmeshSearchField
import dev.cm4ker.meshnet.app.ui.components.PlaceComposerBar
import dev.cm4ker.meshnet.app.ui.components.PlaceComposerPanel
import dev.cm4ker.meshnet.app.ui.components.PlacePickerScreen
import dev.cm4ker.meshnet.app.ui.components.ReactionStore
import dev.cm4ker.meshnet.app.ui.components.StagedAttachment
import dev.cm4ker.meshnet.app.ui.components.StagedPhase
import dev.cm4ker.meshnet.app.ui.components.channelAccessOf
import dev.cm4ker.meshnet.app.ui.components.copyToClipboard
import dev.cm4ker.meshnet.app.ui.components.formatDayLabel
import dev.cm4ker.meshnet.app.ui.components.nodeKindRu
import dev.cm4ker.meshnet.app.ui.components.pluralRu
import dev.cm4ker.meshnet.app.ui.components.routeLabelRu
import dev.cm4ker.meshnet.app.ui.components.sharePlainText
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import dev.cm4ker.meshnet.app.ui.theme.senderNameColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

private val BUBBLE_BODY_STYLE = TextStyle(
    fontSize = 14.sp,
    lineHeight = 19.sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.None
    )
)
private val BUBBLE_META_STYLE = TextStyle(
    fontSize = 11.sp,
    lineHeight = 13.sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.None
    )
)
private val COMPOSE_TAG_STYLE = TextStyle(
    fontSize = 11.sp,
    lineHeight = 15.sp,
    fontFamily = FontFamily.Monospace,
    fontWeight = FontWeight.Medium,
    fontFeatureSettings = "tnum",
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.None
    )
)
private data class ParsedReply(
    val mention: String?,
    val gap: String,
    val quote: String?,
    val body: String
)

private fun parseReplyHead(text: String): ParsedReply? {
    val h = SharedDomainText.parseReplyHead(text) ?: return null
    return ParsedReply(mention = h.mention, gap = h.gap, quote = h.quote, body = h.body)
}

private fun PlaceMessageResult.displayCaption(): String =
    listOf(place.label, caption).filter { it.isNotBlank() }.joinToString(" · ")

private data class ComposerToast(
    val title: String,
    val detail: String? = null,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null
)

private val BUBBLE_SHAPE = RoundedCornerShape(16.dp)
private val RU_LOCALE: Locale = Locale.forLanguageTag("ru")

private val HH_MM_TABLE: Array<String> = Array(1440) { minOfDay ->
    val h = minOfDay / 60
    val m = minOfDay % 60
    val c = CharArray(5)
    c[0] = ('0'.code + h / 10).toChar()
    c[1] = ('0'.code + h % 10).toChar()
    c[2] = ':'
    c[3] = ('0'.code + m / 10).toChar()
    c[4] = ('0'.code + m % 10).toChar()
    String(c)
}

private fun fastFormatHhMm(tsSec: Long, tzOffsetSec: Long): String {
    if (tsSec <= 0L) return ""
    val localSec = tsSec + tzOffsetSec
    val modDay = ((localSec % 86_400L) + 86_400L) % 86_400L
    return HH_MM_TABLE[(modDay / 60L).toInt()]
}

@Immutable
private data class ParsedBodyCacheEntry(
    val replyHead: ParsedReply?,
    val displayBody: String,
    val isSoloEmojiText: Boolean,
    val place: PlaceMessageResult?,
    val hasLinks: Boolean,
    val linkUrls: List<String>,
    val timeStr: String
)

@Immutable
private data class PreparedMessageRow(
    val msg: MessageRecord,
    val showDay: Boolean,
    val dayLabel: String,
    val isLead: Boolean,
    val showSenderHeader: Boolean,
    val showChannelAvatar: Boolean,
    val timeStr: String,
    val replyHead: ParsedReply?,
    val displayBody: String,
    val isSoloEmojiText: Boolean,
    val place: PlaceMessageResult?,
    val hasLinks: Boolean,
    val linkUrls: List<String>
)

private fun fastDayBucket(tsSec: Long, tzOffsetSec: Long): Long =
    if (tsSec <= 0L) -1L else (tsSec + tzOffsetSec) / 86_400L

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ConversationScreen(
    conversationId: String,
    snapshot: SessionSnapshot,
    messagesFlow: StateFlow<ChunkedMessageList>? = null,
    backdropEnabled: Boolean,
    largeEmoji: Boolean = true,
    homoglyphsEnabled: Boolean = true,
    linkPreviewsEnabled: Boolean = false,
    initialDraft: String = "",
    onDraftChange: (String) -> Unit = {},
    onOpenChannelInfo: ((Int) -> Unit)? = null,
    onOpenContactProfile: ((String) -> Unit)? = null,
    onOpenContactRoute: ((String) -> Unit)? = null,
    onOpenAttachmentsSettings: () -> Unit = {},
    onShowOnMeshMap: ((Double, Double) -> Unit)? = null,
    onSendAdvert: ((Boolean) -> Unit)? = null,
    onSendReaction: (String, String) -> Unit = { _, _ -> },
    onClearUnreadReactions: () -> Unit = {},
    onDeleteMessage: (String) -> Unit = {},
    onRetryMessage: (String, Boolean) -> Unit = { _, _ -> },
    onBack: () -> Unit,
    onSend: (String) -> Unit
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("ommesh_prefs", Context.MODE_PRIVATE) }
    val homoglyphLevel = remember(prefs, homoglyphsEnabled) {
        prefs.getString("homoglyphs_level", if (homoglyphsEnabled) "exact" else "off")
            ?: if (homoglyphsEnabled) "exact" else "off"
    }
    val readCyrillic = remember(prefs) { prefs.getBoolean("read_cyrillic", true) }
    val previewMode = remember(prefs, linkPreviewsEnabled) {
        prefs.getString("preview_mode", if (linkPreviewsEnabled) "auto" else "tap")
            ?: if (linkPreviewsEnabled) "auto" else "tap"
    }
    val previewsAllowed = previewMode != "off"
    val previewsAutoLoad = previewMode == "auto"

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    fun hideKeyboard() {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }
    val flowMessages = messagesFlow?.collectAsState()?.value
    val messages: List<MessageRecord> = flowMessages ?: snapshot.messages[conversationId].orEmpty()
    val unreadReactionMsgId = snapshot.unreadReactions[conversationId]
    LaunchedEffect(conversationId, unreadReactionMsgId) {
        if (!unreadReactionMsgId.isNullOrEmpty()) onClearUnreadReactions()
    }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = (messages.size - 1).coerceAtLeast(0)
    )
    val scope = rememberCoroutineScope()
    var draft by remember(conversationId) {
        mutableStateOf(TextFieldValue(initialDraft, selection = TextRange(initialDraft.length)))
    }
    var searching by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var inspectedMsg by remember { mutableStateOf<MessageRecord?>(null) }
    var longPressTarget by remember { mutableStateOf<Pair<MessageRecord, Float>?>(null) }
    var holdMenuExpanded by remember { mutableStateOf(false) }
    var replyTarget by remember(conversationId) { mutableStateOf<MessageRecord?>(null) }
    var autoQuoteLine by remember(conversationId) { mutableStateOf("") }
    var selecting by remember(conversationId) { mutableStateOf(false) }
    var selectedIds by remember(conversationId) { mutableStateOf<Set<String>>(emptySet()) }
    var blockedSenders by remember(conversationId, prefs) {
        mutableStateOf(
            prefs.getStringSet("blocked_senders_$conversationId", null)?.toSet() ?: emptySet()
        )
    }
    fun updateBlockedSenders(next: Set<String>) {
        blockedSenders = next
        prefs.edit().apply {
            if (next.isEmpty()) remove("blocked_senders_$conversationId")
            else putStringSet("blocked_senders_$conversationId", next)
        }.apply()
    }
    var flashMsgId by remember { mutableStateOf<String?>(null) }
    var toastState by remember { mutableStateOf<ComposerToast?>(null) }
    val composerFocusRequester = remember { FocusRequester() }
    var inspectedPlace by remember { mutableStateOf<PlaceMessageResult?>(null) }
    var headerInfoSheetOpen by remember { mutableStateOf(false) }
    var whoPickMatches by remember { mutableStateOf<Pair<String, List<dev.cm4ker.meshnet.app.model.ContactRecord>>?>(null) }
    var whoUnknownMsg by remember { mutableStateOf<MessageRecord?>(null) }
    var attachMenuOpen by remember { mutableStateOf(false) }
    var sendMenuOpen by remember { mutableStateOf(false) }
    var cursiveOverride by remember(conversationId) { mutableStateOf(false) }
    var shorteningLink by remember(conversationId) { mutableStateOf(false) }
    var placePickerOpen by remember { mutableStateOf(false) }
    var staged by remember(conversationId) { mutableStateOf<StagedAttachment?>(null) }
    var uploadJob by remember(conversationId) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var matchCursor by remember { mutableIntStateOf(0) }
    val initialUnread = remember(conversationId) { snapshot.unread[conversationId] ?: 0 }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    remember(context) {
        AttachmentsEngine.load(context)
        PlaceDraftStore.ensureLoaded(context)
    }
    val attachSettings by AttachmentsEngine.settings.collectAsState()
    val placeDrafts by PlaceDraftStore.drafts.collectAsState()
    val phoneState by PhoneLocationStore.state.collectAsState()
    val radioKey = snapshot.selfInfo?.publicKey.orEmpty()
    val radioAt = remember(snapshot.selfInfo) {
        snapshot.selfInfo?.takeIf { hasValidCoords(it.lat, it.lon) }?.let { LatLon(it.lat, it.lon) }
    }
    val place = placeDrafts["$radioKey/$conversationId"]
    val isChannel = conversationId.startsWith("ch:")
    val targetContact = remember(conversationId, snapshot.contacts) {
        if (conversationId.startsWith("c:")) {
            val k = conversationId.removePrefix("c:")
            snapshot.contacts.find { it.publicKey.equals(k, ignoreCase = true) }
        } else null
    }
    val isMany = isChannel || targetContact?.type == 3
    val selfName = snapshot.selfInfo?.name?.ifBlank { null }
    val channelExists = remember(conversationId, snapshot.channels) {
        if (!isChannel) false
        else {
            val idx = conversationId.removePrefix("ch:").toIntOrNull()
            idx != null && snapshot.channels.any { it.index == idx }
        }
    }

    fun canReact(msg: MessageRecord): Boolean {
        if (snapshot.status != SessionStatus.READY) return false
        val open = if (isChannel) channelExists else targetContact?.type == 1
        if (!open) return false
        return msg.direction == MessageDirection.IN ||
            msg.status == MessageStatus.SENT ||
            msg.status == MessageStatus.DELIVERED
    }

    fun visibleReactionsFor(msg: MessageRecord): List<ReactionGroup> {
        if (msg.reactions.isEmpty()) return emptyList()
        val filtered = if (isChannel && blockedSenders.isNotEmpty()) {
            msg.reactions.filter { r -> r.mine || r.by !in blockedSenders }
        } else {
            msg.reactions
        }
        return groupReactions(filtered, selfName)
    }

    fun showToast(title: String, detail: String? = null, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        toastState = ComposerToast(title, detail, actionLabel, onAction)
    }

    fun reactToMessage(msg: MessageRecord, emoji: String) {
        if (!canReact(msg)) {
            showToast(
                title = "Нельзя поставить реакцию",
                detail = if (snapshot.status != SessionStatus.READY) "Радио не подключено" else null
            )
            return
        }
        val currentMine = ownReactionEmoji(msg.reactions, selfName)
        if (emoji != currentMine) {
            ReactionStore.note(context, emoji)
        }
        onSendReaction(msg.id, emoji)
    }

    fun askForBucket() {
        showToast(
            title = "Передача вложений не настроена",
            detail = "Сначала укажите корзину.",
            actionLabel = "Настроить",
            onAction = onOpenAttachmentsSettings
        )
    }

    fun insertLink(link: String) {
        val current = draft.text
        val glue = if (current.trim().isEmpty()) "" else " "
        val next = current + glue + link
        draft = TextFieldValue(next, selection = TextRange(next.length))
        val clean = if (autoQuoteLine.isNotEmpty() && next.startsWith(autoQuoteLine)) next.removePrefix(autoQuoteLine) else next
        onDraftChange(clean)
    }

    fun dropStaged() {
        uploadJob?.cancel()
        uploadJob = null
        staged = null
    }

    fun startUpload(kind: AttachKind, picked: PickedAttachment) {
        if (kind == AttachKind.FILE && picked.size > AttachmentsEngine.MAX_FILE_BYTES) {
            showToast("${picked.name} — ${AttachmentsEngine.sizeText(picked.size)}, а файлы до ${AttachmentsEngine.sizeText(AttachmentsEngine.MAX_FILE_BYTES)}.")
            return
        }
        if (kind == AttachKind.PHOTO && picked.size > AttachmentsEngine.MAX_PHOTO_BYTES) {
            showToast("Снимок ${AttachmentsEngine.sizeText(picked.size)}: до сжатия принимаем до ${AttachmentsEngine.sizeText(AttachmentsEngine.MAX_PHOTO_BYTES)}.")
            return
        }
        uploadJob?.cancel()
        val id = "${System.currentTimeMillis()}-${picked.hashCode()}"
        uploadJob = scope.launch {
            var uploadBytes: ByteArray? = null
            var uploadName = picked.name
            var uploadMime = picked.mimeType
            var uploadSize = picked.size
            var thumb: Bitmap? = null

            if (kind == AttachKind.PHOTO) {
                staged = StagedAttachment(id, kind, picked, picked.size, null, StagedPhase.UPLOADING, 0f)
                val compressed = runCatching { AttachmentsEngine.compressPhoto(context, picked) }.getOrNull()
                if (compressed == null) {
                    staged = StagedAttachment(id, kind, picked, picked.size, null, StagedPhase.ERROR, 0f, AttachErrorCode.PHOTO)
                    return@launch
                }
                uploadBytes = compressed.bytes
                uploadName = compressed.name
                uploadMime = compressed.mimeType
                uploadSize = compressed.bytes.size.toLong()
                thumb = compressed.thumb
            }

            staged = StagedAttachment(id, kind, picked, uploadSize, thumb, StagedPhase.UPLOADING, 0f)
            try {
                val settings = AttachmentsEngine.load(context)
                val key = AttachmentsEngine.keyFor(kind, uploadName, uploadMime)
                val putUrl = AttachmentsEngine.presignPut(settings, key)
                AttachmentsEngine.putBytes(
                    url = putUrl,
                    contentLength = uploadSize,
                    openStream = {
                        uploadBytes?.inputStream()
                            ?: context.contentResolver.openInputStream(picked.uri)
                            ?: throw AttachException(AttachErrorCode.NETWORK)
                    },
                    fileName = uploadName,
                    contentType = uploadMime,
                    onProgress = { share ->
                        staged = staged?.takeIf { it.id == id }?.copy(progress = share)
                    }
                )
                staged = null
                uploadJob = null
                insertLink(AttachmentsEngine.linkFor(key, settings))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: AttachException) {
                staged = staged?.takeIf { it.id == id }?.copy(phase = StagedPhase.ERROR, errorCode = e.code, statusCode = e.status)
            } catch (_: Throwable) {
                staged = staged?.takeIf { it.id == id }?.copy(phase = StagedPhase.ERROR, errorCode = AttachErrorCode.NETWORK, statusCode = 0)
            }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val picked = AttachmentsEngine.inspectUri(context, uri)
            startUpload(AttachKind.PHOTO, picked)
        }
    }
    val filePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val picked = AttachmentsEngine.inspectUri(context, uri)
            startUpload(AttachKind.FILE, picked)
        }
    }

    fun locatePhoneForPlace() {
        scope.launch {
            val res = PhoneLocationStore.locateOnce(context)
            res.onFailure {
                val prob = PhoneLocationStore.state.value.problem
                showToast(locateErrorMessageRu(prob))
                if (radioAt != null) {
                    PlaceDraftStore.update(context, radioKey, conversationId) {
                        it.copy(source = PlaceSource.RADIO, lat = radioAt.lat, lon = radioAt.lon, accuracy = null)
                    }
                } else {
                    placePickerOpen = true
                }
            }.onSuccess { fix ->
                PlaceDraftStore.update(context, radioKey, conversationId) {
                    if (it.source == PlaceSource.PHONE) it.copy(lat = fix.lat, lon = fix.lon, accuracy = fix.accuracy) else it
                }
            }
        }
    }

    val locationPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        val ok = granted.values.any { it }
        if (ok) {
            locatePhoneForPlace()
        } else {
            PhoneLocationStore.noteProblem(LocateProblem.DENIED)
            showToast(locateErrorMessageRu(LocateProblem.DENIED))
            if (radioAt != null) {
                PlaceDraftStore.update(context, radioKey, conversationId) {
                    it.copy(source = PlaceSource.RADIO, lat = radioAt.lat, lon = radioAt.lon, accuracy = null)
                }
            } else {
                placePickerOpen = true
            }
        }
    }

    fun requestPhoneFixIfNeeded() {
        val currentFix = PhoneLocationStore.state.value.fix
        if (currentFix != null && System.currentTimeMillis() - currentFix.atMs < 60_000L) return
        if (PhoneLocationStore.hasPermission(context)) {
            locatePhoneForPlace()
        } else {
            locationPermLauncher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        }
    }

    fun attachPlace() {
        hideKeyboard()
        PhoneLocationStore.seedLastKnown(context)
        val fix = PhoneLocationStore.state.value.fix
        val source = PlaceFormat.firstSource(fix = fix, canLocate = true, radio = radioAt, radioGps = false)
        val rough = PlaceDraftStore.startsRough(context, radioKey, conversationId, isMany)
        if (source == null) {
            placePickerOpen = true
            return
        }
        val lat = if (source == PlaceSource.PHONE) (fix?.lat ?: 0.0) else (radioAt?.lat ?: 0.0)
        val lon = if (source == PlaceSource.PHONE) (fix?.lon ?: 0.0) else (radioAt?.lon ?: 0.0)
        val acc = if (source == PlaceSource.PHONE) fix?.accuracy else null
        PlaceDraftStore.set(
            context,
            radioKey,
            conversationId,
            PlaceDraft(source = source, lat = lat, lon = lon, accuracy = acc, rough = rough, open = true)
        )
        if (source == PlaceSource.PHONE) {
            requestPhoneFixIfNeeded()
        }
    }

    // Watch phone GPS live while a phone-sourced place is in the composer
    DisposableEffect(place?.source == PlaceSource.PHONE) {
        if (place?.source == PlaceSource.PHONE) {
            val stop = PhoneLocationStore.startWatch(context)
            onDispose { stop() }
        } else {
            onDispose {}
        }
    }
    LaunchedEffect(phoneState.fix, place?.source) {
        val p = place ?: return@LaunchedEffect
        val fix = phoneState.fix
        if (p.source == PlaceSource.PHONE && fix != null &&
            (fix.lat != p.lat || fix.lon != p.lon || fix.accuracy != p.accuracy)
        ) {
            PlaceDraftStore.update(context, radioKey, conversationId) {
                it.copy(lat = fix.lat, lon = fix.lon, accuracy = fix.accuracy)
            }
        }
    }

    if (placePickerOpen) {
        val startCenter = remember(place, phoneState.fix, radioAt, snapshot.contacts) {
            when {
                place != null && place.isReady() -> LatLon(place.lat, place.lon) to 15.0
                phoneState.fix != null -> LatLon(phoneState.fix!!.lat, phoneState.fix!!.lon) to 15.0
                radioAt != null -> radioAt to 15.0
                else -> {
                    val placed = snapshot.contacts.filter { hasValidCoords(it.lat, it.lon) }
                    if (placed.isNotEmpty()) {
                        LatLon(placed.map { it.lat }.average(), placed.map { it.lon }.average()) to 11.0
                    } else {
                        LatLon(55.7558, 37.6173) to 4.0
                    }
                }
            }
        }
        val mePos = phoneState.fix?.let { LatLon(it.lat, it.lon) } ?: radioAt
        PlacePickerScreen(
            initialCenter = startCenter.first,
            initialZoom = startCenter.second,
            me = mePos,
            contacts = snapshot.contacts,
            onDone = { pickedPt ->
                PlaceDraftStore.set(
                    context,
                    radioKey,
                    conversationId,
                    PlaceDraft(
                        source = PlaceSource.POINT,
                        lat = pickedPt.lat,
                        lon = pickedPt.lon,
                        accuracy = null,
                        rough = place?.rough ?: false,
                        open = true
                    )
                )
                placePickerOpen = false
            },
            onBack = { placePickerOpen = false }
        )
        return
    }

    val placeDetailFull = inspectedPlace
    if (placeDetailFull != null) {
        val mePos = phoneState.fix?.let { LatLon(it.lat, it.lon) } ?: radioAt
        dev.cm4ker.meshnet.app.ui.components.PlaceViewScreen(
            lat = placeDetailFull.place.lat,
            lon = placeDetailFull.place.lon,
            approx = placeDetailFull.place.rough,
            caption = placeDetailFull.displayCaption(),
            title = "Место",
            me = mePos,
            onShowOnMeshMap = onShowOnMeshMap?.let { cb ->
                { lat, lon ->
                    inspectedPlace = null
                    cb(lat, lon)
                }
            },
            onBack = { inspectedPlace = null }
        )
        return
    }

    fun startReply(msg: MessageRecord) {
        val msgIdx = messages.indexOfLast { it.id == msg.id }
        val laterFromSame = if (msgIdx >= 0) {
            messages.subList(msgIdx + 1, messages.size)
                .filter { it.direction == msg.direction && it.senderName == msg.senderName }
                .takeLast(12)
                .map { it.text }
        } else {
            emptyList()
        }
        val snippet = ComposerEngine.quoteOf(msg.text, later = laterFromSame, placeFallback = "Место")
        val quoteLine = if (snippet.isNotEmpty()) ">$snippet\n" else ""
        val base = if (autoQuoteLine.isNotEmpty() && draft.text.startsWith(autoQuoteLine)) {
            draft.text.removePrefix(autoQuoteLine)
        } else {
            draft.text
        }
        val nextDraft = quoteLine + base
        replyTarget = msg
        autoQuoteLine = quoteLine
        draft = TextFieldValue(nextDraft, selection = TextRange(nextDraft.length))
        onDraftChange(base)
        runCatching { composerFocusRequester.requestFocus() }
    }

    fun cancelReply() {
        val nextDraft = if (autoQuoteLine.isNotEmpty() && draft.text.startsWith(autoQuoteLine)) {
            draft.text.removePrefix(autoQuoteLine)
        } else {
            draft.text
        }
        replyTarget = null
        autoQuoteLine = ""
        draft = TextFieldValue(nextDraft, selection = TextRange(nextDraft.length))
        onDraftChange(nextDraft)
    }

    fun toggleSelect(msgId: String) {
        val next = if (msgId in selectedIds) selectedIds - msgId else selectedIds + msgId
        selectedIds = next
        if (next.isEmpty()) selecting = false
    }

    LaunchedEffect(flashMsgId) {
        if (flashMsgId != null) {
            delay(1_800)
            flashMsgId = null
        }
    }
    LaunchedEffect(toastState) {
        val current = toastState
        if (current != null) {
            delay(if (current.actionLabel != null) 4_200L else 2_400L)
            toastState = null
        }
    }

    val headerInfo = remember(conversationId, snapshot) {
        when {
            conversationId.startsWith("ch:") -> {
                val idx = conversationId.removePrefix("ch:").toIntOrNull() ?: 0
                val ch = snapshot.channels.find { it.index == idx }
                val name = ch?.name?.ifBlank { "Канал $idx" } ?: "Канал $idx"
                val access = channelAccessOf(idx, name)
                Triple(name, null as String?, Pair(0, access))
            }
            conversationId.startsWith("c:") -> {
                val key = conversationId.removePrefix("c:")
                val contact = snapshot.contacts.find { it.publicKey.equals(key, ignoreCase = true) }
                val name = contact?.name?.ifBlank { key.take(8) } ?: key.take(8)
                val route = contact?.let {
                    dev.cm4ker.meshnet.app.routing.routeSubtitleRu(it, snapshot.routing, System.currentTimeMillis()).text + " ›"
                } ?: "маршрут неизвестен ›"
                Triple(name, route, Pair(contact?.type ?: 1, null))
            }
            conversationId.startsWith("p:") -> {
                val prefix = conversationId.removePrefix("p:").uppercase()
                Triple(prefix, "Неизвестный узел", Pair(1, null))
            }
            else -> Triple(conversationId, null, Pair(1, null))
        }
    }
    val (title, subtitle, avatarMeta) = headerInfo
    val (nodeType, channelAccess) = avatarMeta

    val qTrim = searchQuery.trim()
    val qLower = qTrim.lowercase()
    var matchIndices by remember(conversationId) { mutableStateOf<List<Int>>(emptyList()) }
    var matchIndexSet by remember(conversationId) { mutableStateOf<Set<Int>>(emptySet()) }

    LaunchedEffect(messages, searching, qTrim) {
        if (!searching || qTrim.isEmpty()) {
            matchIndices = emptyList()
            matchIndexSet = emptySet()
            matchCursor = 0
            return@LaunchedEffect
        }
        val hits = withContext(Dispatchers.Default) {
            val out = ArrayList<Int>(32)
            for (i in messages.indices) {
                val m = messages[i]
                if (m.text.contains(qTrim, ignoreCase = true) ||
                    SharedDomainText.decodeLookalikes(m.text).contains(qTrim, ignoreCase = true) ||
                    (m.senderName?.contains(qTrim, ignoreCase = true) == true)
                ) {
                    out.add(i)
                }
            }
            out
        }
        matchIndices = hits
        matchIndexSet = hits.toHashSet()
        if (hits.isNotEmpty()) {
            matchCursor = hits.lastIndex
            val target = hits[matchCursor]
            if (kotlin.math.abs(target - listState.firstVisibleItemIndex) > 25) {
                listState.scrollToItem(target)
            } else {
                listState.animateScrollToItem(target)
            }
        } else {
            matchCursor = 0
        }
    }

    val visibleMessages = messages
    val prevCountRef = remember(conversationId) { intArrayOf(visibleMessages.size) }

    LaunchedEffect(visibleMessages.size) {
        val prevCount = prevCountRef[0]
        val nextCount = visibleMessages.size
        prevCountRef[0] = nextCount
        if (nextCount > 0 && !searching) {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            val wasAtBottom = prevCount == 0 || lastVisible < 0 || lastVisible >= prevCount - 4
            if (wasAtBottom) {
                listState.scrollToItem(nextCount - 1)
            }
        }
    }

    val tzOffsetSec = remember { TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000L }
    val bodyCache = remember(conversationId, readCyrillic, previewsAllowed) {
        android.util.LruCache<String, ParsedBodyCacheEntry>(512)
    }
    val dayLabelCache = remember { HashMap<Long, String>(32) }

    fun prepareRowAt(index: Int): PreparedMessageRow {
        val msg = visibleMessages[index]
        val prev = if (index > 0) visibleMessages[index - 1] else null
        val next = if (index + 1 < visibleMessages.size) visibleMessages[index + 1] else null
        val day = fastDayBucket(msg.timestamp, tzOffsetSec)
        val prevDay = if (prev != null) fastDayBucket(prev.timestamp, tzOffsetSec) else -1L
        val nextDay = if (next != null) fastDayBucket(next.timestamp, tzOffsetSec) else -1L
        val showDay = msg.timestamp > 0L && (prev == null || day != prevDay)
        val isIn = msg.direction == MessageDirection.IN
        val samePrevSender = prev != null &&
            prev.direction == msg.direction &&
            prev.senderName == msg.senderName &&
            !showDay
        val sameNextSender = next != null &&
            next.direction == msg.direction &&
            next.senderName == msg.senderName &&
            day == nextDay

        var parsed = bodyCache.get(msg.id)
        if (parsed == null) {
            val shown = if (readCyrillic) SharedDomainText.decodeLookalikes(msg.text) else msg.text
            val replyHead = parseReplyHead(shown)
            val displayBody = replyHead?.body ?: shown
            val hasLinks = TextFormat.hasFormattingOrTokens(displayBody)
            val place = PlaceFormat.placeMessage(displayBody)
            val linkUrls = if (previewsAllowed && place == null && hasLinks) {
                dev.cm4ker.meshnet.app.text.LinkPreviewStore.extractUrls(displayBody)
            } else {
                emptyList()
            }
            parsed = ParsedBodyCacheEntry(
                replyHead = replyHead,
                displayBody = displayBody,
                isSoloEmojiText = replyHead == null && place == null && SharedDomainText.emojiOnlyCount(displayBody) != null,
                place = place,
                hasLinks = hasLinks,
                linkUrls = linkUrls,
                timeStr = fastFormatHhMm(msg.timestamp, tzOffsetSec)
            )
            bodyCache.put(msg.id, parsed)
        }
        val dayLabel = if (showDay) {
            dayLabelCache.getOrPut(day) { formatDayLabel(msg.timestamp) }
        } else ""

        return PreparedMessageRow(
            msg = msg,
            showDay = showDay,
            dayLabel = dayLabel,
            isLead = !samePrevSender && index > 0 && !showDay,
            showSenderHeader = isChannel && isIn && !samePrevSender && !msg.senderName.isNullOrBlank(),
            showChannelAvatar = isChannel && isIn && !sameNextSender,
            timeStr = parsed.timeStr,
            replyHead = parsed.replyHead,
            displayBody = parsed.displayBody,
            isSoloEmojiText = parsed.isSoloEmojiText,
            place = parsed.place,
            hasLinks = parsed.hasLinks,
            linkUrls = parsed.linkUrls
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(c.bg)
                .imePadding()
        ) {
            // Exact `.screen-head` (solid --bg over chat backdrop)
            if (selecting) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(c.bg)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .heightIn(min = 52.dp)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OmmeshIconButton(onClick = {
                            selecting = false
                            selectedIds = emptySet()
                        }) {
                            OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 20.dp)
                        }
                        Text(
                            text = "${selectedIds.size} выбрано",
                            color = c.text,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    HorizontalDivider(color = c.border, thickness = 1.dp)
                }
            } else if (searching) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.bg)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .heightIn(min = 52.dp)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OmmeshSearchField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = "Поиск в чате",
                        trailingNote = if (qLower.isNotEmpty()) {
                            if (matchIndices.isEmpty()) "0" else "${matchCursor + 1}/${matchIndices.size}"
                        } else null,
                        modifier = Modifier.weight(1f)
                    )
                    if (matchIndices.size > 1) {
                        OmmeshIconButton(
                            onClick = {
                                matchCursor = if (matchCursor > 0) matchCursor - 1 else matchIndices.lastIndex
                                scope.launch { listState.animateScrollToItem(matchIndices[matchCursor]) }
                            },
                            size = 32.dp
                        ) {
                            Text("▲", color = c.textMuted, fontSize = 11.sp)
                        }
                        OmmeshIconButton(
                            onClick = {
                                matchCursor = if (matchCursor < matchIndices.lastIndex) matchCursor + 1 else 0
                                scope.launch { listState.animateScrollToItem(matchIndices[matchCursor]) }
                            },
                            size = 32.dp
                        ) {
                            Text("▼", color = c.textMuted, fontSize = 11.sp)
                        }
                    }
                    Text(
                        text = "Отмена",
                        color = c.accent,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable {
                                searching = false
                                searchQuery = ""
                            }
                            .padding(horizontal = 6.dp, vertical = 6.dp)
                    )
                }
                HorizontalDivider(color = c.border, thickness = 1.dp)
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.bg)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .heightIn(min = 52.dp)
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OmmeshIconButton(onClick = onBack) {
                        OmmeshIcon(OmmeshIcons.Back, tint = c.textMuted, size = 20.dp)
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(6.dp))
                            .clickable {
                                val chIdx = if (conversationId.startsWith("ch:")) {
                                    conversationId.removePrefix("ch:").toIntOrNull()
                                } else null
                                val contactKey = if (conversationId.startsWith("c:")) {
                                    conversationId.removePrefix("c:")
                                } else null
                                when {
                                    chIdx != null && onOpenChannelInfo != null -> onOpenChannelInfo(chIdx)
                                    contactKey != null && onOpenContactProfile != null -> onOpenContactProfile(contactKey)
                                    else -> headerInfoSheetOpen = true
                                }
                            }
                            .padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OmmeshAvatar(
                            name = title,
                            size = 32.dp,
                            nodeType = nodeType,
                            channel = channelAccess
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                color = c.text,
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    color = c.textMuted,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    OmmeshIconButton(onClick = { searching = true }) {
                        OmmeshIcon(OmmeshIcons.Search, tint = c.textMuted, size = 18.dp)
                    }
                }
                HorizontalDivider(color = c.border, thickness = 1.dp)
            }
        }

        // M11: Not-in-contacts banner for prefix-only conversations (`p:`)
        if (conversationId.startsWith("p:")) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.panel)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Узел не в контактах радио. Отправьте анонс, чтобы обменяться ключами.",
                    color = c.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.weight(1f)
                )
                if (onSendAdvert != null) {
                    dev.cm4ker.meshnet.app.ui.components.OmmeshButton(
                        onClick = {
                            onSendAdvert(true)
                            showToast("Анонс отправлен в сеть")
                        },
                        size = dev.cm4ker.meshnet.app.ui.components.OmmeshButtonSize.SM
                    ) {
                        Text("Анонс", color = c.text, fontSize = 12.sp)
                    }
                }
            }
            HorizontalDivider(color = c.border, thickness = 1.dp)
        }

        // Compute composer cost & LoRa airtime before the chat body so `.compose-tag` and `.compose-pop`
        // float cleanly OVER the message list (`position: absolute; right: 10px; bottom: calc(100% + 6px)` in composer.css)
        // with zero opaque bar and zero clipping of the last message.
        val mentionPrefix = remember(replyTarget, isChannel, title, snapshot.selfInfo?.name) {
            val rt = replyTarget ?: return@remember ""
            val who = rt.senderName?.ifBlank { null }
                ?: if (rt.direction == MessageDirection.OUT) snapshot.selfInfo?.name else title
            if (isChannel && !who.isNullOrBlank()) "@[$who] " else ""
        }
        val mentionBytes = remember(mentionPrefix) { mentionPrefix.toByteArray(Charsets.UTF_8).size }
        val userBodyAfterQuote = remember(draft.text, autoQuoteLine) {
            if (autoQuoteLine.isNotEmpty() && draft.text.startsWith(autoQuoteLine)) {
                draft.text.removePrefix(autoQuoteLine).trim()
            } else {
                draft.text.trim()
            }
        }
        val emptyText = userBodyAfterQuote.isEmpty()
        if (emptyText && cursiveOverride) cursiveOverride = false
        val nothing = emptyText && place == null
        val placeLine = remember(place) { place?.wireLine().orEmpty() }
        val channelNamePrefix = if (isChannel) "${snapshot.selfInfo?.name.orEmpty()}: " else ""
        val wirePrefix = remember(channelNamePrefix, mentionPrefix, placeLine) {
            channelNamePrefix + mentionPrefix + if (placeLine.isNotEmpty()) "$placeLine " else ""
        }
        val ceiling = remember(isChannel, targetContact?.type) {
            ComposerEngine.ceilingOf(isChannel = isChannel, isRoom = targetContact?.type == 3)
        }
        val headerBytes = remember(isChannel, targetContact?.outPathLen) {
            ComposerEngine.headerBytes(
                isChannel = isChannel,
                pathBytes = if (isChannel) 0 else ComposerEngine.pathBytes(targetContact?.outPathLen ?: 0xff)
            )
        }
        val bodyTrim = if (emptyText) "" else draft.text.trim()
        val packOn = homoglyphLevel != "off" || cursiveOverride
        val packCursive = homoglyphLevel == "cursive" || cursiveOverride
        val packedBody = remember(bodyTrim, packOn, packCursive) {
            ComposerEngine.packLookalikes(
                bodyTrim,
                on = packOn,
                near = packCursive,
                cursive = packCursive
            )
        }
        val cost = remember(bodyTrim, packedBody, wirePrefix, ceiling, headerBytes, snapshot.selfInfo) {
            ComposerEngine.costOf(
                typedText = bodyTrim,
                packedText = packedBody,
                prefixText = wirePrefix,
                ceiling = ceiling,
                header = headerBytes,
                spreadingFactor = snapshot.selfInfo?.spreadingFactor,
                bandwidthHz = snapshot.selfInfo?.bandwidthHz,
                codingRate = snapshot.selfInfo?.codingRate
            )
        }
        val textBudget = cost.budget
        val typedBodyBytes = cost.typed
        val packedBodyBytes = cost.used
        val savedBytes = (cost.typed - cost.used).coerceAtLeast(0)
        val placeLineBytes = if (placeLine.isNotEmpty()) ComposerEngine.utf8Bytes(placeLine) + 1 else 0
        val shownUsed = cost.used + if (placeLine.isNotEmpty()) (if (!emptyText) placeLineBytes else placeLineBytes - 1) else 0
        val shownBudget = cost.budget + placeLineBytes
        val overBytes = cost.over
        val overLimit = overBytes > 0
        val nearLimit = !overLimit && cost.used >= (cost.budget * 0.8)
        val airtimeText = remember(cost.airMs) {
            cost.airMs?.let { ms -> String.format(Locale.US, "%.2f с", ms / 1000.0) }
        }
        val online = snapshot.status == SessionStatus.READY
        val uploading = staged?.phase == StagedPhase.UPLOADING

        // Mention candidates (`@name`) in channels and rooms — computed ONLY when `@` is active, bounded to last 400 messages
        val activeMention = remember(draft, isMany) {
            if (!isMany || draft.selection.start != draft.selection.end) null
            else ComposerEngine.mentionQuery(draft.text, draft.selection.start)
        }
        val mentionPeople = remember(activeMention != null, isMany, messages.size, snapshot.contacts, snapshot.selfInfo?.name) {
            if (!isMany || activeMention == null) emptyList()
            else {
                val selfN = snapshot.selfInfo?.name.orEmpty()
                val seen = LinkedHashSet<String>(64)
                val startIdx = (messages.size - 400).coerceAtLeast(0)
                for (i in messages.lastIndex downTo startIdx) {
                    val s = messages[i].senderName
                    if (!s.isNullOrBlank() && !s.equals(selfN, ignoreCase = true)) {
                        seen.add(s)
                        if (seen.size >= 64) break
                    }
                }
                for (ct in snapshot.contacts) {
                    if (ct.type == 1 && ct.name.isNotBlank() && !ct.name.equals(selfN, ignoreCase = true)) {
                        seen.add(ct.name)
                    }
                }
                seen.toList()
            }
        }
        val mentionMatches = remember(activeMention, mentionPeople) {
            if (activeMention == null) emptyList()
            else ComposerEngine.findMentionMatches(mentionPeople, activeMention.query)
        }

        // Chat body with seamless tiled doodles backdrop
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { hideKeyboard() })
                }
        ) {
            if (backdropEnabled) {
                TiledChatBackdrop(isDark = c.isDark)
            }

            if (visibleMessages.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        color = c.panel.copy(alpha = 0.9f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = if (searching) "Совпадений не найдено" else "Пока тихо.",
                            color = c.textMuted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(
                        count = visibleMessages.size,
                        key = { idx -> visibleMessages[idx].id },
                        contentType = { idx ->
                            val r = prepareRowAt(idx)
                            when {
                                r.showDay -> "day_msg"
                                r.isSoloEmojiText -> "emoji"
                                r.place != null -> "place"
                                r.linkUrls.isNotEmpty() -> "link"
                                r.msg.direction == MessageDirection.OUT -> "out"
                                else -> "in"
                            }
                        }
                    ) { index ->
                        val row = prepareRowAt(index)
                        val msg = row.msg

                        if (row.showDay) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(c.panel)
                                        .padding(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = row.dayLabel,
                                        color = c.textMuted,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }

                        val firstUnreadIndex = if (initialUnread in 1..visibleMessages.size) {
                            visibleMessages.size - initialUnread
                        } else -1
                        if (index == firstUnreadIndex && !searching) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp)
                                    .background(c.accentSubtle)
                                    .padding(vertical = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = pluralRu(initialUnread, "новое сообщение", "новых сообщения", "новых сообщений"),
                                    color = c.accent,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }

                        val isSearchMatch = searching && qLower.isNotEmpty() && index in matchIndexSet
                        val isActiveMatch = (isSearchMatch && matchIndices.getOrNull(matchCursor) == index) || flashMsgId == msg.id
                        val isBlockedSender = isChannel &&
                            msg.direction == MessageDirection.IN &&
                            !msg.senderName.isNullOrBlank() &&
                            msg.senderName in blockedSenders

                        if (isBlockedSender) {
                            Row(
                                modifier = Modifier
                                    .padding(start = 34.dp, top = 4.dp, bottom = 4.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .border(1.dp, c.borderStrong, RoundedCornerShape(14.dp))
                                    .clickable { updateBlockedSenders(blockedSenders - msg.senderName!!) }
                                    .padding(horizontal = 12.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OmmeshIcon(OmmeshIcons.Block, tint = c.textMuted, size = 13.dp)
                                Text(
                                    text = "Скрыто от ${msg.senderName} · показать",
                                    color = c.textMuted,
                                    fontSize = 11.5.sp
                                )
                            }
                        } else {
                            MessageRow(
                                row = row,
                                isChannel = isChannel,
                                largeEmoji = largeEmoji,
                                linkPreviewsEnabled = previewsAutoLoad,
                                selfName = snapshot.selfInfo?.name,
                                scope = scope,
                                reactions = visibleReactionsFor(msg),
                                canReact = canReact(msg) && !selecting,
                                selfLat = snapshot.selfInfo?.lat,
                                selfLon = snapshot.selfInfo?.lon,
                                highlightMatch = isActiveMatch,
                                selecting = selecting,
                                picked = msg.id in selectedIds,
                                onToggleReaction = { emoji -> reactToMessage(msg, emoji) },
                                onReply = { startReply(msg) },
                                onJumpToQuote = { mention, quote ->
                                    val qPrefix = quote?.removeSuffix("...")?.trim().orEmpty()
                                    val targetIdx = visibleMessages.indexOfLast { candidate ->
                                        candidate.id != msg.id &&
                                            (mention == null || candidate.senderName.equals(mention, ignoreCase = true) || (!isChannel && candidate.direction == MessageDirection.IN)) &&
                                            (qPrefix.isEmpty() ||
                                                candidate.text.contains(qPrefix, ignoreCase = true) ||
                                                SharedDomainText.decodeLookalikes(candidate.text).contains(qPrefix, ignoreCase = true))
                                    }
                                    if (targetIdx >= 0) {
                                        flashMsgId = visibleMessages[targetIdx].id
                                        scope.launch { listState.animateScrollToItem(targetIdx) }
                                    }
                                },
                                onOpenPlace = {
                                    hideKeyboard()
                                    inspectedPlace = it
                                },
                                onSenderClick = {
                                    hideKeyboard()
                                    val sender = msg.senderName?.ifBlank { null }
                                    if (sender != null && !selecting) {
                                        val found = snapshot.contacts.filter { it.name.equals(sender, ignoreCase = true) }
                                        when {
                                            found.size == 1 && onOpenContactProfile != null -> onOpenContactProfile(found[0].publicKey)
                                            found.size > 1 -> whoPickMatches = sender to found
                                            else -> whoUnknownMsg = msg
                                        }
                                    }
                                },
                                onClick = {
                                    hideKeyboard()
                                    if (selecting) toggleSelect(msg.id)
                                    else inspectedMsg = msg
                                },
                                onLongClick = { yPx ->
                                    hideKeyboard()
                                    if (!selecting) {
                                        holdMenuExpanded = false
                                        longPressTarget = msg to yPx
                                    }
                                }
                            )
                        }
                    }
                }
            }

            val showComposeTag = !selecting && !nothing && mentionMatches.isEmpty()

            // `.chat-jump` isolated into its own composable so scrolling NEVER recomposes ConversationScreen!
            ChatJumpButtonOverlay(
                listState = listState,
                totalCount = visibleMessages.size,
                initialUnread = initialUnread,
                onJumpBottom = {
                    scope.launch {
                        if (visibleMessages.isNotEmpty()) {
                            val last = visibleMessages.lastIndex
                            if (kotlin.math.abs(last - listState.firstVisibleItemIndex) > 40) {
                                listState.scrollToItem(last)
                            } else {
                                listState.animateScrollToItem(last)
                            }
                        }
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 12.dp, bottom = if (showComposeTag) 34.dp else 14.dp)
            )

            // Exact floating `.compose-pop` mention autocomplete (Composer.tsx:658-676, composer.css)
            if (!selecting && activeMention != null && mentionMatches.isNotEmpty()) {
                Surface(
                    color = c.elevated,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, c.borderStrong),
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp)
                        .heightIn(max = 190.dp)
                ) {
                    LazyColumn(modifier = Modifier.padding(4.dp)) {
                        itemsIndexed(mentionMatches) { _, who ->
                            val tag = ComposerEngine.mentionOf(who)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        val start = activeMention.start
                                        val end = draft.selection.start.coerceAtLeast(start)
                                        val next = draft.text.substring(0, start) + tag + draft.text.substring(end)
                                        val caret = start + tag.length
                                        draft = TextFieldValue(next, selection = TextRange(caret))
                                        onDraftChange(next)
                                    }
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OmmeshAvatar(name = who, size = 24.dp)
                                Text(
                                    text = who,
                                    color = c.text,
                                    fontSize = 13.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "${ComposerEngine.utf8Bytes(tag)} Б",
                                    color = c.textFaint,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }
            }

            // Exact floating `.compose-tag` (Composer.tsx:678-692, composer.css:233-258):
            // floats over the bottom-right of the chat list with transparent surroundings and shows LoRa airtime.
            if (showComposeTag) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 18.dp, bottom = 0.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(c.bg)
                        .border(
                            1.dp,
                            when {
                                overLimit -> c.danger.copy(alpha = 0.5f)
                                nearLimit -> c.warning.copy(alpha = 0.5f)
                                else -> c.border
                            },
                            RoundedCornerShape(4.dp)
                        )
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        when {
                            overLimit -> {
                                Text(
                                    text = "$overBytes Б сверх",
                                    color = c.danger,
                                    style = COMPOSE_TAG_STYLE
                                )
                            }
                            nearLimit -> {
                                Text(
                                    text = "$shownUsed / $shownBudget Б",
                                    color = c.warning,
                                    style = COMPOSE_TAG_STYLE
                                )
                            }
                            else -> {
                                Text(
                                    text = "$shownUsed Б",
                                    color = c.textMuted,
                                    style = COMPOSE_TAG_STYLE
                                )
                                if (savedBytes > 0) {
                                    Text(
                                        text = " −$savedBytes",
                                        color = c.success,
                                        style = COMPOSE_TAG_STYLE
                                    )
                                }
                                if (airtimeText != null) {
                                    Text(
                                        text = " · $airtimeText",
                                        color = c.textMuted,
                                        style = COMPOSE_TAG_STYLE
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Floating toast feedback (supports detail + action button like web toast.ts)
            androidx.compose.animation.AnimatedVisibility(
                visible = toastState != null,
                enter = fadeIn(tween(150)),
                exit = fadeOut(tween(200)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                val t = toastState
                if (t != null) {
                    Surface(
                        color = c.elevated.copy(alpha = 0.97f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, c.borderStrong),
                        shadowElevation = 6.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f, fill = false)) {
                                Text(
                                    text = t.title,
                                    color = c.text,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                if (!t.detail.isNullOrBlank()) {
                                    Text(
                                        text = t.detail,
                                        color = c.textMuted,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                            if (!t.actionLabel.isNullOrBlank() && t.onAction != null) {
                                Text(
                                    text = t.actionLabel,
                                    color = c.accent,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable {
                                            val act = t.onAction
                                            toastState = null
                                            act()
                                        }
                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Overflow recovery options (Composer.tsx:650-655)
        val longLink = remember(overLimit, draft.text) {
            if (overLimit) ComposerEngine.longestLink(draft.text) else null
        }
        val hasCyr = remember(overLimit, draft.text) {
            overLimit && ComposerEngine.hasCyrillic(draft.text)
        }
        val cursiveCost = remember(overLimit, packCursive, hasCyr, bodyTrim) {
            if (!overLimit || packCursive || !hasCyr) null
            else {
                val all = ComposerEngine.utf8Bytes(ComposerEngine.packLookalikes(bodyTrim, on = true, near = true, cursive = true))
                if (all < packedBodyBytes) all else null
            }
        }
        val translitCost = remember(overLimit, hasCyr, bodyTrim, packOn, packCursive) {
            if (!overLimit || !hasCyr) null
            else ComposerEngine.utf8Bytes(
                ComposerEngine.packLookalikes(
                    ComposerEngine.translit(bodyTrim),
                    on = packOn,
                    near = packCursive,
                    cursive = packCursive
                )
            )
        }
        val splitCount = remember(overLimit, packedBody, textBudget) {
            if (overLimit) ComposerEngine.splitParts(packedBody, textBudget).size else 0
        }

        if (selecting) {
            // Exact `.chat-pick-bar` (messages.css:528-564)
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
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    val pickedText = remember(selectedIds, visibleMessages, readCyrillic) {
                        visibleMessages.filter { it.id in selectedIds }.joinToString("\n") { m ->
                            val shown = if (readCyrillic) SharedDomainText.decodeLookalikes(m.text) else m.text
                            if (isChannel && !m.senderName.isNullOrBlank()) "${m.senderName}: $shown" else shown
                        }
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 52.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = selectedIds.isNotEmpty()) {
                                copyToClipboard(context, "messages", pickedText)
                                showToast("Скопировано")
                                selecting = false
                                selectedIds = emptySet()
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        OmmeshIcon(OmmeshIcons.Copy, tint = c.text, size = 19.dp)
                        Spacer(Modifier.height(3.dp))
                        Text("Копировать", color = c.text, fontSize = 11.sp)
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 52.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = selectedIds.isNotEmpty()) {
                                sharePlainText(context, pickedText)
                                selecting = false
                                selectedIds = emptySet()
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        OmmeshIcon(OmmeshIcons.Share, tint = c.text, size = 19.dp)
                        Spacer(Modifier.height(3.dp))
                        Text("Поделиться", color = c.text, fontSize = 11.sp)
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 52.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(enabled = selectedIds.isNotEmpty()) {
                                val toDelete = selectedIds.toList()
                                selecting = false
                                selectedIds = emptySet()
                                toDelete.forEach(onDeleteMessage)
                                showToast("Удалено")
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        OmmeshIcon(OmmeshIcons.Trash, tint = c.danger, size = 19.dp)
                        Spacer(Modifier.height(3.dp))
                        Text("Удалить", color = c.danger, fontSize = 11.sp)
                    }
                }
            }
        } else {
            val (composerCornerBottom, _) = rememberBottomCornerClearance()
            val imeVisible = androidx.compose.foundation.layout.WindowInsets.ime.getBottom(LocalDensity.current) > 0
            val composerBottomPad = if (imeVisible) 8.dp else 8.dp + composerCornerBottom
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.bg)
                    .navigationBarsPadding()
                    .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = composerBottomPad)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .border(
                                1.dp,
                                if (draft.text.isNotEmpty() || replyTarget != null || place != null) c.textFaint else c.borderStrong,
                                RoundedCornerShape(16.dp)
                            )
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            // Exact `.compose-bar` INSIDE `.compose-box` (orig_msg_reply_bar.png / Composer.tsx:693-705)
                            val rt = replyTarget
                            if (rt != null) {
                                val replyAuthor = rt.senderName?.ifBlank { null }
                                    ?: if (rt.direction == MessageDirection.OUT) (snapshot.selfInfo?.name ?: "Вы") else title
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OmmeshIcon(OmmeshIcons.Reply, tint = c.accent, size = 15.dp)
                                    Text(
                                        text = replyAuthor,
                                        color = c.accent,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (mentionBytes > 0) {
                                        Text(
                                            text = "+$mentionBytes Б",
                                            color = c.textFaint,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                    OmmeshIconButton(onClick = { cancelReply() }, size = 24.dp) {
                                        OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 14.dp)
                                    }
                                }
                                HorizontalDivider(
                                    color = c.text.copy(alpha = 0.12f),
                                    thickness = 1.dp
                                )
                            }

                            // Exact `PlacePanel` / `PlaceBar` inside `.compose-box` (Composer.tsx:706-719)
                            if (place != null) {
                                if (place.open) {
                                    PlaceComposerPanel(
                                        place = place,
                                        phoneProblem = phoneState.problem,
                                        radioAt = radioAt,
                                        onSelectSource = { src ->
                                            when (src) {
                                                PlaceSource.POINT -> placePickerOpen = true
                                                PlaceSource.PHONE -> {
                                                    val fix = phoneState.fix
                                                    PlaceDraftStore.update(context, radioKey, conversationId) {
                                                        it.copy(
                                                            source = PlaceSource.PHONE,
                                                            lat = fix?.lat ?: it.lat,
                                                            lon = fix?.lon ?: it.lon,
                                                            accuracy = fix?.accuracy
                                                        )
                                                    }
                                                    if (fix == null || phoneState.problem == LocateProblem.DENIED || phoneState.problem == LocateProblem.OFF) {
                                                        requestPhoneFixIfNeeded()
                                                    }
                                                }
                                                PlaceSource.RADIO -> {
                                                    if (radioAt == null) {
                                                        showToast("У радио нет координат")
                                                    } else {
                                                        PlaceDraftStore.update(context, radioKey, conversationId) {
                                                            it.copy(source = PlaceSource.RADIO, lat = radioAt.lat, lon = radioAt.lon, accuracy = null)
                                                        }
                                                    }
                                                }
                                            }
                                        },
                                        onSelectRough = { r ->
                                            PlaceDraftStore.update(context, radioKey, conversationId) { it.copy(rough = r) }
                                        },
                                        onPickPoint = { placePickerOpen = true },
                                        onRemove = { PlaceDraftStore.set(context, radioKey, conversationId, null) }
                                    )
                                } else {
                                    PlaceComposerBar(
                                        place = place,
                                        phoneProblem = phoneState.problem,
                                        onOpen = {
                                            hideKeyboard()
                                            PlaceDraftStore.update(context, radioKey, conversationId) { it.copy(open = true) }
                                        },
                                        onRemove = { PlaceDraftStore.set(context, radioKey, conversationId, null) }
                                    )
                                }
                            }

                            // Exact `.compose-over` recovery bar inside `.compose-box` (Composer.tsx:720-752)
                            if (overLimit || cursiveOverride) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = if (overLimit) "$overBytes Б сверх лимита · радио берёт $textBudget"
                                        else "В этом сообщении ещё т → m, п → n, и → u, у → y",
                                        color = if (overLimit) c.danger else c.textMuted,
                                        fontSize = 12.5.sp
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (overLimit && longLink != null) {
                                            ComposerRecoveryChip(
                                                label = if (shorteningLink) "Сокращаю…" else "Сократить",
                                                cost = "живёт сутки",
                                                enabled = !shorteningLink
                                            ) {
                                                shorteningLink = true
                                                scope.launch {
                                                    val res = ComposerEngine.shortenLink(longLink.href)
                                                    shorteningLink = false
                                                    res.onSuccess { short ->
                                                        val cur = draft.text
                                                        val idx = cur.indexOf(longLink.text)
                                                        if (idx >= 0) {
                                                            val next = cur.substring(0, idx) + short + cur.substring(idx + longLink.text.length)
                                                            draft = TextFieldValue(next, selection = TextRange(next.length))
                                                            onDraftChange(next)
                                                        }
                                                    }.onFailure { err ->
                                                        showToast(if (err.message == "busy") "Сервер просит подождать" else "Не удалось сократить ссылку")
                                                    }
                                                }
                                            }
                                        }
                                        if (overLimit && longLink == null && splitCount >= 2) {
                                            ComposerRecoveryChip(label = "Разбить на $splitCount") {
                                                val parts = ComposerEngine.splitParts(packedBody, textBudget)
                                                val p = place
                                                val firstLead = mentionPrefix + if (p != null) {
                                                    if (p.source != PlaceSource.POINT) PlaceDraftStore.rememberRough(context, radioKey, conversationId, p.rough)
                                                    PlaceDraftStore.set(context, radioKey, conversationId, null)
                                                    "${p.wireLine()} "
                                                } else ""
                                                draft = TextFieldValue("")
                                                replyTarget = null
                                                autoQuoteLine = ""
                                                cursiveOverride = false
                                                onDraftChange("")
                                                parts.forEachIndexed { idx, part ->
                                                    onSend((if (idx == 0) firstLead else "") + part)
                                                }
                                            }
                                        }
                                        if (cursiveOverride) {
                                            ComposerRecoveryChip(label = "✓ Как в рукописном", active = true) {
                                                cursiveOverride = false
                                            }
                                        } else if (cursiveCost != null) {
                                            ComposerRecoveryChip(
                                                label = "Как в рукописном",
                                                cost = if (cursiveCost <= textBudget) "влезает" else "−${packedBodyBytes - cursiveCost} Б"
                                            ) {
                                                cursiveOverride = true
                                            }
                                        }
                                        if (translitCost != null) {
                                            ComposerRecoveryChip(
                                                label = "Транслит",
                                                cost = if (translitCost <= textBudget) "влезает" else "−${packedBodyBytes - translitCost} Б"
                                            ) {
                                                val next = ComposerEngine.translit(draft.text)
                                                draft = TextFieldValue(next, selection = TextRange(next.length))
                                                onDraftChange(next)
                                            }
                                        }
                                    }
                                }
                                HorizontalDivider(color = c.text.copy(alpha = 0.12f), thickness = 1.dp)
                            }

                            // Exact `.attach-bar` inside `.compose-box` (Composer.tsx:753-778)
                            val curStaged = staged
                            if (curStaged != null) {
                                AttachComposerBar(
                                    staged = curStaged,
                                    onRetry = { startUpload(curStaged.kind, curStaged.picked) },
                                    onCancel = { dropStaged() }
                                )
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(3.dp),
                                verticalAlignment = Alignment.Bottom
                            ) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 36.dp)
                                        .padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    BasicTextField(
                                        value = draft,
                                        onValueChange = {
                                            draft = it
                                            val cleanDraft = if (autoQuoteLine.isNotEmpty() && it.text.startsWith(autoQuoteLine)) {
                                                it.text.removePrefix(autoQuoteLine)
                                            } else {
                                                it.text
                                            }
                                            onDraftChange(cleanDraft)
                                        },
                                        textStyle = TextStyle(
                                            color = c.text,
                                            fontSize = 16.sp,
                                            lineHeight = 22.sp
                                        ),
                                        cursorBrush = SolidColor(c.accent),
                                        maxLines = 5,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRequester(composerFocusRequester)
                                            .onFocusChanged { st ->
                                                if (st.isFocused && place?.open == true) {
                                                    PlaceDraftStore.update(context, radioKey, conversationId) { it.copy(open = false) }
                                                }
                                            }
                                    )
                                }

                                // Attach button — ALWAYS visible, hold 480ms with ring to open menu, tap shows hint (Composer.tsx:832-846)
                                val attachReady = AttachmentsEngine.attachmentsReady(attachSettings)
                                HoldRingButton(
                                    onTap = {
                                        if (!attachReady) askForBucket()
                                        else showToast("Удерживайте, чтобы приложить")
                                    },
                                    onHold = {
                                        if (!attachReady) askForBucket()
                                        else {
                                            hideKeyboard()
                                            attachMenuOpen = true
                                        }
                                    },
                                    showHoldRing = true
                                ) { holding ->
                                    OmmeshIcon(
                                        OmmeshIcons.Attach,
                                        tint = if (holding) c.accent else c.textMuted,
                                        size = 18.dp
                                    )
                                }

                                // Right button: Uploading -> Clock; Nothing -> Pin (hold 480ms); Place locating -> disabled Send; Over -> red Send; Ready/Queue -> Send/Clock (hold for raw send menu)
                                val sendNow: (Boolean) -> Unit = { raw ->
                                    val p = place
                                    val rawFits = typedBodyBytes <= textBudget
                                    if (!nothing && !(p != null && !p.isReady()) && !(if (raw) !rawFits else overLimit) && !uploading) {
                                        val pLine = if (p != null) {
                                            if (p.source != PlaceSource.POINT) {
                                                PlaceDraftStore.rememberRough(context, radioKey, conversationId, p.rough)
                                            }
                                            PlaceDraftStore.set(context, radioKey, conversationId, null)
                                            if (emptyText) p.wireLine() else "${p.wireLine()} "
                                        } else ""
                                        val bodyPart = if (emptyText) "" else if (raw) bodyTrim else packedBody
                                        onSend(mentionPrefix + pLine + bodyPart)
                                        draft = TextFieldValue("")
                                        replyTarget = null
                                        autoQuoteLine = ""
                                        cursiveOverride = false
                                        onDraftChange("")
                                    }
                                }

                                when {
                                    uploading -> {
                                        Box(modifier = Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                                            OmmeshIcon(OmmeshIcons.Clock, tint = c.textFaint, size = 18.dp)
                                        }
                                    }
                                    nothing -> {
                                        HoldRingButton(
                                            onTap = { showToast("Удерживайте, чтобы отправить место") },
                                            onHold = { attachPlace() },
                                            showHoldRing = true
                                        ) {
                                            OmmeshIcon(OmmeshIcons.Location, tint = c.accent, size = 19.dp)
                                        }
                                    }
                                    place != null && !place.isReady() -> {
                                        Box(modifier = Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                                            OmmeshIcon(OmmeshIcons.Send, tint = c.textFaint, size = 18.dp)
                                        }
                                    }
                                    overLimit -> {
                                        Box(modifier = Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                                            OmmeshIcon(OmmeshIcons.Send, tint = c.danger, size = 18.dp)
                                        }
                                    }
                                    online -> {
                                        HoldRingButton(
                                            onTap = { sendNow(false) },
                                            onHold = { if (savedBytes > 0) sendMenuOpen = true },
                                            background = c.accent,
                                            showHoldRing = false
                                        ) {
                                            OmmeshIcon(OmmeshIcons.Send, tint = c.accentContrast, size = 18.dp)
                                        }
                                    }
                                    else -> {
                                        HoldRingButton(
                                            onTap = { sendNow(false) },
                                            onHold = { if (savedBytes > 0) sendMenuOpen = true },
                                            background = c.chrome,
                                            showHoldRing = false
                                        ) {
                                            OmmeshIcon(OmmeshIcons.Clock, tint = c.text, size = 18.dp)
                                        }
                                    }
                                }
                            }

                            // Exact `.compose-meter` with 16-byte cipher block ticks (composer.css:186-232)
                            if (draft.text.isNotEmpty() || replyTarget != null || place != null) {
                                val fraction = ((cost.prefix + cost.used).toFloat() / ceiling.toFloat()).coerceIn(0.02f, 1f)
                                val barColor = when {
                                    overLimit -> c.danger
                                    nearLimit -> c.warning
                                    else -> c.accent
                                }
                                val tickColor = c.textFaint.copy(alpha = 0.45f)
                                val blockEdges = remember(ceiling) { ComposerEngine.blockEdges(ceiling) }
                                Canvas(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp)
                                        .height(3.dp)
                                ) {
                                    val w = size.width
                                    val h = size.height
                                    drawRoundRect(
                                        color = barColor,
                                        size = androidx.compose.ui.geometry.Size(w * fraction, h),
                                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(h, h)
                                    )
                                    for (edge in blockEdges) {
                                        val x = w * (edge.toFloat() / ceiling.toFloat())
                                        drawLine(
                                            color = tickColor,
                                            start = Offset(x, 0f),
                                            end = Offset(x, h),
                                            strokeWidth = 1.dp.toPx()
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

        // Exact floating `HoldMenu` overlay (Menu.tsx:271-440, EmojiPicker.tsx & orig_msg_longpress.png)
        val lpTarget = longPressTarget
        if (lpTarget != null) {
            val (lpRaw, anchorYPx) = lpTarget
            val lpMsg = messages.lastOrNull { it.id == lpRaw.id } ?: lpRaw
            val lpCanReact = canReact(lpMsg)
            val lpMineEmoji = ownReactionEmoji(lpMsg.reactions, selfName)
            val lpIsOut = lpMsg.direction == MessageDirection.OUT
            val lpFailed = lpIsOut && lpMsg.status == MessageStatus.FAILED
            val lpSender = lpMsg.senderName?.ifBlank { null }
            val lpIsBlocked = lpSender != null && lpSender in blockedSenders
            val density = LocalDensity.current
            val screenH = LocalConfiguration.current.screenHeightDp.dp
            val anchorYDp = with(density) { anchorYPx.toDp() }
            val topSafe = 84.dp
            val openPickerH = 352.dp
            val tallPickerH = (screenH - topSafe - 110.dp).coerceAtLeast(openPickerH)
            val approxMenuH = when {
                holdMenuExpanded -> openPickerH
                isChannel && !lpIsOut && lpSender != null -> 380.dp
                else -> 300.dp
            }
            val maxTopForBubble = (screenH - approxMenuH - 130.dp).coerceAtLeast(topSafe)
            val compactBubbleTop = anchorYDp.coerceIn(topSafe, maxTopForBubble)
            // Expand progress: 0f = compact floating rounded card under bubble, 1f = full tall sheet at topSafe
            val riseRangePx = with(density) { (compactBubbleTop - topSafe).coerceAtLeast(120.dp).toPx() }
            val foldThresholdPx = riseRangePx + with(density) { 100.dp.toPx() }
            var sheetOffsetPx by remember(lpMsg.id, holdMenuExpanded) {
                mutableFloatStateOf(if (holdMenuExpanded) riseRangePx else 0f)
            }
            var animJob by remember(lpMsg.id, holdMenuExpanded) { mutableStateOf<kotlinx.coroutines.Job?>(null) }
            val stripEmojis = remember(lpMsg.id, holdMenuExpanded) { ReactionStore.strip(context) }

            fun animateSheetTo(target: Float, onDone: (() -> Unit)? = null) {
                animJob?.cancel()
                val start = sheetOffsetPx
                animJob = scope.launch {
                    animate(
                        initialValue = start,
                        targetValue = target,
                        animationSpec = tween(180)
                    ) { value, _ -> sheetOffsetPx = value }
                    onDone?.invoke()
                }
            }

            fun settleSheet(velocityY: Float = 0f) {
                val cur = sheetOffsetPx
                when {
                    cur > foldThresholdPx || (velocityY > 1400f && cur > riseRangePx * 0.9f) -> {
                        holdMenuExpanded = false
                    }
                    velocityY < -500f -> animateSheetTo(0f)
                    velocityY > 500f -> animateSheetTo(riseRangePx)
                    cur < riseRangePx * 0.5f -> animateSheetTo(0f)
                    else -> animateSheetTo(riseRangePx)
                }
            }

            val emojiNestedScroll = remember(lpMsg.id, holdMenuExpanded, riseRangePx) {
                object : NestedScrollConnection {
                    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                        if (available.y < 0f && sheetOffsetPx > 0f) {
                            animJob?.cancel()
                            val prev = sheetOffsetPx
                            val next = (prev + available.y).coerceAtLeast(0f)
                            sheetOffsetPx = next
                            return Offset(0f, next - prev)
                        }
                        return Offset.Zero
                    }

                    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                        if (available.y > 0f) {
                            animJob?.cancel()
                            val prev = sheetOffsetPx
                            val next = (prev + available.y).coerceIn(0f, foldThresholdPx + 60f)
                            sheetOffsetPx = next
                            return Offset(0f, next - prev)
                        }
                        return Offset.Zero
                    }

                    override suspend fun onPreFling(available: Velocity): Velocity {
                        if (available.y < -400f && sheetOffsetPx > 0f) {
                            animateSheetTo(0f)
                            return available
                        }
                        if (available.y > 400f && sheetOffsetPx > 0f) {
                            settleSheet(available.y)
                            return available
                        }
                        return Velocity.Zero
                    }

                    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                        if (sheetOffsetPx > 0f && sheetOffsetPx != riseRangePx) {
                            settleSheet(available.y)
                        }
                        return Velocity.Zero
                    }
                }
            }

            val bubbleTravelPx = with(density) { (compactBubbleTop - topSafe).coerceAtLeast(0.dp).toPx() }
            val openPickerHPx = with(density) { openPickerH.toPx() }
            val tallPickerHPx = with(density) { tallPickerH.toPx() }
            val corner18Px = with(density) { 18.dp.toPx() }
            // Pure GPU Draw-phase rounded clip shape (ZERO Measure/Layout passes while dragging!)
            val dynamicPickerShape = remember(riseRangePx, openPickerHPx, tallPickerHPx, corner18Px) {
                object : Shape {
                    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: LayoutDirection, density: Density): Outline {
                        val frac = (1f - (sheetOffsetPx / riseRangePx)).coerceIn(0f, 1f)
                        val visH = (openPickerHPx + (tallPickerHPx - openPickerHPx) * frac).coerceIn(1f, size.height)
                        return Outline.Rounded(
                            RoundRect(
                                left = 0f,
                                top = 0f,
                                right = size.width,
                                bottom = visH,
                                cornerRadius = CornerRadius(corner18Px, corner18Px)
                            )
                        )
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        hideKeyboard()
                        longPressTarget = null
                        holdMenuExpanded = false
                    }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            top = if (holdMenuExpanded) topSafe else compactBubbleTop,
                            start = if (holdMenuExpanded) 8.dp else if (lpIsOut) 12.dp else if (isChannel) 46.dp else 12.dp,
                            end = if (holdMenuExpanded) 8.dp else 12.dp
                        )
                        .graphicsLayer {
                            translationY = if (holdMenuExpanded) {
                                val frac = (1f - (sheetOffsetPx / riseRangePx)).coerceIn(0f, 1f)
                                if (sheetOffsetPx <= riseRangePx) bubbleTravelPx * (1f - frac)
                                else bubbleTravelPx + (sheetOffsetPx - riseRangePx)
                            } else 0f
                        },
                    horizontalAlignment = if (lpIsOut) Alignment.End else Alignment.Start
                ) {
                    // Bright lifted message bubble (scale 1.02 + shadow, Menu.tsx)
                    Box(
                        modifier = Modifier
                            .padding(
                                start = if (holdMenuExpanded && !lpIsOut && isChannel) 38.dp else 0.dp,
                                end = if (holdMenuExpanded && lpIsOut) 4.dp else 0.dp
                            )
                            .scale(1.02f)
                            .shadow(10.dp, RoundedCornerShape(16.dp))
                    ) {
                        MessageBubbleSurface(
                            msg = lpMsg,
                            showSender = isChannel && !lpIsOut && !lpSender.isNullOrBlank(),
                            selfName = snapshot.selfInfo?.name,
                            timeStr = if (lpMsg.timestamp > 0) timeFmt.format(Date(lpMsg.timestamp * 1000L)) else "",
                            reactions = visibleReactionsFor(lpMsg),
                            canReact = false,
                            selfLat = snapshot.selfInfo?.lat,
                            selfLon = snapshot.selfInfo?.lon,
                            readCyrillic = readCyrillic,
                            linkPreviewsAllowed = previewsAllowed,
                            linkPreviewsEnabled = previewsAutoLoad,
                            highlightMatch = false,
                            picked = false,
                            onToggleReaction = {},
                            onJumpToQuote = { _, _ -> },
                            onOpenPlace = {},
                            onClick = {},
                            onLongClick = {}
                        )
                    }

                    Spacer(Modifier.height(8.dp))

                    // Fixed tallPickerH + GPU Draw-phase rounded clip = ZERO relayouts during drag/fling!
                    Surface(
                        color = c.elevated,
                        shape = if (holdMenuExpanded) dynamicPickerShape else RoundedCornerShape(14.dp),
                        shadowElevation = if (holdMenuExpanded) 0.dp else 14.dp,
                        modifier = Modifier
                            .then(
                                if (holdMenuExpanded) Modifier
                                    .fillMaxWidth()
                                    .height(tallPickerH)
                                    .graphicsLayer {
                                        clip = true
                                        shape = dynamicPickerShape
                                    }
                                else Modifier.width(250.dp)
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {}
                    ) {
                        if (holdMenuExpanded && lpCanReact) {
                            OmmeshEmojiPicker(
                                context = context,
                                activeEmoji = lpMineEmoji,
                                fixedListHeight = (tallPickerH - 64.dp).coerceAtLeast(280.dp),
                                nestedScrollConnection = emojiNestedScroll,
                                onExpandFull = { animateSheetTo(0f) },
                                onToggleExpand = {
                                    animateSheetTo(if (sheetOffsetPx > riseRangePx * 0.5f) 0f else riseRangePx)
                                },
                                onDragHandle = { dy ->
                                    animJob?.cancel()
                                    sheetOffsetPx = (sheetOffsetPx + dy).coerceIn(0f, foldThresholdPx + 60f)
                                },
                                onDragHandleEnd = { settleSheet() },
                                onPick = { emoji ->
                                    reactToMessage(lpMsg, emoji)
                                    longPressTarget = null
                                    holdMenuExpanded = false
                                },
                                onFold = {
                                    holdMenuExpanded = false
                                }
                            )
                        } else {
                            Column(modifier = Modifier.padding(vertical = 6.dp)) {
                                if (lpCanReact) {
                                    // `.react-strip` (sheets.css:102-140)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        stripEmojis.forEach { emoji ->
                                            val active = lpMineEmoji == emoji
                                            Box(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(42.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(if (active) c.accentSubtle else Color.Transparent)
                                                    .clickable {
                                                        reactToMessage(lpMsg, emoji)
                                                        longPressTarget = null
                                                    },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(text = emoji, fontSize = 23.sp)
                                            }
                                        }
                                        Box(
                                            modifier = Modifier
                                                .size(34.dp)
                                                .clickable { holdMenuExpanded = true },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(28.dp)
                                                    .clip(CircleShape)
                                                    .background(c.panel),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                OmmeshIcon(OmmeshIcons.ChevronDown, tint = c.textMuted, size = 15.dp)
                                            }
                                        }
                                    }

                                    // `.hold-menu-sep` (6dp, sheets.css:96-100)
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp)
                                            .height(6.dp)
                                            .background(c.hover)
                                    )
                                }

                                HoldMenuRow(
                                    icon = OmmeshIcons.Reply,
                                    label = "Ответить",
                                    onClick = {
                                        longPressTarget = null
                                        startReply(lpMsg)
                                    }
                                )
                                HoldMenuRow(
                                    icon = OmmeshIcons.Copy,
                                    label = "Копировать текст",
                                    onClick = {
                                        val txt = if (readCyrillic) SharedDomainText.decodeLookalikes(lpMsg.text) else lpMsg.text
                                        copyToClipboard(context, "message", txt)
                                        showToast("Скопировано")
                                        longPressTarget = null
                                    }
                                )
                                HoldMenuRow(
                                    icon = OmmeshIcons.Share,
                                    label = "Поделиться",
                                    onClick = {
                                        val txt = if (readCyrillic) SharedDomainText.decodeLookalikes(lpMsg.text) else lpMsg.text
                                        longPressTarget = null
                                        sharePlainText(context, txt)
                                    }
                                )
                                HoldMenuRow(
                                    icon = OmmeshIcons.Select,
                                    label = "Выбрать",
                                    onClick = {
                                        longPressTarget = null
                                        selecting = true
                                        selectedIds = setOf(lpMsg.id)
                                    }
                                )
                                if (lpFailed) {
                                    HoldMenuRow(
                                        icon = OmmeshIcons.Alert,
                                        label = "Отправить снова",
                                        onClick = {
                                            longPressTarget = null
                                            onRetryMessage(lpMsg.id, false)
                                        }
                                    )
                                }
                                HoldMenuRow(
                                    icon = OmmeshIcons.Nodes,
                                    label = "Путь сообщения",
                                    onClick = {
                                        longPressTarget = null
                                        inspectedMsg = lpMsg
                                    }
                                )
                                HoldMenuRow(
                                    icon = OmmeshIcons.Trash,
                                    label = "Удалить сообщение",
                                    danger = true,
                                    onClick = {
                                        longPressTarget = null
                                        onDeleteMessage(lpMsg.id)
                                        showToast("Сообщение удалено")
                                    }
                                )

                                if (isChannel && !lpIsOut && !lpSender.isNullOrBlank()) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp)
                                            .height(6.dp)
                                            .background(c.hover)
                                    )
                                    HoldMenuRow(
                                        icon = OmmeshIcons.Block,
                                        label = if (lpIsBlocked) "Разблокировать «$lpSender»" else "Заблокировать «$lpSender»",
                                        hint = if (!lpIsBlocked) "Всех, кто подписывается этим именем" else null,
                                        danger = !lpIsBlocked,
                                        onClick = {
                                            updateBlockedSenders(
                                                if (lpIsBlocked) blockedSenders - lpSender else blockedSenders + lpSender
                                            )
                                            longPressTarget = null
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Exact `"Путь сообщения"` Sheet (orig_msg_details.png / messages.css:610-652)
    val detailRaw = inspectedMsg
    if (detailRaw != null) {
        val detailMsg = messages.lastOrNull { it.id == detailRaw.id } ?: detailRaw
        val detailReacts = visibleReactionsFor(detailMsg)
        val secFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
        val sentStr = if (detailMsg.timestamp > 0) secFmt.format(Date(detailMsg.timestamp * 1000L)) else null
        val byteCount = remember(detailMsg.text) { detailMsg.text.toByteArray(Charsets.UTF_8).size }
        val leadText = when {
            detailMsg.hops == 0 && detailMsg.snr != null ->
                String.format(Locale.US, "Дошло напрямую (SNR %+.1f дБ).", detailMsg.snr)
            detailMsg.hops == 0 -> "Дошло напрямую."
            detailMsg.roundTripMs != null -> "Подтверждено за ${detailMsg.roundTripMs} мс."
            !detailMsg.error.isNullOrBlank() -> detailMsg.error
            else -> "Маршрут неизвестен."
        }
        val explainText = when {
            detailMsg.hops != null && detailMsg.hops > 0 ->
                "Радио передало только число хопов (${detailMsg.hops}): сам пакет не был услышан, пока приложение слушало."
            detailMsg.snr != null ->
                String.format(Locale.US, "Сигнал при приёме: %+.1f дБ.", detailMsg.snr)
            detailMsg.direction == MessageDirection.OUT ->
                "Передано с этого радио по эфиру."
            else ->
                "Подробности маршрута не сохранились для этого пакета."
        }
        ModalBottomSheet(
            onDismissRequest = { inspectedMsg = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.elevated,
            dragHandle = {
                Box(
                    modifier = Modifier
                        .padding(top = 10.dp, bottom = 4.dp)
                        .width(36.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(c.borderStrong)
                )
            }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 26.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Путь сообщения",
                    color = c.text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = leadText,
                    color = c.text,
                    fontSize = 14.5.sp,
                    lineHeight = 20.sp
                )
                Text(
                    text = explainText,
                    color = c.textMuted,
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp
                )
                val metaLine = buildList {
                    if (sentStr != null) add("Отправлено в $sentStr по часам отправителя")
                    if (detailMsg.hops != null) add("хопов: ${detailMsg.hops}")
                    if (detailMsg.snr != null) add(String.format(Locale.US, "SNR %+.1f дБ", detailMsg.snr))
                    add("$byteCount байт")
                }.joinToString(" · ")
                Text(
                    text = metaLine,
                    color = c.textFaint,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                )
                if (detailReacts.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        detailReacts.forEach { group ->
                            val who = buildList {
                                if (group.mine) add("Вы")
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
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (detailMsg.direction == MessageDirection.OUT) {
                        dev.cm4ker.meshnet.app.ui.components.OmmeshButton(
                            onClick = {
                                val retryId = detailMsg.id
                                inspectedMsg = null
                                onRetryMessage(retryId, true)
                                showToast("Отправлено повторно")
                            },
                            variant = dev.cm4ker.meshnet.app.ui.components.OmmeshButtonVariant.PRIMARY,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Повторить по сети", color = c.accentContrast, fontSize = 13.sp)
                        }
                    }
                    dev.cm4ker.meshnet.app.ui.components.OmmeshButton(
                        onClick = {
                            val txt = if (readCyrillic) SharedDomainText.decodeLookalikes(detailMsg.text) else detailMsg.text
                            copyToClipboard(context, "message", txt)
                            inspectedMsg = null
                            showToast("Скопировано")
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Копировать", color = c.text, fontSize = 13.sp)
                    }
                }
            }
        }
    }

    // Attach Menu Sheet (Фото / Файл — opened by holding the paperclip 480ms)
    if (attachMenuOpen) {
        AttachMenuSheet(
            onPickPhoto = { photoPickerLauncher.launch("image/*") },
            onPickFile = { filePickerLauncher.launch("*/*") },
            onDismiss = { attachMenuOpen = false }
        )
    }

    // Hold-on-Send menu ("Отправить как набрано")
    if (sendMenuOpen) {
        val rawBody = draft.text.trim()
        val mPrefix = replyTarget?.let { rt ->
            val who = rt.senderName?.ifBlank { null }
                ?: if (rt.direction == MessageDirection.OUT) snapshot.selfInfo?.name else title
            if (isChannel && !who.isNullOrBlank()) "@[$who] " else ""
        }.orEmpty()
        val mBytes = mPrefix.toByteArray(Charsets.UTF_8).size
        val cBytes = if (isChannel) ComposerEngine.utf8Bytes("${snapshot.selfInfo?.name.orEmpty()}: ") else 0
        val pBytes = if (place != null) ComposerEngine.utf8Bytes(place.wireLine()) + (if (rawBody.isEmpty()) 0 else 1) else 0
        val budget = (ComposerEngine.ceilingOf(isChannel, targetContact?.type == 3) - cBytes - mBytes - pBytes).coerceAtLeast(0)
        val rawBytes = ComposerEngine.utf8Bytes(rawBody)
        val menuPackOn = homoglyphLevel != "off" || cursiveOverride
        val menuPackCursive = homoglyphLevel == "cursive" || cursiveOverride
        val packedBytes = if (menuPackOn) {
            ComposerEngine.utf8Bytes(
                ComposerEngine.packLookalikes(rawBody, on = true, near = menuPackCursive, cursive = menuPackCursive)
            )
        } else rawBytes
        val saved = (rawBytes - packedBytes).coerceAtLeast(0)
        val rawFits = rawBytes <= budget
        ModalBottomSheet(
            onDismissRequest = { sendMenuOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.elevated,
            dragHandle = null
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(top = 12.dp, bottom = 18.dp)
            ) {
                OmmeshLinkRow(
                    icon = OmmeshIcons.TextIcon,
                    label = "Отправить как набрано",
                    hint = if (rawFits) "Без похожих букв, на $saved Б больше" else "Без похожих букв слишком длинно",
                    showChevron = false,
                    onClick = {
                        if (rawFits) {
                            val p = place
                            val pLine = if (p != null) {
                                if (p.source != PlaceSource.POINT) PlaceDraftStore.rememberRough(context, radioKey, conversationId, p.rough)
                                PlaceDraftStore.set(context, radioKey, conversationId, null)
                                if (rawBody.isEmpty()) p.wireLine() else "${p.wireLine()} "
                            } else ""
                            onSend(mPrefix + pLine + rawBody)
                            draft = TextFieldValue("")
                            replyTarget = null
                            autoQuoteLine = ""
                            cursiveOverride = false
                            onDraftChange("")
                        }
                        sendMenuOpen = false
                    }
                )
            }
        }
    }

    // Multiple contacts with the same sender name (`pickProfile` in ChannelWriters.tsx)
    val sameNameMatches = whoPickMatches
    if (sameNameMatches != null) {
        ModalBottomSheet(
            onDismissRequest = { whoPickMatches = null },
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
                    text = "${pluralRu(sameNameMatches.second.size, "узел", "узла", "узлов")} с именем ${sameNameMatches.first}",
                    color = c.textMuted,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
                sameNameMatches.second.forEach { contact ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                whoPickMatches = null
                                onOpenContactProfile?.invoke(contact.publicKey)
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OmmeshAvatar(name = contact.name, size = 30.dp, nodeType = contact.type)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(contact.name, color = c.text, fontSize = 14.5.sp, fontWeight = FontWeight.Medium)
                            Text(
                                text = "${nodeKindRu(contact.type)} · ${routeLabelRu(contact.outPathLen) ?: "по всей сети"}",
                                color = c.textMuted,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }
    }

    // Unknown sender (no advert heard yet — `who()` fallback in ChatView.tsx)
    val unknownSenderMsg = whoUnknownMsg
    if (unknownSenderMsg != null) {
        val senderName = unknownSenderMsg.senderName?.ifBlank { "?" } ?: "?"
        ModalBottomSheet(
            onDismissRequest = { whoUnknownMsg = null },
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
                    text = "$senderName · анонса ещё не слышно",
                    color = c.textMuted,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
                OmmeshLinkRow(
                    icon = OmmeshIcons.Reply,
                    label = "Ответить",
                    showChevron = false,
                    onClick = {
                        whoUnknownMsg = null
                        startReply(unknownSenderMsg)
                    }
                )
                OmmeshLinkRow(
                    icon = OmmeshIcons.Copy,
                    label = "Копировать имя",
                    showChevron = false,
                    onClick = {
                        copyToClipboard(context, "name", senderName)
                        showToast("Скопировано")
                        whoUnknownMsg = null
                    }
                )
            }
        }
    }

    // Header Info Sheet (Contact Profile or Channel Info)
    if (headerInfoSheetOpen) {
        val contact = if (conversationId.startsWith("c:")) {
            val key = conversationId.removePrefix("c:")
            snapshot.contacts.find { it.publicKey.equals(key, ignoreCase = true) }
        } else null
        val writers = remember(messages) {
            messages.mapNotNull { it.senderName?.ifBlank { null } }.distinct()
        }
        ModalBottomSheet(
            onDismissRequest = { headerInfoSheetOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.bg,
            dragHandle = null
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(top = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OmmeshAvatar(name = title, size = 48.dp, nodeType = nodeType, channel = channelAccess)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(title, color = c.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        if (!subtitle.isNullOrBlank()) {
                            Text(subtitle.removeSuffix(" ›"), color = c.textMuted, fontSize = 12.5.sp)
                        } else if (isChannel) {
                            Text(
                                text = if (channelAccess == ChannelAccess.PUBLIC) "Публичный канал" else "Закрытый канал",
                                color = c.textMuted,
                                fontSize = 12.5.sp
                            )
                        }
                    }
                    OmmeshIconButton(onClick = { headerInfoSheetOpen = false }) {
                        OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                    }
                }
                OmmeshGroup {
                    if (contact != null) {
                        val routeSub = dev.cm4ker.meshnet.app.routing.routeSubtitleRu(
                            contact,
                            snapshot.routing,
                            System.currentTimeMillis()
                        )
                        OmmeshLinkRow(
                            label = "Маршрут",
                            value = routeSub.text,
                            showChevron = onOpenContactRoute != null,
                            onClick = {
                                if (onOpenContactRoute != null) {
                                    headerInfoSheetOpen = false
                                    onOpenContactRoute(contact.publicKey)
                                }
                            }
                        )
                        OmmeshRowDivider()
                        OmmeshLinkRow(
                            label = "Публичный ключ",
                            value = contact.publicKey.take(12).uppercase() + "…",
                            showChevron = false,
                            onClick = {
                                copyToClipboard(context, "pubkey", contact.publicKey)
                            }
                        )
                        if (dev.cm4ker.meshnet.app.ui.components.hasValidPosition(contact.lat, contact.lon)) {
                            OmmeshRowDivider()
                            OmmeshLinkRow(
                                label = "Координаты",
                                value = String.format(Locale.US, "%.4f, %.4f", contact.lat, contact.lon),
                                showChevron = false
                            )
                        }
                    } else {
                        OmmeshLinkRow(
                            label = "Сообщений в истории",
                            value = "${messages.size}",
                            showChevron = false
                        )
                        if (writers.isNotEmpty()) {
                            OmmeshRowDivider()
                            OmmeshLinkRow(
                                label = "Участники",
                                value = writers.take(4).joinToString(", ") + if (writers.size > 4) " +${writers.size - 4}" else "",
                                showChevron = false
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ComposerRecoveryChip(
    label: String,
    cost: String? = null,
    active: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val c = LocalOmmeshColors.current
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) c.selected else c.bg)
            .border(1.dp, c.borderStrong, RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(text = label, color = c.text, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        if (!cost.isNullOrBlank()) {
            Text(text = cost, color = c.textFaint, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
    }
}

@Composable
private fun ChatJumpButtonOverlay(
    listState: androidx.compose.foundation.lazy.LazyListState,
    totalCount: Int,
    initialUnread: Int,
    onJumpBottom: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    val showJumpButton by remember(totalCount) {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            totalCount > 0 && lastVisible < totalCount - 2
        }
    }
    if (!showJumpButton) return
    val unreadBelow by remember(totalCount, initialUnread) {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: (totalCount - 1)
            val hiddenBelow = (totalCount - 1 - lastVisible).coerceAtLeast(0)
            if (initialUnread > 0) minOf(initialUnread, hiddenBelow) else 0
        }
    }
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .shadow(4.dp, CircleShape)
                .clip(CircleShape)
                .background(c.elevated)
                .border(1.dp, c.borderStrong, CircleShape)
                .clickable(onClick = onJumpBottom),
            contentAlignment = Alignment.Center
        ) {
            OmmeshIcon(OmmeshIcons.ChevronDown, tint = c.textMuted, size = 18.dp)
        }
        if (unreadBelow > 0) {
            OmmeshBadge(
                count = unreadBelow,
                compact = true,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 4.dp, y = (-6).dp)
            )
        }
    }
}

@Composable
internal fun TiledChatBackdrop(isDark: Boolean) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val targetPx = with(density) { 400.dp.roundToPx() }.coerceAtLeast(256)

    val shaderPaint = remember(isDark, targetPx) {
        val resId = if (isDark) R.drawable.bg_doodles_dark else R.drawable.bg_doodles_light
        val raw = BitmapFactory.decodeResource(context.resources, resId)
        val scaled = if (raw != null && raw.width > 0) {
            val h = (raw.height.toFloat() * targetPx / raw.width).toInt().coerceAtLeast(256)
            Bitmap.createScaledBitmap(raw, targetPx, h, true)
        } else null
        Paint().apply {
            isFilterBitmap = true
            if (scaled != null) {
                shader = BitmapShader(scaled, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            }
        }
    }

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {}
    ) {
        drawIntoCanvas { canvas ->
            canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, shaderPaint)
        }
    }
}

@Composable
private fun HoldMenuRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    hint: String? = null,
    danger: Boolean = false,
    onClick: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val fg = if (danger) c.danger else c.text
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        OmmeshIcon(icon, tint = fg, size = 17.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                color = fg,
                fontSize = 15.sp,
                lineHeight = 20.sp
            )
            if (!hint.isNullOrBlank()) {
                Text(
                    text = hint,
                    color = c.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageRow(
    row: PreparedMessageRow,
    isChannel: Boolean,
    largeEmoji: Boolean = true,
    linkPreviewsEnabled: Boolean = false,
    selfName: String? = null,
    scope: kotlinx.coroutines.CoroutineScope,
    reactions: List<ReactionGroup>,
    canReact: Boolean = true,
    selfLat: Double?,
    selfLon: Double?,
    highlightMatch: Boolean = false,
    selecting: Boolean = false,
    picked: Boolean = false,
    onToggleReaction: (String) -> Unit,
    onReply: () -> Unit = {},
    onJumpToQuote: (String?, String?) -> Unit = { _, _ -> },
    onOpenPlace: (PlaceMessageResult) -> Unit = {},
    onSenderClick: () -> Unit = {},
    onClick: () -> Unit,
    onLongClick: (Float) -> Unit = {}
) {
    val msg = row.msg
    val c = LocalOmmeshColors.current
    val haptics = LocalHapticFeedback.current
    val isOut = msg.direction == MessageDirection.OUT
    val isFailed = isOut && msg.status == MessageStatus.FAILED
    val soloEmoji = largeEmoji && !isFailed && row.isSoloEmojiText
    var dragOffsetPx by remember(msg.id) { mutableFloatStateOf(0f) }
    val hapticFired = remember(msg.id) { booleanArrayOf(false) }
    val rowCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val currentOnReply by rememberUpdatedState(onReply)
    val density = LocalDensity.current
    val maxPullPx = with(density) { 48.dp.toPx() }
    val triggerPx = with(density) { 28.dp.toPx() }
    val pullProgress = (dragOffsetPx / triggerPx).coerceIn(0f, 1f)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onPlaced { coords -> rowCoords[0] = coords }
            .padding(top = if (row.isLead) 8.dp else 1.dp, bottom = 1.dp)
            .let { mod -> if (selecting) mod.clickable(onClick = onClick) else mod }
    ) {
        if (pullProgress > 0.05f && !selecting) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 4.dp)
                    .size(28.dp)
                    .alpha(pullProgress)
                    .scale(0.6f + pullProgress * 0.4f),
                contentAlignment = Alignment.Center
            ) {
                OmmeshIcon(
                    OmmeshIcons.Reply,
                    tint = c.accent,
                    size = 18.dp
                )
            }
        }

        if (selecting) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 4.dp, bottom = 3.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(if (picked) c.accent else c.bg.copy(alpha = 0.55f))
                    .border(
                        1.5.dp,
                        if (picked) c.accent else c.text.copy(alpha = 0.4f),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (picked) {
                    OmmeshIcon(OmmeshIcons.Check, tint = c.accentContrast, size = 13.dp)
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = if (selecting) 34.dp else 0.dp)
                .graphicsLayer { translationX = dragOffsetPx }
                .pointerInput(selecting) {
                    if (selecting) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { hapticFired[0] = false },
                        onDragEnd = {
                            val shouldReply = dragOffsetPx >= triggerPx
                            hapticFired[0] = false
                            val start = dragOffsetPx
                            if (start > 0f) {
                                scope.launch {
                                    animate(start, 0f, animationSpec = tween(150)) { v, _ -> dragOffsetPx = v }
                                }
                            }
                            if (shouldReply) currentOnReply()
                        },
                        onDragCancel = {
                            hapticFired[0] = false
                            val start = dragOffsetPx
                            if (start > 0f) {
                                scope.launch {
                                    animate(start, 0f, animationSpec = tween(150)) { v, _ -> dragOffsetPx = v }
                                }
                            }
                        },
                        onHorizontalDrag = { _, dragAmount ->
                            if (dragAmount > 0f || dragOffsetPx > 0f) {
                                val next = (dragOffsetPx + dragAmount).coerceIn(0f, maxPullPx)
                                if (next >= triggerPx && !hapticFired[0]) {
                                    hapticFired[0] = true
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                dragOffsetPx = next
                            }
                        }
                    )
                },
            horizontalArrangement = if (isOut) Arrangement.End else Arrangement.Start,
            verticalAlignment = Alignment.Bottom
        ) {
            if (isChannel && !isOut) {
                Box(
                    modifier = Modifier
                        .width(34.dp)
                        .padding(end = 6.dp),
                    contentAlignment = Alignment.BottomStart
                ) {
                    if (row.showChannelAvatar) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable(enabled = !selecting, onClick = onSenderClick)
                        ) {
                            OmmeshAvatar(
                                name = msg.senderName ?: "?",
                                size = 28.dp
                            )
                        }
                    }
                }
            }

            if (soloEmoji) {
                Column(
                    modifier = Modifier
                        .clip(BUBBLE_SHAPE)
                        .background(if (picked) c.accent.copy(alpha = 0.35f) else Color.Transparent)
                        .combinedClickable(
                            onClick = onClick,
                            onLongClick = {
                                if (!selecting) {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    val y = rowCoords[0]?.takeIf { it.isAttached }?.positionInRoot()?.y ?: 300f
                                    onLongClick(y)
                                }
                            }
                        )
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    horizontalAlignment = if (isOut) Alignment.End else Alignment.Start
                ) {
                    if (row.showSenderHeader && !msg.senderName.isNullOrBlank()) {
                        Text(
                            text = msg.senderName,
                            color = senderNameColor(msg.senderName, c.isDark),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .clickable(enabled = !selecting, onClick = onSenderClick)
                        )
                    }
                    Text(text = row.displayBody.trim(), fontSize = 52.sp, lineHeight = 56.sp)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (reactions.isNotEmpty()) {
                            ReactionChipsRow(
                                reactions = reactions,
                                canReact = canReact,
                                onToggleReaction = onToggleReaction
                            )
                        }
                        if (row.timeStr.isNotEmpty()) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(c.panel)
                                    .padding(horizontal = 7.dp, vertical = 1.dp)
                            ) {
                                Text(text = row.timeStr, color = c.textFaint, fontSize = 11.sp)
                            }
                        }
                    }
                }
                return
            }

            MessageBubbleSurface(
                msg = msg,
                showSender = row.showSenderHeader,
                selfName = selfName,
                timeStr = row.timeStr,
                reactions = reactions,
                canReact = canReact,
                selfLat = selfLat,
                selfLon = selfLon,
                linkPreviewsEnabled = linkPreviewsEnabled,
                highlightMatch = highlightMatch,
                picked = picked,
                preReplyHead = row.replyHead,
                preDisplayBody = row.displayBody,
                prePlace = row.place,
                preHasLinks = row.hasLinks,
                preLinkUrls = row.linkUrls,
                onToggleReaction = onToggleReaction,
                onJumpToQuote = onJumpToQuote,
                onOpenPlace = onOpenPlace,
                onSenderClick = onSenderClick,
                onClick = onClick,
                onLongClick = {
                    if (!selecting) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        val y = rowCoords[0]?.takeIf { it.isAttached }?.positionInRoot()?.y ?: 300f
                        onLongClick(y)
                    }
                }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun MessageBubbleSurface(
    msg: MessageRecord,
    showSender: Boolean,
    selfName: String?,
    timeStr: String,
    reactions: List<ReactionGroup>,
    canReact: Boolean = true,
    selfLat: Double?,
    selfLon: Double?,
    readCyrillic: Boolean = true,
    linkPreviewsAllowed: Boolean = true,
    linkPreviewsEnabled: Boolean = false,
    highlightMatch: Boolean,
    picked: Boolean,
    preReplyHead: ParsedReply? = null,
    preDisplayBody: String? = null,
    prePlace: PlaceMessageResult? = null,
    preHasLinks: Boolean? = null,
    preLinkUrls: List<String>? = null,
    onToggleReaction: (String) -> Unit,
    onJumpToQuote: (String?, String?) -> Unit,
    onOpenPlace: (PlaceMessageResult) -> Unit,
    onSenderClick: () -> Unit = {},
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val isOut = msg.direction == MessageDirection.OUT
    val isFailed = isOut && msg.status == MessageStatus.FAILED
    val bubbleBg = when {
        picked -> c.accent
        isFailed -> c.bubbleBad
        isOut -> c.bubbleOut
        else -> c.bubbleIn
    }
    val textColor = if (picked) c.accentContrast else c.bubbleText
    val mutedColor = if (picked) c.accentContrast.copy(alpha = 0.8f) else c.bubbleTextMuted
    val faintColor = if (picked) c.accentContrast.copy(alpha = 0.7f) else c.bubbleTextFaint
    val accentColor = if (picked) c.accentContrast else c.bubbleAccent
    val dangerColor = if (picked) c.accentContrast else c.bubbleDanger

    val shownFallback = if (preDisplayBody != null) null else remember(msg.text, readCyrillic) {
        if (readCyrillic) SharedDomainText.decodeLookalikes(msg.text) else msg.text
    }
    val replyHead = if (preDisplayBody != null) preReplyHead else remember(shownFallback) { parseReplyHead(shownFallback ?: msg.text) }
    val displayBody = preDisplayBody ?: (replyHead?.body ?: shownFallback ?: msg.text)
    val place = if (preDisplayBody != null) prePlace else remember(displayBody) { PlaceFormat.placeMessage(displayBody) }
    val hasRich = preHasLinks ?: remember(displayBody) { TextFormat.hasFormattingOrTokens(displayBody) }
    val linkUrls = preLinkUrls ?: remember(displayBody, place, hasRich, linkPreviewsAllowed) {
        if (!linkPreviewsAllowed || place != null || !hasRich) emptyList()
        else dev.cm4ker.meshnet.app.text.LinkPreviewStore.extractUrls(displayBody)
    }
    val needsRichText = replyHead != null || hasRich
    var spoilerRevealed by remember(msg.id) { mutableStateOf(false) }
    val codeBg = c.text.copy(alpha = 0.10f)
    val spoilerBg = c.textFaint.copy(alpha = 0.85f)
    // Exact inline ReplyHeadText + rich formatted body (bold/italic/strike/code/spoiler/mentions/links); plain messages skip AnnotatedString completely!
    val fullAnnotatedText = remember(msg.text, replyHead, displayBody, hasRich, spoilerRevealed, selfName, accentColor, textColor, c.accentSubtle) {
        if (!needsRichText) null
        else buildAnnotatedString {
            if (replyHead != null) {
                val headStart = length
                if (!replyHead.mention.isNullOrBlank()) {
                    val isSelf = !selfName.isNullOrBlank() && replyHead.mention.equals(selfName, ignoreCase = true)
                    pushStyle(
                        SpanStyle(
                            color = accentColor,
                            fontWeight = FontWeight.Medium,
                            background = if (isSelf && !picked) c.accentSubtle else Color.Unspecified
                        )
                    )
                    append("@${replyHead.mention}")
                    pop()
                }
                if (replyHead.quote != null) {
                    if (!replyHead.mention.isNullOrBlank()) append(replyHead.gap.ifEmpty { " " })
                    pushStyle(SpanStyle(color = accentColor, fontWeight = FontWeight.Normal))
                    append(">${TextFormat.plainText(replyHead.quote)}")
                    pop()
                }
                val headEnd = length
                addLink(
                    clickable = LinkAnnotation.Clickable(
                        tag = "reply_head",
                        linkInteractionListener = { onJumpToQuote(replyHead.mention, replyHead.quote) }
                    ),
                    start = headStart,
                    end = headEnd
                )
                if (displayBody.isNotEmpty()) {
                    append(if (replyHead.quote != null) "\n" else replyHead.gap.ifEmpty { " " })
                }
            }
            TextFormat.appendFormatted(
                builder = this,
                text = displayBody,
                selfName = selfName,
                accentColor = accentColor,
                accentSubtle = if (picked) Color.Unspecified else c.accentSubtle,
                textColor = textColor,
                codeBg = codeBg,
                spoilerBg = spoilerBg,
                spoilerRevealed = spoilerRevealed,
                onRevealSpoiler = { spoilerRevealed = true }
            )
        }
    }

    // Lightweight Box instead of Material3 Surface (cuts 6 Compose nodes & CompositionLocalProviders per bubble!)
    // Exact `.bubble.place-msg { width: 260px; overflow: hidden; }` from places.css:117-129
    Box(
        modifier = Modifier
            .then(
                if (place != null) Modifier.width(260.dp)
                else Modifier.widthIn(min = 56.dp, max = 288.dp)
            )
            .clip(BUBBLE_SHAPE)
            .background(bubbleBg)
            .let { mod -> if (highlightMatch) mod.border(2.dp, c.accent, BUBBLE_SHAPE) else mod }
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        // Single-pass Column (NO IntrinsicSize.Max double-measure!)
        Column(modifier = if (place != null) Modifier.fillMaxWidth() else Modifier) {
            if (place != null) {
                if (showSender && !msg.senderName.isNullOrBlank()) {
                    Text(
                        text = msg.senderName,
                        color = if (picked) c.accentContrast else senderNameColor(msg.senderName, c.bubbleIsDark),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .padding(start = 11.dp, end = 11.dp, top = 7.dp, bottom = 4.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(onClick = onSenderClick)
                    )
                }
                val placeDraft = remember(place.place.lat, place.place.lon, place.place.rough) {
                    PlaceDraft(
                        source = PlaceSource.POINT,
                        lat = place.place.lat,
                        lon = place.place.lon,
                        accuracy = null,
                        rough = place.place.rough,
                        open = false
                    )
                }
                dev.cm4ker.meshnet.app.ui.components.PlaceThumbCanvas(
                    place = placeDraft,
                    height = 118.dp,
                    phoneProblem = null,
                    forceRough = place.place.rough,
                    showCross = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenPlace(place) }
                )
            }
            Column(
                modifier = Modifier
                    .then(if (place != null) Modifier.fillMaxWidth() else Modifier)
                    .padding(start = 11.dp, end = 11.dp, top = 6.dp, bottom = 6.dp)
            ) {
                if (place == null && showSender && !msg.senderName.isNullOrBlank()) {
                    Text(
                        text = msg.senderName,
                        color = if (picked) c.accentContrast else senderNameColor(msg.senderName, c.bubbleIsDark),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable(onClick = onSenderClick)
                            .padding(bottom = 1.dp)
                    )
                }
                if (place != null) {
                    val distText = remember(place, selfLat, selfLon, isOut) {
                        if (selfLat != null && selfLon != null &&
                            dev.cm4ker.meshnet.app.ui.components.hasValidPosition(selfLat, selfLon)
                        ) {
                            val km = dev.cm4ker.meshnet.app.ui.components.distanceKm(selfLat, selfLon, place.place.lat, place.place.lon)
                            when {
                                !place.place.rough && km < 0.03 -> if (isOut) "Ваше место" else "Рядом с вами"
                                else -> {
                                    val dir = dev.cm4ker.meshnet.app.ui.components.bearingCompassRu(selfLat, selfLon, place.place.lat, place.place.lon)
                                    val prefix = if (place.place.rough) "≈ " else ""
                                    if (km < 1.0) String.format(RU_LOCALE, "%s%d м · %s", prefix, (km * 1000).toInt(), dir)
                                    else String.format(RU_LOCALE, "%s%.1f км · %s", prefix, km, dir)
                                }
                            }
                        } else {
                            String.format(Locale.US, "%.4f, %.4f", place.place.lat, place.place.lon)
                        }
                    }
                    val placeCap = remember(place) { place.displayCaption() }
                    Text(text = distText, color = textColor, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                    if (place.place.rough) {
                        Text(text = "примерно, до 1 км", color = mutedColor, fontSize = 11.5.sp)
                    }
                    if (placeCap.isNotEmpty()) {
                        Text(
                            text = placeCap,
                            color = textColor,
                            style = BUBBLE_BODY_STYLE,
                            modifier = Modifier.padding(top = 3.dp)
                        )
                    }
                }
                val textLen = fullAnnotatedText?.length ?: displayBody.length
                val hasNewline = fullAnnotatedText?.contains('\n') ?: displayBody.contains('\n')
                val inlineMeta = place == null && linkUrls.isEmpty() && reactions.isEmpty() && textLen <= 28 && !hasNewline && !isFailed
                if (place == null && inlineMeta) {
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (fullAnnotatedText != null) {
                            Text(
                                text = fullAnnotatedText,
                                color = textColor,
                                style = BUBBLE_BODY_STYLE
                            )
                        } else {
                            Text(
                                text = displayBody,
                                color = textColor,
                                style = BUBBLE_BODY_STYLE
                            )
                        }
                        BubbleMetaRow(
                            timeStr = timeStr,
                            isOut = isOut,
                            status = msg.status,
                            faintColor = faintColor,
                            accentColor = accentColor,
                            dangerColor = dangerColor,
                            modifier = Modifier.padding(bottom = 1.dp)
                        )
                    }
                } else if (place == null && reactions.isNotEmpty()) {
                    // Exact `.msg-foot` single-pass layout: reactions flush LEFT, time flush RIGHT at the bottom of their last row.
                    BubbleBodyAndFootLayout(
                        body = {
                            Column {
                                if (textLen > 0) {
                                    if (fullAnnotatedText != null) {
                                        Text(
                                            text = fullAnnotatedText,
                                            color = textColor,
                                            style = BUBBLE_BODY_STYLE
                                        )
                                    } else {
                                        Text(
                                            text = displayBody,
                                            color = textColor,
                                            style = BUBBLE_BODY_STYLE
                                        )
                                    }
                                }
                                if (linkUrls.isNotEmpty()) {
                                    dev.cm4ker.meshnet.app.ui.components.LinkPreviewSection(
                                        urls = linkUrls,
                                        autoLoad = linkPreviewsEnabled,
                                        textColor = textColor,
                                        mutedColor = mutedColor,
                                        accentColor = accentColor
                                    )
                                }
                            }
                        },
                        reactions = {
                            ReactionChipsRow(
                                reactions = reactions,
                                canReact = canReact,
                                onToggleReaction = onToggleReaction
                            )
                        },
                        meta = {
                            BubbleMetaRow(
                                timeStr = timeStr,
                                isOut = isOut,
                                status = msg.status,
                                faintColor = faintColor,
                                accentColor = accentColor,
                                dangerColor = dangerColor
                            )
                        }
                    )
                } else {
                    if (place == null && textLen > 0) {
                        if (fullAnnotatedText != null) {
                            Text(
                                text = fullAnnotatedText,
                                color = textColor,
                                style = BUBBLE_BODY_STYLE
                            )
                        } else {
                            Text(
                                text = displayBody,
                                color = textColor,
                                style = BUBBLE_BODY_STYLE
                            )
                        }
                    }
                    if (place == null && linkUrls.isNotEmpty()) {
                        dev.cm4ker.meshnet.app.ui.components.LinkPreviewSection(
                            urls = linkUrls,
                            autoLoad = linkPreviewsEnabled,
                            textColor = textColor,
                            mutedColor = mutedColor,
                            accentColor = accentColor
                        )
                    }
                    if (place != null && reactions.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 5.dp),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Box(modifier = Modifier.weight(1f, fill = false)) {
                                ReactionChipsRow(
                                    reactions = reactions,
                                    canReact = canReact,
                                    onToggleReaction = onToggleReaction
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            BubbleMetaRow(
                                timeStr = timeStr,
                                isOut = isOut,
                                status = msg.status,
                                faintColor = faintColor,
                                accentColor = accentColor,
                                dangerColor = dangerColor
                            )
                        }
                    } else {
                        BubbleMetaRow(
                            timeStr = timeStr,
                            isOut = isOut,
                            status = msg.status,
                            faintColor = faintColor,
                            accentColor = accentColor,
                            dangerColor = dangerColor,
                            modifier = Modifier
                                .align(Alignment.End)
                                .padding(top = 4.dp)
                        )
                    }
                }
            }
            if (isFailed && !msg.error.isNullOrBlank()) {
                HorizontalDivider(
                    color = dangerColor.copy(alpha = 0.45f),
                    thickness = 1.dp
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OmmeshIcon(OmmeshIcons.Alert, tint = dangerColor, size = 14.dp)
                    Text(
                        text = msg.error,
                        color = dangerColor,
                        fontSize = 11.sp,
                        lineHeight = 14.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun BubbleMetaRow(
    timeStr: String,
    isOut: Boolean,
    status: MessageStatus,
    faintColor: Color,
    accentColor: Color,
    dangerColor: Color,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (timeStr.isNotEmpty()) {
            Text(text = timeStr, color = faintColor, style = BUBBLE_META_STYLE)
        }
        if (isOut) {
            val (icon, tint) = when (status) {
                MessageStatus.SENDING -> OmmeshIcons.Clock to faintColor
                MessageStatus.SENT -> OmmeshIcons.Check to faintColor
                MessageStatus.DELIVERED -> OmmeshIcons.DoubleCheck to accentColor
                MessageStatus.FAILED -> OmmeshIcons.Alert to dangerColor
            }
            OmmeshIcon(icon, tint = tint, size = 13.dp)
        }
    }
}

/**
 * Single-pass bubble body + footer layout matching web Ommesh `.msg-foot`:
 * reactions sit flush LEFT, timestamp + checkmarks sit flush RIGHT at the bottom of their last row,
 * while the bubble still wraps tightly around `max(bodyWidth, reactions + gap + meta)`.
 */
@Composable
private fun BubbleBodyAndFootLayout(
    body: @Composable () -> Unit,
    reactions: @Composable () -> Unit,
    meta: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    Layout(
        content = {
            Box { body() }
            Box { reactions() }
            Box { meta() }
        },
        modifier = modifier
    ) { measurables, constraints ->
        val maxW = constraints.maxWidth
        val gapPx = 10.dp.roundToPx()
        val topGapPx = 5.dp.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val bodyPlaceable = measurables[0].measure(loose)
        val metaPlaceable = measurables[2].measure(loose)
        val availReactsW = (maxW - metaPlaceable.width - gapPx).coerceAtLeast(0)
        val reactsPlaceable = measurables[1].measure(
            constraints.copy(minWidth = 0, maxWidth = availReactsW, minHeight = 0)
        )
        val footMinW = reactsPlaceable.width + gapPx + metaPlaceable.width
        val width = maxOf(bodyPlaceable.width, footMinW).coerceIn(constraints.minWidth, maxW)
        val footH = maxOf(reactsPlaceable.height, metaPlaceable.height)
        val footY = if (bodyPlaceable.height > 0) bodyPlaceable.height + topGapPx else 0
        val height = (footY + footH).coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(width, height) {
            bodyPlaceable.placeRelative(0, 0)
            reactsPlaceable.placeRelative(0, footY + (footH - reactsPlaceable.height))
            metaPlaceable.placeRelative(
                (width - metaPlaceable.width).coerceAtLeast(0),
                footY + (footH - metaPlaceable.height)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReactionChipsRow(
    reactions: List<ReactionGroup>,
    canReact: Boolean,
    onToggleReaction: (String) -> Unit
) {
    val c = LocalOmmeshColors.current
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        reactions.forEach { group ->
            val bg = if (group.mine) c.accent else c.accent.copy(alpha = 0.14f)
            val fg = if (group.mine) c.accentContrast else c.accent
            Row(
                modifier = Modifier
                    .heightIn(min = 24.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(bg)
                    .then(
                        if (canReact) Modifier.clickable { onToggleReaction(group.emoji) }
                        else Modifier
                    )
                    .padding(start = 6.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(text = group.emoji, fontSize = 14.sp)
                Text(
                    text = "${group.count}",
                    color = fg,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}


