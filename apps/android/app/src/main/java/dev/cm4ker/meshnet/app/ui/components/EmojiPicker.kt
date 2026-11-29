package dev.cm4ker.meshnet.app.ui.components

import android.content.Context
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Exact reaction persistence & emoji catalog matching
 * `apps/web/src/lib/reactions.ts` and `apps/web/src/components/EmojiPicker.tsx`.
 */
object ReactionStore {
    private const val PREFS = "ommesh_reactions"
    private const val KEY_RECENT = "recent_reactions"
    private const val STRIP_SIZE = 6
    private const val RECENT_SIZE = 16

    val DEFAULT_QUICK = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

    fun recent(context: Context): List<String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_RECENT, null).orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.split('\u001F').filter { it.isNotEmpty() }.take(RECENT_SIZE)
    }

    fun strip(context: Context): List<String> {
        val chosen = recent(context)
        val out = chosen.take(STRIP_SIZE).toMutableList()
        for (e in DEFAULT_QUICK) {
            if (e !in out) out.add(e)
        }
        return out.take(STRIP_SIZE)
    }

    fun note(context: Context, emoji: String) {
        val next = (listOf(emoji) + recent(context).filter { it != emoji }).take(RECENT_SIZE)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RECENT, next.joinToString("\u001F"))
            .apply()
    }

    fun clearRecent(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_RECENT)
            .apply()
    }
}

private data class EmojiSection(
    val id: String,
    val title: String?,
    val tabGlyph: String,
    val emojis: List<String>,
    val keywords: String
)

private data class EmojiMood(
    val id: String,
    val title: String,
    val glyph: String,
    val items: List<String>
)

private val TOP_REACTIONS = listOf(
    "👍", "❤️", "🔥", "😂", "📡", "🙏", "😮", "🎉",
    "✅", "🫡", "🤝", "👀", "😢", "👏", "🤔", "💯"
)

private val RADIO_REACTIONS = listOf(
    "📡", "📶", "🔋", "🪫", "⚡", "🛰️", "🗼", "📻",
    "🧭", "🗺️", "📍", "🏕️", "⛰️", "🌲", "🌧️", "❄️",
    "☀️", "🆘", "✅", "❌", "⚠️", "🔇", "🔊", "🔌"
)

private val EMOJI_MOODS = listOf(
    EmojiMood("love", "Любовь", "♥", listOf("❤️", "🥰", "😍", "😘", "💕", "💖", "💘", "💞", "🫶", "❤️‍🔥", "💗", "💓", "🧡", "💛", "💚", "💙", "💜", "🤍")),
    EmojiMood("yes", "Да", "👍", listOf("👍", "👌", "✅", "💯", "🙌", "👏", "🤝", "🫡", "✔️", "🆗", "🤙", "💪", "☑️", "🎯")),
    EmojiMood("no", "Нет", "👎", listOf("👎", "❌", "🙅", "🛑", "⛔", "🚫", "😒", "🙄", "🤨", "😑", "🤦", "❎")),
    EmojiMood("party", "Праздник", "🎉", listOf("🎉", "🥳", "🎊", "🎈", "🍾", "🥂", "🎁", "🎂", "🏆", "🎆", "🎇", "✨", "🪩", "🍻")),
    EmojiMood("joy", "Радость", "☺", listOf("😀", "😃", "😄", "😁", "😆", "😅", "🤣", "😂", "🙂", "😊", "😇", "🤩", "😎", "🥳", "😺", "😸", "😹")),
    EmojiMood("sad", "Грусть", "☹", listOf("😢", "😭", "😞", "😔", "😟", "🙁", "🥺", "🥹", "😥", "😓", "😩", "😫", "💔", "😿"))
)

