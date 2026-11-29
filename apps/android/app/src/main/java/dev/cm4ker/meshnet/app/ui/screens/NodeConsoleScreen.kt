package dev.cm4ker.meshnet.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.ConsoleEntryRecord
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.LoginRecord
import dev.cm4ker.meshnet.app.text.CliCatalog
import dev.cm4ker.meshnet.app.text.CliCommand
import dev.cm4ker.meshnet.app.text.CliGroup
import dev.cm4ker.meshnet.app.text.CliTarget
import dev.cm4ker.meshnet.app.ui.components.HoldRingButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshAvatar
import dev.cm4ker.meshnet.app.ui.components.OmmeshButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshButtonSize
import dev.cm4ker.meshnet.app.ui.components.OmmeshButtonVariant
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcon
import dev.cm4ker.meshnet.app.ui.components.OmmeshIconButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcons
import dev.cm4ker.meshnet.app.ui.components.OmmeshLinkRow
import dev.cm4ker.meshnet.app.ui.components.OmmeshSearchField
import dev.cm4ker.meshnet.app.ui.components.OmmeshSwitch
import dev.cm4ker.meshnet.app.ui.components.formatDayLabel
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private const val MAX_PASSWORD_BYTES = 15

fun aclRoleNameRu(role: Int?): String = when (role?.and(3)) {
    3 -> "Администратор"
    2 -> "Чтение и запись"
    1 -> "Только чтение"
    0 -> "Гость"
    else -> "Вход выполнен"
}

