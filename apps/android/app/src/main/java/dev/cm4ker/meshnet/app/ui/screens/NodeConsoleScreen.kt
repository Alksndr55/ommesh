package dev.cm4ker.meshnet.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.model.ConsoleEntryRecord
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.LoginRecord
import dev.cm4ker.meshnet.app.ui.components.OmmeshButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshButtonSize
import dev.cm4ker.meshnet.app.ui.components.OmmeshButtonVariant
import dev.cm4ker.meshnet.app.ui.components.OmmeshGroup
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcon
import dev.cm4ker.meshnet.app.ui.components.OmmeshIconButton
import dev.cm4ker.meshnet.app.ui.components.OmmeshIcons
import dev.cm4ker.meshnet.app.ui.components.OmmeshLinkRow
import dev.cm4ker.meshnet.app.ui.components.OmmeshRowDivider
import dev.cm4ker.meshnet.app.ui.components.OmmeshScreenHead
import dev.cm4ker.meshnet.app.ui.components.OmmeshSwitch
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val MAX_PASSWORD_BYTES = 15

private val DANGEROUS_CLI_RE = Regex(
    """^(reboot|clkreboot|erase|start ota|fw (update|install|rollback|wifi|ble)\b|poweroff|shutdown|set radio |set pin |password |set prv\.key|set guest\.password|setperm |set wifi\.(ssid|pwd) )""",
    RegexOption.IGNORE_CASE
)