private val BASE_SECTIONS = listOf(
    EmojiSection(
        id = "faces",
        title = "СМАЙЛЫ И ЭМОЦИИ",
        tabGlyph = "☺",
        keywords = "смайл лицо смех улыбка грусть злость любовь face smile laugh happy sad angry love",
        emojis = listOf(
            "😀", "😃", "😄", "😁", "😆", "😅", "🤣", "😂",
            "🙂", "🙃", "😉", "😊", "😇", "🥰", "😍", "🤩",
            "😘", "😗", "😚", "😙", "🥲", "😋", "😛", "😜",
            "🤪", "😝", "🤑", "🤗", "🤭", "🫢", "🫣", "🤫",
            "🤔", "🫡", "🤐", "🤨", "😐", "😑", "😶", "🫥",
            "😏", "😒", "🙄", "😬", "😮‍💨", "🤥", "😌", "😔",
            "😪", "🤤", "😴", "😷", "🤒", "🤕", "🤢", "🤮",
            "🤧", "🥵", "🥶", "🥴", "😵", "🤯", "🤠", "🥳",
            "🥸", "😎", "🤓", "🧐", "😕", "🫤", "😟", "🙁",
            "😮", "😯", "😲", "😳", "🥺", "🥹", "😦", "😧",
            "😨", "😰", "😥", "😢", "😭", "😱", "😖", "😣",
            "😞", "😓", "😩", "😫", "🥱", "😤", "😡", "😠",
            "🤬", "😈", "👿", "💀", "☠️", "💩", "🤡", "👻",
            "👽", "👾", "🤖", "😺", "😸", "😹", "😻", "😼"
        )
    ),
    EmojiSection(
        id = "people",
        title = "ЛЮДИ И ЖЕСТЫ",
        tabGlyph = "👋",
        keywords = "рука жест привет лайк ок палец человек hand wave thumb ok clap people",
        emojis = listOf(
            "👋", "🤚", "🖐️", "✋", "🖖", "🫱", "🫲", "👌",
            "🤌", "🤏", "✌️", "🤞", "🫰", "🤟", "🤘", "🤙",
            "👈", "👉", "👆", "👇", "☝️", "🫵", "👍", "👎",
            "✊", "👊", "🤛", "🤜", "👏", "🙌", "🫶", "👐",
            "🤲", "🤝", "🙏", "✍️", "💅", "💪", "🦾", "👀",
            "👁️", "🧠", "🫀", "🗣️", "👤", "👥", "🫂", "🏃",
            "🚶", "🚴", "🧗", "🏕️", "🧑‍💻", "👨‍🔧", "👩‍🚀", "🦸"
        )
    ),
    EmojiSection(
        id = "nature",
        title = "ЖИВОТНЫЕ И ПРИРОДА",
        tabGlyph = "🌿",
        keywords = "природа животное кот собака огонь солнце дождь снег лес горы nature animal cat dog fire sun rain snow tree",
        emojis = listOf(
            "🐶", "🐱", "🐭", "🐹", "🐰", "🦊", "🐻", "🐼",
            "🐨", "🐯", "🦁", "🐮", "🐷", "🐸", "🐵", "🙈",
            "🙉", "🙊", "🐔", "🐧", "🐦", "🦅", "🦉", "🦇",
            "🐺", "🐗", "🐴", "🦄", "🐝", "🦋", "🐌", "🐞",
            "🐢", "🐍", "🦎", "🐙", "🦑", "🦀", "🐬", "🐳",
            "🌵", "🎄", "🌲", "🌳", "🌴", "🌱", "🌿", "☘️",
            "🍀", "🍁", "🍂", "🍃", "🍄", "🌻", "🌹", "🌷",
            "🌍", "🌎", "🌏", "🌕", "🌙", "⭐", "🌟", "✨",
            "⚡", "☄️", "💥", "🔥", "🌪️", "🌈", "☀️", "🌤️",
            "⛅", "☁️", "🌧️", "⛈️", "🌩️", "🌨️", "❄️", "💧"
        )
    ),
    EmojiSection(
        id = "food",
        title = "ЕДА И НАПИТКИ",
        tabGlyph = "☕",
        keywords = "еда кофе чай пицца бургер пиво торт food coffee tea pizza burger beer cake drink",
        emojis = listOf(
            "🍏", "🍎", "🍐", "🍊", "🍋", "🍌", "🍉", "🍇",
            "🍓", "🫐", "🍒", "🍑", "🥭", "🍍", "🥥", "🥝",
            "🍅", "🥑", "🥦", "🌶️", "🌽", "🥕", "🧄", "🥔",
            "🍞", "🥐", "🥖", "🥨", "🧀", "🥚", "🍳", "🥞",
            "🥓", "🥩", "🍗", "🌭", "🍔", "🍟", "🍕", "🥪",
            "🌮", "🌯", "🥗", "🍜", "🍝", "🍣", "🍤", "🥟",
            "🍦", "🍩", "🍪", "🎂", "🍰", "🍫", "🍬", "🍯",
            "☕", "🍵", "🧃", "🥤", "🧋", "🍺", "🍻", "🥂",
            "🍷", "🥃", "🍸", "🍾"
        )
    ),
    EmojiSection(
        id = "travel",
        title = "ПУТЕШЕСТВИЯ И МЕСТА",
        tabGlyph = "🚗",
        keywords = "машина велосипед поезд самолёт горы палатка дом город карта car bike train plane mountain tent home map",
        emojis = listOf(
            "🚗", "🚕", "🚙", "🚌", "🚎", "🏎️", "🚓", "🚑",
            "🚒", "🚐", "🛻", "🚚", "🚜", "🏍️", "🛵", "🚲",
            "🛴", "🚂", "🚆", "🚇", "🚊", "✈️", "🛫", "🚁",
            "🚀", "🛸", "⛵", "🚤", "🛳️", "⚓", "⛽", "🚦",
            "🗺️", "🧭", "🏔️", "⛰️", "🌋", "🗻", "🏕️", "🏖️",
            "🏜️", "🏝️", "🏞️", "🏟️", "🏛️", "🏗️", "🏠", "🏡",
            "🏢", "🏥", "🗼", "🗽", "🌉", "🌃", "🏙️", "🌅"
        )
    ),
    EmojiSection(
        id = "activity",
        title = "АКТИВНОСТЬ И ПРАЗДНИК",
        tabGlyph = "⚽",
        keywords = "спорт мяч игра праздник кубок медаль музыка гитара sport ball game party trophy medal music",
        emojis = listOf(
            "⚽", "🏀", "🏈", "⚾", "🎾", "🏐", "🏉", "🎱",
            "🏓", "🏸", "🏒", "🥊", "🥋", "⛳", "⛸️", "🎣",
            "🎿", "🛷", "🎯", "🎳", "🎮", "🕹️", "🎲", "🧩",
            "♟️", "🎭", "🎨", "🎬", "🎤", "🎧", "🎼", "🎹",
            "🥁", "🎸", "🎺", "🎻", "🏆", "🥇", "🥈", "🥉",
            "🏅", "🎖️", "🎉", "🎊", "🎈", "🎁", "🎀", "🎆"
        )
    ),
    EmojiSection(
        id = "objects",
        title = "ПРЕДМЕТЫ И ТЕХНИКА",
        tabGlyph = "💡",
        keywords = "телефон компьютер радио батарея фонарик ключ замок инструмент лампа phone computer radio battery key lock tool bulb",
        emojis = listOf(
            "⌚", "📱", "💻", "⌨️", "🖥️", "🖨️", "🖱️", "💾",
            "💿", "📷", "📹", "🎥", "📞", "☎️", "📺", "📻",
            "🎙️", "🎚️", "🧭", "⏱️", "⏲️", "⏰", "📡", "🔋",
            "🪫", "🔌", "💡", "🔦", "🕯️", "🧯", "🛢️", "💸",
            "💵", "💰", "💳", "💎", "⚖️", "🪜", "🧰", "🪛",
            "🔧", "🔨", "⚒️", "🛠️", "⛏️", "🪚", "🔩", "⚙️",
            "🔗", "⛓️", "🧲", "🔫", "💣", "🔪", "🛡️", "🚬",
            "💊", "🩹", "🩺", "🔭", "🔬", "🕳️", "🔑", "🗝️",
            "🔒", "🔓", "📦", "📫", "📝", "✏️", "📌", "📍",
            "📎", "✂️", "🗂️", "📅", "📊", "📈", "📉", "🗑️"
        )
    ),
    EmojiSection(
        id = "symbols",
        title = "СИМВОЛЫ И ЗНАКИ",
        tabGlyph = "♥",
        keywords = "сердце знак галочка крест стоп внимание стрелка сто процент heart check cross stop warn arrow 100",
        emojis = listOf(
            "❤️", "🧡", "💛", "💚", "💙", "💜", "🖤", "🤍",
            "🤎", "💔", "❤️‍🔥", "💕", "💞", "💓", "💗", "💖",
            "💘", "💝", "☮️", "✝️", "☪️", "🕉️", "☸️", "✡️",
            "☯️", "☦️", "⚠️", "🚸", "⛔", "🚫", "🚳", "🚭",
            "🚯", "🚱", "🚷", "📵", "🔞", "☢️", "☣️", "⬆️",
            "↗️", "➡️", "↘️", "⬇️", "↙️", "⬅️", "↖️", "↕️",
            "↔️", "🔄", "🔃", "🎵", "🎶", "➕", "➖", "➗",
            "✖️", "♾️", "💲", "💱", "™️", "©️", "®️", "☑️",
            "✔️", "✅", "❌", "❎", "➰", "➿", "✳️", "✴️",
            "❇️", "‼️", "⁉️", "❓", "❔", "❕", "❗", "💯",
            "🆗", "🆙", "🆒", "🆕", "🆓", "🆘", "🔴", "🟠",
            "🟡", "🟢", "🔵", "🟣", "⚫", "⚪", "🟤", "🏁"
        )
    )
)