/**
 * 1-to-1 port of `apps/web/src/components/node/SignIn.tsx`:
 * Password sign-in sheet for a remote repeater, room server, or sensor,
 * with local password remembering and 15-byte firmware limit check.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodeSignInSheet(
    contact: ContactRecord,
    login: LoginRecord?,
    online: Boolean,
    onSendLogin: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("ommesh_prefs", Context.MODE_PRIVATE) }
    val displayName = contact.name.ifBlank { contact.publicKey.take(10) }

    var password by remember(contact.publicKey) {
        mutableStateOf(prefs.getString("node_pwd_${contact.publicKey.lowercase()}", "") ?: "")
    }
    var rememberPwd by remember { mutableStateOf(true) }
    var showPwd by remember { mutableStateOf(false) }
    val pwdBytes = password.toByteArray(Charsets.UTF_8).size
    val tooLong = pwdBytes > MAX_PASSWORD_BYTES

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.bg,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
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
                Text("Войти на $displayName", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                OmmeshIconButton(onClick = onDismiss) {
                    OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                }
            }
            HorizontalDivider(color = c.border)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(c.panel)
                        .border(1.dp, if (tooLong) c.danger else c.borderStrong, RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (password.isEmpty()) {
                            Text("администратора или гостя", color = c.textFaint, fontSize = 14.sp)
                        }
                        BasicTextField(
                            value = password,
                            onValueChange = { password = it },
                            singleLine = true,
                            textStyle = TextStyle(color = c.text, fontSize = 14.sp),
                            cursorBrush = SolidColor(c.accent),
                            visualTransformation = if (showPwd) VisualTransformation.None else PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Text(
                        text = if (showPwd) "Скрыть" else "Показать",
                        color = c.accent,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .clickable { showPwd = !showPwd }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                Text(
                    text = if (tooLong) {
                        "Узел читает только первые $MAX_PASSWORD_BYTES байт, а этот пароль длиннее."
                    } else {
                        "Пустой подойдёт, если узел уже знает это радио или пускает посторонних читать."
                    },
                    color = if (tooLong) c.danger else c.textFaint,
                    fontSize = 12.sp
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { rememberPwd = !rememberPwd }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Запомнить пароль", color = c.text, fontSize = 13.5.sp)
                    OmmeshSwitch(checked = rememberPwd, onCheckedChange = { rememberPwd = it })
                }

                if (login != null) {
                    Text(
                        text = if (login.ok) {
                            "В прошлый раз — вход с ролью «${aclRoleNameRu(login.role).lowercase()}»."
                        } else {
                            "Прошлая попытка отклонена."
                        },
                        color = if (login.ok) c.success else c.danger,
                        fontSize = 12.5.sp
                    )
                }

                OmmeshButton(
                    onClick = {
                        val key = contact.publicKey.lowercase()
                        if (rememberPwd && password.isNotEmpty()) {
                            prefs.edit().putString("node_pwd_$key", password).apply()
                        } else if (!rememberPwd) {
                            prefs.edit().remove("node_pwd_$key").apply()
                        }
                        onSendLogin(password)
                        onDismiss()
                    },
                    variant = OmmeshButtonVariant.PRIMARY,
                    size = OmmeshButtonSize.LG,
                    enabled = online && !tooLong,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Войти", color = c.accentContrast, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

/**
 * 1-to-1 pixel-perfect port of `apps/web/src/components/node/Console.tsx` + `CommandHelp.tsx` +
 * `NodePage.tsx` / `RadioPages.tsx` (`OwnConsole`):
 * - Clean flat terminal log on `--bg` with centered day pills, `›` accent prompt, `XX|` tag,
 *   right-aligned `HH:mm` timestamp, indented `--text-muted` reply, and entry action sheet
 * - Bottom quick-command chips (outline pills above the composer box, tapping fills input)
 * - Floating autocomplete card (`.cli-pick`) and in-frame value hint bar (`.cli-hint-bar`)
 * - Rounded 16dp composer frame with Help button (tap: reference sheet, hold: menu) & Send circle inside
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodeConsoleScreen(
    contact: ContactRecord? = null,
    selfName: String = "",
    entries: List<ConsoleEntryRecord>,
    online: Boolean,
    isRs: Boolean = false,
    onSendCommand: (String) -> Unit,
    onClearHistory: () -> Unit,
    onBack: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val own = contact == null
    val person = contact?.type == 1
    val target = if (contact != null && !person) CliTarget.NODE else CliTarget.RADIO
    val displayName = contact?.name?.ifBlank { contact.publicKey.take(10) } ?: selfName.ifBlank { "Радио" }

    var draft by remember { mutableStateOf(TextFieldValue("")) }
    var inputFocused by remember { mutableStateOf(false) }
    var dismissed by remember { mutableStateOf(false) }
    var dismissedHint by remember { mutableStateOf<String?>(null) }
    var helpOpen by remember { mutableStateOf(false) }
    var helpQuery by remember { mutableStateOf("") }
    var helpMenuOpen by remember { mutableStateOf(false) }
    var menuEntry by remember { mutableStateOf<ConsoleEntryRecord?>(null) }
    var confirmingCmd by remember { mutableStateOf<Pair<String, Boolean>?>(null) }

    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = (entries.size - 1).coerceAtLeast(0)
    )
    val focusRequester = remember { FocusRequester() }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val tzOffsetSec = remember { TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000L }

    fun applyDraft(text: String) {
        draft = TextFieldValue(text, selection = TextRange(text.length))
        dismissed = false
        if (text.trim().isEmpty()) dismissedHint = null
    }

    fun sendNow(prepared: String, clearField: Boolean) {
        if (clearField) applyDraft("")
        onSendCommand(prepared)
    }

    fun submitDraft() {
        val prepared = CliCatalog.prepareCommand(draft.text)
        if (prepared.isEmpty() || !online) return
        if (CliCatalog.isDangerous(prepared)) {
            confirmingCmd = prepared to true
        } else {
            sendNow(prepared, clearField = true)
        }
    }

    fun sendAgain(cmd: String) {
        if (cmd.isBlank() || !online) return
        if (CliCatalog.isDangerous(cmd)) {
            confirmingCmd = cmd to false
        } else {
            onSendCommand(cmd)
        }
    }

    val typed = draft.text.trim()
    val suggestions = remember(draft.text, target, isRs) {
        CliCatalog.suggest(draft.text, target, limit = 12, isRs = isRs)
    }
    val assist = remember(draft.text, suggestions, inputFocused, dismissed, dismissedHint) {
        CliCatalog.consoleAssist(
            draft = draft.text,
            suggestions = suggestions,
            focused = inputFocused,
            dismissed = dismissed,
            dismissedHint = dismissedHint,
            limit = CliCatalog.PICK_ROWS
        )
    }

    LaunchedEffect(assist.activeHint, dismissedHint) {
        if (dismissedHint != null && assist.activeHint != dismissedHint) {
            dismissedHint = null
        }
    }

    val lastStatus = entries.lastOrNull()?.status
    LaunchedEffect(entries.size, lastStatus) {
        if (entries.isNotEmpty()) {
            listState.scrollToItem(entries.lastIndex)
        }
    }

    val isWaiting = entries.any { it.status == "waiting" || it.status == "queued" }
    val density = LocalDensity.current
    val imeBottomDp = with(density) { WindowInsets.ime.getBottom(this).toDp() }
    val keyboardLift = (imeBottomDp - 52.dp).coerceAtLeast(0.dp)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
            .padding(bottom = keyboardLift)
    ) {
        // Exact `.screen-head` from NodePage.tsx (avatar + stacked title/name + QueuePill) or RadioPageView (title only)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(c.bg)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .height(51.dp)
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OmmeshIconButton(onClick = onBack, size = 32.dp) {
                    OmmeshIcon(OmmeshIcons.Back, tint = c.textMuted, size = 20.dp)
                }
                if (contact != null) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OmmeshAvatar(
                            name = displayName,
                            size = 28.dp,
                            nodeType = contact.type
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Консоль",
                                color = c.text,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 19.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = displayName,
                                color = c.textMuted,
                                fontSize = 12.sp,
                                lineHeight = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    // Exact `.queue` on narrow screen (dot when idle, spinner when busy)
                    Box(
                        modifier = Modifier.padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isWaiting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 2.dp,
                                color = c.textMuted
                            )
                        } else {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(c.textFaint)
                            )
                        }
                    }
                } else {
                    Text(
                        text = "Консоль радио",
                        color = c.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 2.dp)
                    )
                }
            }
            HorizontalDivider(color = c.border, thickness = 1.dp)
        }

        // Console log + floating `.cli-pick` card over bottom of log (so log never shifts)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(assist.showList) {
                        if (assist.showList) {
                            detectTapGestures(onPress = { dismissed = true })
                        }
                    },
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(
                    count = entries.size,
                    key = { idx -> entries[idx].id }
                ) { idx ->
                    val entry = entries[idx]
                    val prev = if (idx > 0) entries[idx - 1] else null
                    val dayBucket = (entry.atMs / 1000L + tzOffsetSec) / 86_400L
                    val prevBucket = if (prev != null) (prev.atMs / 1000L + tzOffsetSec) / 86_400L else -1L
                    val showDay = idx == 0 || dayBucket != prevBucket

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (showDay) {
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(c.panel)
                                        .padding(horizontal = 9.dp, vertical = 3.dp)
                                ) {
                                    Text(
                                        text = formatDayLabel(entry.atMs / 1000L),
                                        color = c.textMuted,
                                        fontSize = 11.sp,
                                        lineHeight = 13.sp,
                                        style = TextStyle(
                                            platformStyle = PlatformTextStyle(includeFontPadding = false)
                                        )
                                    )
                                }
                            }
                        }

                        ConsoleEntryRow(
                            entry = entry,
                            timeStr = timeFmt.format(Date(entry.atMs)),
                            onOpenMenu = { menuEntry = entry },
                            onRetry = { sendAgain(entry.command) }
                        )
                    }
                }
            }

            // Floating `.cli-pick` suggestion card anchored directly above `.compose`
            if (assist.showList) {
                Surface(
                    color = c.elevated,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, c.borderStrong),
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(4.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        assist.shown.forEach { s ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(4.dp))
                                    .clickable {
                                        applyDraft(s.fill)
                                        runCatching { focusRequester.requestFocus() }
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = s.label,
                                    color = c.text,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                                if (!s.about.isNullOrBlank()) {
                                    Text(
                                        text = s.about,
                                        color = c.textMuted,
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp
                                    )
                                }
                            }
                        }
                        if (suggestions.total > CliCatalog.PICK_ROWS) {
                            HorizontalDivider(
                                color = c.border,
                                thickness = 1.dp,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                            Text(
                                text = "ещё ${suggestions.total - CliCatalog.PICK_ROWS}",
                                color = c.textFaint,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                        }
                        if (assist.activeHint != null) {
                            if (suggestions.total <= CliCatalog.PICK_ROWS) {
                                HorizontalDivider(
                                    color = c.border,
                                    thickness = 1.dp,
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                            Text(
                                text = "Что ввести: ${assist.activeHint}",
                                color = c.textMuted,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }

        // Exact `.compose.console-compose` (chips above `.compose-box`, no top hairline!)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(c.bg)
                .padding(8.dp)
        ) {
            // Exact `.chips.console-chips` when nothing is typed
            if (!assist.showList && typed.isEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    suggestions.chips.forEach { s ->
                        Box(
                            modifier = Modifier
                                .height(24.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .border(1.dp, c.borderStrong, RoundedCornerShape(12.dp))
                                .clickable {
                                    applyDraft(s.fill)
                                    runCatching { focusRequester.requestFocus() }
                                }
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = s.label,
                                color = c.textMuted,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                    if (entries.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .height(24.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .border(1.dp, c.borderStrong, RoundedCornerShape(12.dp))
                                .clickable(onClick = onClearHistory)
                                .padding(horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Очистить",
                                color = c.textMuted,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            // Exact `.compose-box` (16dp radius, transparent fill, border --border-strong / --text-faint on focus)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .border(
                        1.dp,
                        if (inputFocused) c.textFaint else c.borderStrong,
                        RoundedCornerShape(16.dp)
                    )
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Exact `.compose-bar.cli-hint-bar` inside composer frame
                    if (assist.showHintBar && assist.activeHint != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Что ввести: ${assist.activeHint}",
                                color = c.textMuted,
                                fontSize = 11.sp,
                                lineHeight = 15.sp,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = 3.dp)
                            )
                            OmmeshIconButton(
                                onClick = { dismissedHint = assist.activeHint },
                                size = 24.dp
                            ) {
                                OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 14.dp)
                            }
                        }
                        HorizontalDivider(
                            color = c.text.copy(alpha = 0.12f),
                            thickness = 1.dp
                        )
                    }

                    // Exact `.compose-row` (padding 3dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(3.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 32.dp)
                                .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (draft.text.isEmpty() && !online) {
                                Text(
                                    text = "Не подключено",
                                    color = c.textFaint,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp
                                )
                            }
                            BasicTextField(
                                value = draft,
                                onValueChange = { nextVal ->
                                    draft = nextVal
                                    dismissed = false
                                    if (nextVal.text.trim().isEmpty()) dismissedHint = null
                                },
                                enabled = online,
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = c.text,
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                    fontFamily = FontFamily.Monospace
                                ),
                                cursorBrush = SolidColor(c.accent),
                                keyboardOptions = KeyboardOptions(
                                    autoCorrectEnabled = false,
                                    imeAction = ImeAction.Send
                                ),
                                keyboardActions = KeyboardActions(onSend = { submitDraft() }),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester)
                                    .onFocusChanged { st -> inputFocused = st.isFocused }
                            )
                        }

                        // Exact `.compose-send.attach.cli-help-btn` (32dp, tap: reference, hold: menu)
                        HoldRingButton(
                            onTap = {
                                helpQuery = ""
                                helpOpen = true
                            },
                            onHold = { helpMenuOpen = true },
                            showHoldRing = true,
                            buttonSize = 32.dp
                        ) { holding ->
                            OmmeshIcon(
                                OmmeshIcons.Help,
                                tint = if (holding) c.accent else c.textMuted,
                                size = 18.dp
                            )
                        }

                        // Exact `.compose-send` (32dp circle, transparent when idle, accent when ready)
                        val canSend = online && typed.isNotEmpty()
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(if (canSend) c.accent else Color.Transparent)
                                .clickable(enabled = canSend) { submitDraft() },
                            contentAlignment = Alignment.Center
                        ) {
                            OmmeshIcon(
                                OmmeshIcons.Send,
                                tint = if (canSend) c.accentContrast else c.textFaint,
                                size = 18.dp
                            )
                        }
                    }
                }
            }
        }
    }

    // Hold-on-Help menu (Command reference + Clear history, exact Console.tsx:167-174)
    if (helpMenuOpen) {
        ModalBottomSheet(
            onDismissRequest = { helpMenuOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.elevated,
            dragHandle = null
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(vertical = 10.dp)
            ) {
                OmmeshLinkRow(
                    icon = OmmeshIcons.Help,
                    label = "Справка по командам",
                    showChevron = false,
                    onClick = {
                        helpMenuOpen = false
                        helpQuery = ""
                        helpOpen = true
                    }
                )
                HorizontalDivider(color = c.border)
                OmmeshLinkRow(
                    icon = OmmeshIcons.Trash,
                    label = "Очистить историю команд",
                    showChevron = false,
                    onClick = {
                        helpMenuOpen = false
                        onClearHistory()
                    }
                )
            }
        }
    }

    // Entry action menu (Copy command / Copy reply / Send again, exact Console.tsx:179-197)
    val selectedEntry = menuEntry
    if (selectedEntry != null) {
        val masked = selectedEntry.command.contains("••")
        val cmdText = if (selectedEntry.command.isNotBlank() && !masked) selectedEntry.command else null
        val replyText = if (selectedEntry.status == "done" && !selectedEntry.reply.isNullOrBlank()) selectedEntry.reply else null
        val settled = selectedEntry.status != "queued" && selectedEntry.status != "waiting"
        ModalBottomSheet(
            onDismissRequest = { menuEntry = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.elevated,
            dragHandle = null
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(vertical = 10.dp)
            ) {
                if (cmdText != null) {
                    Text(
                        text = cmdText,
                        color = c.textMuted,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                    HorizontalDivider(color = c.border)
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Copy,
                        label = "Копировать команду",
                        showChevron = false,
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("cli_cmd", cmdText))
                            menuEntry = null
                        }
                    )
                }
                if (replyText != null) {
                    if (cmdText != null) HorizontalDivider(color = c.border)
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Copy,
                        label = "Копировать ответ",
                        showChevron = false,
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("cli_reply", replyText))
                            menuEntry = null
                        }
                    )
                }
                if (cmdText != null && settled && online) {
                    HorizontalDivider(color = c.border)
                    OmmeshLinkRow(
                        icon = OmmeshIcons.Refresh,
                        label = "Отправить ещё раз",
                        showChevron = false,
                        onClick = {
                            menuEntry = null
                            sendAgain(cmdText)
                        }
                    )
                }
            }
        }
    }

    // Full Command Reference Sheet (exact `CommandHelp.tsx` + `Sheet.tsx`)
    if (helpOpen) {
        val allCmds = remember(target) { CliCatalog.commandsFor(target) }
        val qLower = helpQuery.trim().lowercase()
        val grouped = remember(allCmds, qLower) {
            val filtered = if (qLower.isEmpty()) allCmds else {
                allCmds.filter {
                    it.text.lowercase().contains(qLower) || it.about.lowercase().contains(qLower)
                }
            }
            CliGroup.entries.mapNotNull { g ->
                val rows = filtered.filter { it.group == g }
                if (rows.isEmpty()) null else g to rows
            }
        }
        ModalBottomSheet(
            onDismissRequest = { helpOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.bg,
            dragHandle = null
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 620.dp)
                    .navigationBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Справка по командам",
                        color = c.text,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    OmmeshIconButton(onClick = { helpOpen = false }, size = 32.dp) {
                        OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                    }
                }
                OmmeshSearchField(
                    value = helpQuery,
                    onValueChange = { helpQuery = it },
                    placeholder = "Поиск по команде или словам",
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 8.dp)
                )
                HorizontalDivider(color = c.border, thickness = 1.dp)

                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 20.dp)
                ) {
                    item(key = "cli_note") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(c.accentSubtle)
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = "Узел ответит только на те команды, что знает его прошивка.",
                                color = c.text,
                                fontSize = 12.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }

                    if (grouped.isEmpty()) {
                        item(key = "cli_empty") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("Ничего не нашлось", color = c.textMuted, fontSize = 13.sp)
                            }
                        }
                    } else {
                        grouped.forEach { (group, rows) ->
                            item(key = "grp_${group.name}") {
                                Text(
                                    text = group.titleRu.uppercase(),
                                    color = c.textFaint,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 0.7.sp,
                                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
                                )
                            }
                            items(rows, key = { it.text }) { cmd: CliCommand ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            applyDraft(cmd.text)
                                            helpOpen = false
                                            runCatching { focusRequester.requestFocus() }
                                        }
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = cmd.text.trim(),
                                            color = c.text,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            fontFamily = FontFamily.Monospace
                                        )
                                        Text(
                                            text = cmd.about,
                                            color = c.textMuted,
                                            fontSize = 12.sp,
                                            lineHeight = 16.sp
                                        )
                                    }
                                    OmmeshIcon(OmmeshIcons.ChevronRight, tint = c.textFaint, size = 14.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Exact Dangerous command confirmation dialog (Console.tsx:483-504)
    val pendingDanger = confirmingCmd
    if (pendingDanger != null) {
        val (dangerCmd, fromField) = pendingDanger
        val warnBody = when {
            dangerCmd.startsWith("set radio", ignoreCase = true) ->
                if (!own) "После следующей перезагрузки узел уйдёт с вашего канала. tempradio сначала пробует новые настройки на время."
                else "После следующей перезагрузки это радио перейдёт на новые настройки."
            dangerCmd.startsWith("password", ignoreCase = true) ||
                dangerCmd.startsWith("set guest.password", ignoreCase = true) ->
                "Со старым паролем больше не войти. Вкладка «Настройки» меняет пароль администратора и заодно обновляет сохранённый."
            else -> "$displayName выполнит её сразу."
        }
        AlertDialog(
            onDismissRequest = { confirmingCmd = null },
            containerColor = c.elevated,
            titleContentColor = c.text,
            textContentColor = c.textMuted,
            title = {
                Text(
                    text = "Отправить «${dangerCmd.trim()}»?",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = { Text(text = warnBody, fontSize = 13.sp, lineHeight = 18.sp) },
            confirmButton = {
                OmmeshButton(
                    onClick = {
                        confirmingCmd = null
                        sendNow(dangerCmd, clearField = fromField)
                    },
                    variant = OmmeshButtonVariant.DANGER
                ) {
                    Text("Отправить", color = c.danger, fontSize = 13.sp)
                }
            },
            dismissButton = {
                OmmeshButton(onClick = { confirmingCmd = null }) {
                    Text("Отмена", color = c.text, fontSize = 13.sp)
                }
            }
        )
    }
}

@Composable
private fun ConsoleEntryRow(
    entry: ConsoleEntryRecord,
    timeStr: String,
    onOpenMenu: () -> Unit,
    onRetry: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val hasCmd = entry.command.isNotBlank()
    val hasMenu = (hasCmd && !entry.command.contains("••")) ||
        (entry.status == "done" && !entry.reply.isNullOrBlank())

    val monoNoPad = remember {
        TextStyle(
            fontFamily = FontFamily.Monospace,
            platformStyle = PlatformTextStyle(includeFontPadding = false)
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        // Exact `.c-cmd` (flush with 12dp console padding, 8dp gap)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(4.dp))
                .then(if (hasMenu) Modifier.clickable(onClick = onOpenMenu) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = if (hasCmd) "›" else "‹",
                color = c.accent,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                style = monoNoPad
            )
            Text(
                text = if (hasCmd) entry.command else "без запроса",
                color = if (hasCmd) c.text else c.textMuted,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                style = monoNoPad
            )
            if (hasCmd && entry.tag.isNotBlank()) {
                Text(
                    text = "${entry.tag}|",
                    color = c.textFaint,
                    fontSize = 11.sp,
                    lineHeight = 18.sp,
                    style = monoNoPad
                )
            }
            Spacer(Modifier.weight(1f))
            Text(
                text = timeStr,
                color = c.textFaint,
                fontSize = 11.sp,
                lineHeight = 18.sp,
                style = monoNoPad
            )
        }

        // Exact `.c-out` (padding-left: 16dp)
        Box(modifier = Modifier.padding(start = 16.dp)) {
            when (entry.status) {
                "queued" -> Text(
                    text = "в очереди",
                    color = c.textFaint,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    style = monoNoPad
                )
                "waiting" -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        strokeWidth = 2.dp,
                        color = c.textMuted
                    )
                    Text(
                        text = "ожидание ответа…",
                        color = c.textFaint,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        style = monoNoPad
                    )
                }
                "timeout" -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "нет ответа",
                        color = c.danger,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        style = monoNoPad
                    )
                    if (hasCmd && !entry.command.contains("••")) {
                        Text(
                            text = " · ",
                            color = c.danger,
                            fontSize = 12.sp,
                            style = monoNoPad
                        )
                        Text(
                            text = "Отправить ещё раз",
                            color = c.accent,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            style = monoNoPad,
                            modifier = Modifier.clickable(onClick = onRetry)
                        )
                    }
                }
                "failed" -> Text(
                    text = entry.error?.ifBlank { "Ошибка" } ?: "Ошибка",
                    color = c.danger,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    style = monoNoPad
                )
                else -> Text(
                    text = entry.reply.orEmpty(),
                    color = c.textMuted,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    style = monoNoPad
                )
            }
        }
    }
}