private val QUICK_COMMANDS = listOf(
    "ver" to "Версия прошивки",
    "clock" to "Текущее время узла",
    "stats" to "Статистика радио и пакетов",
    "neighbors" to "Список соседей репитера",
    "get name" to "Имя узла",
    "get radio" to "Частота, полоса, SF, CR",
    "get tx" to "Мощность передатчика",
    "advert" to "Отправить анонс по сети",
    "advert.zerohop" to "Отправить локальный анонс",
    "reboot" to "Перезагрузить узел"
)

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
                Text("Вход · $displayName", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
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
                            Text("Пароль администратора или гостя", color = c.textFaint, fontSize = 14.sp)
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
                    text = if (tooLong) "Пароль не длиннее $MAX_PASSWORD_BYTES байт (сейчас $pwdBytes)" else "Оставьте пустым для гостевого входа",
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
                    Text("Запомнить пароль на телефоне", color = c.text, fontSize = 13.5.sp)
                    OmmeshSwitch(checked = rememberPwd, onCheckedChange = { rememberPwd = it })
                }

                if (login != null) {
                    Text(
                        text = if (login.ok) "Последний вход: ${aclRoleNameRu(login.role)}" else "Последний вход отклонён узлом",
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
 * 1-to-1 port of `apps/web/src/components/node/Console.tsx` + `CommandHelp.tsx`:
 * Interactive remote CLI terminal with history, quick commands, help sheet,
 * and dangerous-command confirmation.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodeConsoleScreen(
    contact: ContactRecord,
    entries: List<ConsoleEntryRecord>,
    online: Boolean,
    onSendCommand: (String) -> Unit,
    onClearHistory: () -> Unit,
    onBack: () -> Unit
) {
    val c = LocalOmmeshColors.current
    val context = LocalContext.current
    val displayName = contact.name.ifBlank { contact.publicKey.take(10) }
    var draft by remember { mutableStateOf("") }
    var helpOpen by remember { mutableStateOf(false) }
    var confirmingCmd by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    LaunchedEffect(entries.size) {
        if (entries.isNotEmpty()) {
            listState.animateScrollToItem(entries.lastIndex)
        }
    }

    fun trySend(cmd: String, clearField: Boolean) {
        val trimmed = cmd.trim()
        if (trimmed.isEmpty() || !online) return
        if (DANGEROUS_CLI_RE.containsMatchIn(trimmed)) {
            confirmingCmd = trimmed
        } else {
            if (clearField) draft = ""
            onSendCommand(trimmed)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bg)
            .imePadding()
    ) {
        OmmeshScreenHead(
            title = "Консоль · $displayName",
            onBack = onBack,
            actions = {
                OmmeshIconButton(onClick = { helpOpen = true }) {
                    OmmeshIcon(OmmeshIcons.Info, tint = c.textMuted, size = 18.dp)
                }
                if (entries.isNotEmpty()) {
                    OmmeshIconButton(onClick = onClearHistory) {
                        OmmeshIcon(OmmeshIcons.Trash, tint = c.textMuted, size = 17.dp)
                    }
                }
            }
        )

        // Quick command chips bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            QUICK_COMMANDS.take(6).forEach { (cmd, _) ->
                Text(
                    text = cmd,
                    color = c.accent,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(c.panel)
                        .border(1.dp, c.border, RoundedCornerShape(8.dp))
                        .clickable { trySend(cmd, clearField = false) }
                        .padding(horizontal = 9.dp, vertical = 5.dp)
                )
            }
        }
        HorizontalDivider(color = c.border)

        // Terminal output list
        if (entries.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Введите команду (например, ver, clock, stats) или выберите из подсказок выше.",
                    color = c.textMuted,
                    fontSize = 13.sp
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(entries, key = { it.id }) { entry ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(c.panel)
                            .border(1.dp, c.border, RoundedCornerShape(10.dp))
                            .clickable {
                                val textToCopy = entry.reply?.ifBlank { entry.command } ?: entry.command
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("cli", textToCopy))
                            }
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "> ${entry.command.ifBlank { "(ответ)" }}",
                                color = c.accent,
                                fontSize = 12.5.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = timeFmt.format(Date(entry.atMs)),
                                color = c.textFaint,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                        Text(
                            text = when {
                                !entry.reply.isNullOrBlank() -> entry.reply
                                entry.status == "waiting" -> "Ожидание ответа по эфиру…"
                                else -> "(пустой ответ)"
                            },
                            color = if (entry.reply.isNullOrBlank()) c.textMuted else c.text,
                            fontSize = 12.5.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 17.sp
                        )
                    }
                }
            }
        }

        // Command composer
        HorizontalDivider(color = c.border)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(c.bg)
                .navigationBarsPadding()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(c.panel)
                    .border(1.dp, c.borderStrong, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (draft.isEmpty()) {
                    Text("Команда CLI…", color = c.textFaint, fontSize = 14.sp, fontFamily = FontFamily.Monospace)
                }
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    textStyle = TextStyle(color = c.text, fontSize = 14.sp, fontFamily = FontFamily.Monospace),
                    cursorBrush = SolidColor(c.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { trySend(draft, clearField = true) }),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(if (online && draft.isNotBlank()) c.accent else c.chrome)
                    .clickable(enabled = online && draft.isNotBlank()) { trySend(draft, clearField = true) },
                contentAlignment = Alignment.Center
            ) {
                OmmeshIcon(
                    OmmeshIcons.Send,
                    tint = if (online && draft.isNotBlank()) c.accentContrast else c.textFaint,
                    size = 18.dp
                )
            }
        }
    }

    if (helpOpen) {
        ModalBottomSheet(
            onDismissRequest = { helpOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = c.bg,
            dragHandle = null
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(top = 14.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Справка по командам", color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    OmmeshIconButton(onClick = { helpOpen = false }) {
                        OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 18.dp)
                    }
                }
                OmmeshGroup {
                    QUICK_COMMANDS.forEachIndexed { idx, (cmd, desc) ->
                        if (idx > 0) OmmeshRowDivider()
                        OmmeshLinkRow(
                            label = cmd,
                            hint = desc,
                            showChevron = false,
                            onClick = {
                                draft = cmd
                                helpOpen = false
                            }
                        )
                    }
                }
            }
        }
    }

    val pendingDangerous = confirmingCmd
    if (pendingDangerous != null) {
        AlertDialog(
            onDismissRequest = { confirmingCmd = null },
            containerColor = c.elevated,
            titleContentColor = c.text,
            textContentColor = c.textMuted,
            title = { Text("Отправить опасную команду?", fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    text = "Команда «$pendingDangerous» может перезагрузить узел или изменить доступ.",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                OmmeshButton(
                    onClick = {
                        confirmingCmd = null
                        draft = ""
                        onSendCommand(pendingDangerous)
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