private val EMOJI_SEARCH_TAGS: Map<String, String> = mapOf(
    "👍" to "лайк да класс ок палец вверх like yes ok thumb up",
    "👎" to "дизлайк нет плохо палец вниз dislike no thumb down",
    "❤️" to "сердце любовь красное heart love red",
    "🔥" to "огонь пожар круто fire hot lit",
    "😂" to "смех слёзы хаха lol laugh tears",
    "🤣" to "ржу смех rofl laugh",
    "😮" to "ого вау удивление wow surprised",
    "😢" to "грусть плачу слеза sad cry tear",
    "😭" to "рыдаю плачу cry sob",
    "🙏" to "спасибо пожалуйста молитва thanks please pray",
    "🎉" to "праздник салют ура party celebrate",
    "💯" to "сто процент идеально 100 perfect",
    "👋" to "привет пока рука hello bye wave",
    "😈" to "чёрт дьявол хитрый devil evil",
    "📡" to "антенна радио связь сигнал эфир antenna radio signal",
    "📶" to "сигнал связь антенна signal bars",
    "🔋" to "батарея заряд аккумулятор battery power",
    "🪫" to "разряд батарея низкий low battery",
    "⚡" to "молния ток энергия lightning bolt power",
    "🛰️" to "спутник космос satellite",
    "🗼" to "вышка башня ретранслятор tower mast repeater",
    "📻" to "рация радио приёмник radio",
    "🧭" to "компас навигация compass",
    "🗺️" to "карта мир map",
    "📍" to "точка метка геолокация pin location",
    "🏕️" to "палатка поход лагерь camp tent",
    "⛰️" to "гора вершина холм mountain hill",
    "🌲" to "лес ёлка дерево forest tree",
    "🌧️" to "дождь туча rain cloud",
    "❄️" to "снег зима холод snow cold",
    "☀️" to "солнце тепло день sun",
    "🆘" to "сос помощь тревога sos help",
    "✅" to "готово ок галочка check done ok",
    "❌" to "нет крест ошибка cross no error",
    "⚠️" to "внимание предупреждение warning alert",
    "🫡" to "честь есть понял salute",
    "🤝" to "рукопожатие договорились handshake deal",
    "👀" to "глаза смотрю вижу eyes look",
    "👏" to "аплодисменты браво clap bravo",
    "🤔" to "думаю хм think hmm",
    "😎" to "крутой очки cool sunglasses",
    "🥳" to "праздник вечеринка party",
    "🚲" to "велосипед байк bike bicycle",
    "🚗" to "машина авто car",
    "☕" to "кофе чай кружка coffee tea"
)

private sealed interface PickerListRow {
    val stableKey: String
    data object SearchBar : PickerListRow {
        override val stableKey = "search"
    }
    data class Header(val sectionId: String, val title: String, val clearRecent: Boolean = false) : PickerListRow {
        override val stableKey = "h:$sectionId"
    }
    data class EmojiRow(val sectionId: String, val rowIdx: Int, val emojis: List<String>) : PickerListRow {
        override val stableKey = "r:$sectionId:$rowIdx"
    }
    data object Empty : PickerListRow {
        override val stableKey = "empty"
    }
}

/**
 * Full scrollable, searchable, expandable EmojiPicker matching
 * `apps/web/src/components/EmojiPicker.tsx` and `sheets.css:259-486`.
 * Uses caller-provided [nestedScrollConnection] + GPU `graphicsLayer` offset for 120fps rise/collapse.
 */
@Composable
fun OmmeshEmojiPicker(
    context: Context,
    activeEmoji: String?,
    fixedListHeight: Dp,
    nestedScrollConnection: NestedScrollConnection,
    onExpandFull: () -> Unit,
    onToggleExpand: () -> Unit,
    onDragHandle: (Float) -> Unit,
    onDragHandleEnd: () -> Unit,
    onPick: (String) -> Unit,
    onFold: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = LocalOmmeshColors.current
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    fun hideKeyboard() {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }
    val emojiTextPx = with(density) { 25.sp.toPx() }
    val emojiPaint = remember(emojiTextPx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = emojiTextPx
            textAlign = Paint.Align.CENTER
        }
    }
    val emojiBaselineOffset = remember(emojiPaint) {
        val fm = emojiPaint.fontMetrics
        -(fm.ascent + fm.descent) / 2f
    }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var query by remember { mutableStateOf("") }
    var selectedMood by remember { mutableStateOf<EmojiMood?>(null) }
    var recentList by remember { mutableStateOf(ReactionStore.recent(context)) }
    var activeTabId by remember { mutableStateOf("top") }

    val sections = remember(recentList) {
        buildList {
            add(EmojiSection("top", null, "🕒", TOP_REACTIONS, "часто топ популярные top"))
            if (recentList.isNotEmpty()) {
                add(EmojiSection("recent", "НЕДАВНИЕ", "🕒", recentList, "недавние recent"))
            }
            add(EmojiSection("radio", "РАДИО И ЭФИР", "📡", RADIO_REACTIONS, "радио эфир антенна вышка батарея radio antenna"))
            addAll(BASE_SECTIONS)
        }
    }

    val tabs = remember {
        listOf(
            "top" to "🕒",
            "radio" to "📡",
            "faces" to "☺",
            "people" to "👋",
            "nature" to "🌿",
            "food" to "☕",
            "travel" to "🚗",
            "activity" to "⚽",
            "objects" to "💡",
            "symbols" to "♥"
        )
    }

    val q = query.trim().lowercase()
    val filteredEmojis: List<String>? = remember(q, selectedMood, sections) {
        when {
            q.isNotEmpty() -> {
                val out = LinkedHashSet<String>()
                for ((emoji, tags) in EMOJI_SEARCH_TAGS) {
                    if (tags.contains(q)) out.add(emoji)
                }
                for (sec in sections) {
                    if (sec.keywords.contains(q) || sec.title?.lowercase()?.contains(q) == true) {
                        out.addAll(sec.emojis)
                    }
                }
                out.toList()
            }
            selectedMood != null -> selectedMood!!.items
            else -> null
        }
    }

    val rows: List<PickerListRow> = remember(sections, filteredEmojis, q, selectedMood) {
        buildList {
            add(PickerListRow.SearchBar)
            if (filteredEmojis == null) {
                for (sec in sections) {
                    if (sec.title != null) {
                        add(PickerListRow.Header(sec.id, sec.title, clearRecent = sec.id == "recent"))
                    }
                    sec.emojis.chunked(8).forEachIndexed { idx, chunk ->
                        add(PickerListRow.EmojiRow(sec.id, idx, chunk))
                    }
                }
            } else if (filteredEmojis.isNotEmpty()) {
                val heading = if (q.isNotEmpty()) "НАЙДЕНО: ${filteredEmojis.size}" else selectedMood!!.title.uppercase()
                add(PickerListRow.Header("found", heading))
                filteredEmojis.chunked(8).forEachIndexed { idx, chunk ->
                    add(PickerListRow.EmojiRow("found", idx, chunk))
                }
            } else {
                add(PickerListRow.Empty)
            }
        }
    }

    val sectionIndexMap = remember(rows) {
        val map = mutableMapOf<String, Int>()
        rows.forEachIndexed { idx, row ->
            val secId = when (row) {
                is PickerListRow.Header -> row.sectionId
                is PickerListRow.EmojiRow -> row.sectionId
                else -> null
            }
            if (secId != null && secId !in map) map[secId] = idx
        }
        map
    }

    // Track active category tab without per-pixel recomposition
    LaunchedEffect(rows, filteredEmojis) {
        if (filteredEmojis != null) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { firstIdx ->
                val sec = when (val item = rows.getOrNull(firstIdx)) {
                    is PickerListRow.Header -> item.sectionId
                    is PickerListRow.EmojiRow -> item.sectionId
                    else -> "top"
                }
                activeTabId = if (sec == "recent") "top" else sec
            }
    }

    Column(modifier = modifier.fillMaxSize().nestedScroll(nestedScrollConnection)) {
        // Grab bar + sticky header (smoothly draggable up/down pixel-by-pixel)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragEnd = { onDragHandleEnd() },
                        onDragCancel = { onDragHandleEnd() },
                        onVerticalDrag = { _, dy -> onDragHandle(dy) }
                    )
                }
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(16.dp)
                    .clickable(onClick = onToggleExpand),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(c.borderStrong)
                )
            }

            // Sticky `.emoji-band` (category tabs + fold-back ChevronUp button)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    tabs.forEach { (id, glyph) ->
                        val on = filteredEmojis == null && activeTabId == id
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(if (on) c.selected else Color.Transparent)
                                .clickable {
                                    hideKeyboard()
                                    if (filteredEmojis != null) {
                                        query = ""
                                        selectedMood = null
                                    }
                                    activeTabId = id
                                    onExpandFull()
                                    val targetIdx = if (id == "top") 0 else (sectionIndexMap[id] ?: 0)
                                    scope.launch {
                                        if (kotlin.math.abs(targetIdx - listState.firstVisibleItemIndex) > 16) {
                                            listState.scrollToItem(targetIdx)
                                        } else {
                                            listState.animateScrollToItem(targetIdx)
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            when (id) {
                                "top" -> OmmeshIcon(OmmeshIcons.Clock, tint = if (on) c.text else c.textMuted, size = 18.dp)
                                "radio" -> OmmeshIcon(OmmeshIcons.Radio, tint = if (on) c.text else c.textMuted, size = 18.dp)
                                else -> Text(
                                    text = glyph,
                                    color = if (on) c.text else c.textMuted,
                                    fontSize = 17.sp
                                )
                            }
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onFold),
                    contentAlignment = Alignment.Center
                ) {
                    OmmeshIcon(OmmeshIcons.ChevronUp, tint = c.textMuted, size = 19.dp)
                }
            }
            HorizontalDivider(color = c.border, thickness = 1.dp)
        }

        // Scrollable `.emoji-scroll` body: pinned to Top + fixed height + clipToBounds = 0 relayouts & clean header!
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clipToBounds(),
            contentAlignment = Alignment.TopStart
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight(align = Alignment.Top, unbounded = true)
                    .height(fixedListHeight),
                contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 24.dp)
            ) {
            items(
                items = rows,
                key = { it.stableKey },
                contentType = { it::class }
            ) { row ->
                when (row) {
                    is PickerListRow.SearchBar -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .height(40.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(c.hover)
                                .padding(start = 12.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OmmeshIcon(OmmeshIcons.Search, tint = c.textMuted, size = 17.dp)
                            Box(
                                modifier = Modifier.weight(1f),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (query.isEmpty()) {
                                    Text("Поиск", color = c.textMuted, fontSize = 14.sp)
                                }
                                BasicTextField(
                                    value = query,
                                    onValueChange = {
                                        query = it
                                        selectedMood = null
                                        if (it.isNotEmpty()) onExpandFull()
                                    },
                                    singleLine = true,
                                    textStyle = TextStyle(color = c.text, fontSize = 14.sp),
                                    cursorBrush = SolidColor(c.accent),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            if (q.isEmpty()) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(1.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    EMOJI_MOODS.forEach { mood ->
                                        val isOn = selectedMood?.id == mood.id
                                        Box(
                                            modifier = Modifier
                                                .size(30.dp)
                                                .clip(CircleShape)
                                                .background(if (isOn) c.accentSubtle else Color.Transparent)
                                                .clickable {
                                                    selectedMood = if (isOn) null else mood
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = mood.glyph,
                                                color = if (isOn) c.accent else c.textMuted,
                                                fontSize = 15.sp
                                            )
                                        }
                                    }
                                }
                            }
                            if (q.isNotEmpty() || selectedMood != null) {
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(c.borderStrong)
                                        .clickable {
                                            query = ""
                                            selectedMood = null
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    OmmeshIcon(OmmeshIcons.Close, tint = c.text, size = 13.dp)
                                }
                            }
                        }
                    }

                    is PickerListRow.Header -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp, bottom = 4.dp)
                        ) {
                            Text(
                                text = row.title,
                                color = c.textMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.5.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (row.clearRecent) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .clickable {
                                            ReactionStore.clearRecent(context)
                                            recentList = emptyList()
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    OmmeshIcon(OmmeshIcons.Close, tint = c.textMuted, size = 14.dp)
                                }
                            }
                        }
                    }

                    is PickerListRow.EmojiRow -> {
                        // Single hardware-accelerated Canvas per row (1 Compose node instead of 40!) = 120fps scroll
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(42.dp)
                                .pointerInput(row.emojis) {
                                    detectTapGestures { offset ->
                                        val cellW = size.width / 8f
                                        if (cellW > 0f) {
                                            val col = (offset.x / cellW).toInt().coerceIn(0, 7)
                                            row.emojis.getOrNull(col)?.let { picked ->
                                                hideKeyboard()
                                                ReactionStore.note(context, picked)
                                                onPick(picked)
                                            }
                                        }
                                    }
                                }
                        ) {
                            val cellW = size.width / 8f
                            val cy = size.height / 2f + emojiBaselineOffset
                            val cornerPx = 12.dp.toPx()
                            for (i in row.emojis.indices) {
                                val emoji = row.emojis[i]
                                if (emoji == activeEmoji) {
                                    drawRoundRect(
                                        color = c.accentSubtle,
                                        topLeft = Offset(i * cellW, 0f),
                                        size = Size(cellW, size.height),
                                        cornerRadius = CornerRadius(cornerPx, cornerPx)
                                    )
                                }
                                drawIntoCanvas { canvas ->
                                    canvas.nativeCanvas.drawText(
                                        emoji,
                                        i * cellW + cellW / 2f,
                                        cy,
                                        emojiPaint
                                    )
                                }
                            }
                        }
                    }

                    is PickerListRow.Empty -> {
                        Text(
                            text = "Ничего не найдено",
                            color = c.textMuted,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp)
                        )
                    }
                }
            }
        }
        }
    }
}
