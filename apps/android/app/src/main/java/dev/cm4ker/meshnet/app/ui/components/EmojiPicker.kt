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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.cm4ker.meshnet.app.session.AppSettingsStore
import dev.cm4ker.meshnet.app.text.LocalOmmeshLang
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import dev.cm4ker.meshnet.app.text.i18n
import androidx.compose.material3.LocalTextStyle
import dev.cm4ker.meshnet.app.ui.theme.LocalOmmeshColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Reaction persistence matching `apps/web/src/lib/reactions.ts` and `AppSettingsStore` (`ommesh_prefs`).
 * Stores recent reactions under `"recent_reactions_json"` in `ommesh_prefs` (migrating one-time from
 * legacy `"ommesh_reactions"` storage when absent).
 */
object ReactionStore {
    private const val PREFS = AppSettingsStore.PREFS_NAME
    private const val KEY_RECENT_JSON = "recent_reactions_json"
    private const val LEGACY_PREFS = "ommesh_reactions"
    private const val LEGACY_KEY_RECENT = "recent_reactions"
    private const val STRIP_SIZE = 6
    private const val RECENT_SIZE = 16

    val DEFAULT_QUICK = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

    fun recent(context: Context): List<String> {
        val sp = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (sp.contains(KEY_RECENT_JSON)) {
            return parseJsonList(sp.getString(KEY_RECENT_JSON, null))
        }
        val legacyRaw = context.applicationContext
            .getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
            .getString(LEGACY_KEY_RECENT, null)
            .orEmpty()
        if (legacyRaw.isBlank()) return emptyList()
        val migrated = legacyRaw.split('\u001F')
            .filter { it.isNotEmpty() }
            .distinct()
            .take(RECENT_SIZE)
        if (migrated.isNotEmpty()) {
            sp.edit().putString(KEY_RECENT_JSON, JSONArray(migrated).toString()).apply()
        }
        return migrated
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
        if (emoji.isBlank()) return
        val next = (listOf(emoji) + recent(context).filter { it != emoji }).take(RECENT_SIZE)
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RECENT_JSON, JSONArray(next).toString())
            .apply()
    }

    fun clearRecent(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RECENT_JSON, "[]")
            .apply()
        context.applicationContext
            .getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(LEGACY_KEY_RECENT)
            .apply()
    }

    private fun parseJsonList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val seen = LinkedHashSet<String>(arr.length())
            for (i in 0 until arr.length()) {
                val item = arr.optString(i, "")
                if (item.isNotEmpty()) {
                    seen.add(item)
                    if (seen.size >= RECENT_SIZE) break
                }
            }
            seen.toList()
        }.getOrElse { emptyList() }
    }
}

@Immutable
data class EmojiEntry(
    val emoji: String,
    val name: String,
    val key: String,
    val words: List<String>
)

@Immutable
data class EmojiGroup(
    val id: String,
    val items: List<EmojiEntry>
)

@Immutable
data class EmojiCatalog(
    val groups: List<EmojiGroup>,
    val byEmoji: Map<String, EmojiEntry>
)

/**
 * Full localized Unicode emoji catalog loader & search engine matching `apps/web/src/lib/emojiData.ts`.
 * Loads `assets/emoji/{en,ru}.json` (8 groups, ~1,580 entries, synced from Web by `syncWebEmoji`)
 * asynchronously on [Dispatchers.Default] and caches in memory per language code.
 */
object EmojiCatalogStore {
    val UNICODE_GROUPS: List<String> = listOf(
        "faces", "people", "nature", "food", "travel", "activity", "objects", "symbols"
    )

    private val WORD_SPLIT_REGEX = Regex("[\\s,:()\u00AB\u00BB\"]+")
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val cache = ConcurrentHashMap<String, EmojiCatalog>()

    private fun normalizeLang(lang: String): String =
        if (lang.trim().lowercase(Locale.US) == OmmeshI18n.LANG_RU) OmmeshI18n.LANG_RU else OmmeshI18n.LANG_EN

    /**
     * Exact case/lookalike folding matching `fold()` in `apps/web/src/lib/messageSearch.ts`
     * (lowercase + Cyrillic lookalike twins & `ё -> e`).
     */
    fun fold(text: String): String {
        if (text.isEmpty()) return ""
        val sb = StringBuilder(text.length)
        val lowered = text.lowercase(Locale.ROOT)
        for (i in lowered.indices) {
            val ch = lowered[i]
            val mapped = when (ch) {
                '\u0430' -> 'a'
                '\u0432' -> 'b'
                '\u0435' -> 'e'
                '\u0451' -> 'e'
                '\u0437' -> '3'
                '\u043A' -> 'k'
                '\u043C' -> 'm'
                '\u043D' -> 'h'
                '\u043E' -> 'o'
                '\u0440' -> 'p'
                '\u0441' -> 'c'
                '\u0442' -> 't'
                '\u0443' -> 'y'
                '\u0445' -> 'x'
                '\u044C' -> 'b'
                '\u0456' -> 'i'
                else -> ch
            }
            sb.append(mapped)
        }
        return sb.toString()
    }

    /** Parses `Record<UnicodeGroup, [emoji, name, searchWords][]>` JSON into an indexed [EmojiCatalog]. */
    fun parseJson(rawJson: String): EmojiCatalog {
        val root = JSONObject(rawJson)
        val byEmoji = HashMap<String, EmojiEntry>(1600)
        val groups = ArrayList<EmojiGroup>(UNICODE_GROUPS.size)
        for (groupId in UNICODE_GROUPS) {
            val arr = root.optJSONArray(groupId)
            val items = ArrayList<EmojiEntry>(arr?.length() ?: 0)
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val tuple = arr.optJSONArray(i) ?: continue
                    val emoji = tuple.optString(0, "")
                    if (emoji.isEmpty()) continue
                    val name = tuple.optString(1, "")
                    val wordsRaw = tuple.optString(2, "")
                    val foldedName = fold(name)
                    val combined = if (wordsRaw.isEmpty()) foldedName else fold("$name $wordsRaw")
                    val tokens = LinkedHashSet<String>()
                    for (token in combined.split(WORD_SPLIT_REGEX)) {
                        if (token.isNotEmpty()) tokens.add(token)
                    }
                    val entry = EmojiEntry(
                        emoji = emoji,
                        name = name,
                        key = foldedName,
                        words = tokens.toList()
                    )
                    byEmoji[emoji] = entry
                    items.add(entry)
                }
            }
            groups.add(EmojiGroup(id = groupId, items = items))
        }
        return EmojiCatalog(groups = groups, byEmoji = byEmoji)
    }

    /**
     * Finds entries whose name or search words start with every word in [query],
     * ranking entries whose folded name starts with the full folded query first
     * (exact port of `searchEmoji` in `apps/web/src/lib/emojiData.ts`).
     */
    fun search(catalog: EmojiCatalog, query: String): List<EmojiEntry> {
        val head = fold(query.trim())
        if (head.isEmpty()) return emptyList()
        val terms = head.split(WHITESPACE_REGEX).filter { it.isNotEmpty() }
        if (terms.isEmpty()) return emptyList()
        val named = ArrayList<EmojiEntry>()
        val tagged = ArrayList<EmojiEntry>()
        for (group in catalog.groups) {
            for (entry in group.items) {
                val matchesAll = terms.all { term ->
                    entry.words.any { word -> word.startsWith(term) }
                }
                if (!matchesAll) continue
                if (entry.key.startsWith(head)) {
                    named.add(entry)
                } else {
                    tagged.add(entry)
                }
            }
        }
        return if (named.isEmpty()) tagged else if (tagged.isEmpty()) named else (named + tagged)
    }

    /** Returns capitalized localized emoji name matching `emojiName()` in `emojiData.ts`. */
    fun emojiName(catalog: EmojiCatalog?, emoji: String, lang: String = OmmeshI18n.currentLang): String? {
        val name = catalog?.byEmoji?.get(emoji)?.name ?: return null
        if (name.isEmpty()) return null
        val locale = if (normalizeLang(lang) == OmmeshI18n.LANG_RU) Locale.forLanguageTag("ru") else Locale.US
        return name.replaceFirstChar { ch -> ch.titlecase(locale) }
    }

    fun cached(lang: String): EmojiCatalog? = cache[normalizeLang(lang)]

    /** Loads the localized asset catalog on [Dispatchers.Default], caching successful loads. */
    suspend fun load(context: Context, lang: String): EmojiCatalog {
        val code = normalizeLang(lang)
        cache[code]?.let { return it }
        return withContext(Dispatchers.Default) {
            cache[code]?.let { return@withContext it }
            val loaded = runCatching {
                val raw = context.applicationContext.assets.open("emoji/$code.json")
                    .bufferedReader(Charsets.UTF_8)
                    .use { it.readText() }
                parseJson(raw)
            }.getOrElse {
                if (code != OmmeshI18n.LANG_EN) {
                    runCatching {
                        val raw = context.applicationContext.assets.open("emoji/en.json")
                            .bufferedReader(Charsets.UTF_8)
                            .use { it.readText() }
                        parseJson(raw)
                    }.getOrNull()
                } else {
                    null
                }
            }
            if (loaded != null) {
                cache[code] = loaded
                loaded
            } else {
                FALLBACK_CATALOG
            }
        }
    }

    private fun fallbackGroup(id: String, vararg emojis: String): EmojiGroup =
        EmojiGroup(
            id = id,
            items = emojis.map { emoji ->
                EmojiEntry(emoji = emoji, name = "", key = "", words = emptyList())
            }
        )

    private val FALLBACK_CATALOG: EmojiCatalog by lazy {
        val groups = listOf(
            fallbackGroup(
                "faces",
                "😀", "😃", "😄", "😁", "😆", "😅", "🤣", "😂",
                "🙂", "😉", "😊", "😇", "🥰", "😍", "🤩", "😘",
                "🤔", "🫡", "😐", "😏", "🙄", "😌", "😴", "🥳",
                "😎", "😮", "🥺", "😢", "😭", "😱", "😡", "💀"
            ),
            fallbackGroup(
                "people",
                "👋", "✋", "👌", "✌️", "🤞", "🤙", "👍", "👎",
                "✊", "👊", "👏", "🙌", "🫶", "🤝", "🙏", "💪",
                "👀", "🧠", "🗣️", "👤", "👥", "🏃", "🚴", "🧗"
            ),
            fallbackGroup(
                "nature",
                "🐶", "🐱", "🦊", "🐻", "🦉", "🐝", "🦋", "🐢",
                "🌲", "🌳", "🌿", "🍀", "🌻", "🌍", "🌙", "⭐",
                "✨", "⚡", "🔥", "🌈", "☀️", "☁️", "🌧️", "❄️"
            ),
            fallbackGroup(
                "food",
                "🍎", "🍌", "🍓", "🥑", "🍞", "🧀", "🍔", "🍕",
                "🌮", "🍜", "🍣", "🍩", "🎂", "🍫", "☕", "🍵",
                "🍺", "🍻", "🥂", "🍷", "🍾", "🥤", "🧋", "🍯"
            ),
            fallbackGroup(
                "travel",
                "🚗", "🚌", "🚲", "🚂", "✈️", "🚀", "⛵", "⚓",
                "🗺️", "🧭", "🏔️", "⛰️", "🏕️", "🏖️", "🏠", "🗼"
            ),
            fallbackGroup(
                "activity",
                "⚽", "🏀", "🎾", "🎯", "🎮", "🎲", "🎨", "🎬",
                "🎤", "🎧", "🎸", "🏆", "🥇", "🎉", "🎊", "🎈"
            ),
            fallbackGroup(
                "objects",
                "⌚", "📱", "💻", "📷", "📻", "🧭", "⏰", "📡",
                "🔋", "🪫", "🔌", "💡", "🔦", "🔧", "🛠️", "⚙️",
                "🔑", "🔒", "📦", "📝", "📍", "📅", "📊", "🗑️"
            ),
            fallbackGroup(
                "symbols",
                "❤️", "🧡", "💛", "💚", "💙", "💜", "🖤", "🤍",
                "💔", "❤️‍🔥", "💕", "⚠️", "⛔", "🚫", "🔄", "🎵",
                "✅", "❌", "❓", "❗", "💯", "🆗", "🆘", "🏁"
            )
        )
        val byEmoji = HashMap<String, EmojiEntry>()
        for (g in groups) {
            for (item in g.items) {
                byEmoji[item.emoji] = item
            }
        }
        EmojiCatalog(groups = groups, byEmoji = byEmoji)
    }
}

private data class EmojiTabSpec(
    val id: String,
    val labelKey: String,
    val icon: ImageVector
)

private data class EmojiMoodSpec(
    val id: String,
    val labelKey: String,
    val icon: ImageVector,
    val items: List<String>
)

private data class EmojiSectionDisplay(
    val id: String,
    val title: String?,
    val emojis: List<String>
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

private val SECTION_LABEL_KEYS: Map<String, String> = mapOf(
    "recent" to "chats.react.groupRecent",
    "radio" to "chats.react.groupRadio",
    "faces" to "chats.react.groupFaces",
    "people" to "chats.react.groupPeople",
    "nature" to "chats.react.groupNature",
    "food" to "chats.react.groupFood",
    "travel" to "chats.react.groupTravel",
    "activity" to "chats.react.groupActivity",
    "objects" to "chats.react.groupObjects",
    "symbols" to "chats.react.groupSymbols"
)

private val EMOJI_TABS: List<EmojiTabSpec> = listOf(
    EmojiTabSpec("top", "chats.react.groupTop", OmmeshIcons.Clock),
    EmojiTabSpec("radio", "chats.react.groupRadio", OmmeshIcons.Radio),
    EmojiTabSpec("faces", "chats.react.groupFaces", OmmeshIcons.Smile),
    EmojiTabSpec("people", "chats.react.groupPeople", OmmeshIcons.Person),
    EmojiTabSpec("nature", "chats.react.groupNature", OmmeshIcons.Leaf),
    EmojiTabSpec("food", "chats.react.groupFood", OmmeshIcons.Cup),
    EmojiTabSpec("travel", "chats.react.groupTravel", OmmeshIcons.Car),
    EmojiTabSpec("activity", "chats.react.groupActivity", OmmeshIcons.Ball),
    EmojiTabSpec("objects", "chats.react.groupObjects", OmmeshIcons.Bulb),
    EmojiTabSpec("symbols", "chats.react.groupSymbols", OmmeshIcons.Heart)
)

private val EMOJI_MOODS: List<EmojiMoodSpec> = listOf(
    EmojiMoodSpec(
        id = "love",
        labelKey = "chats.react.moodLove",
        icon = OmmeshIcons.Heart,
        items = listOf("❤️", "🥰", "😍", "😘", "💕", "💖", "💘", "💞", "🫶", "❤️‍🔥", "💗", "💓", "🧡", "💛", "💚", "💙", "💜", "🤍")
    ),
    EmojiMoodSpec(
        id = "yes",
        labelKey = "chats.react.moodYes",
        icon = OmmeshIcons.ThumbUp,
        items = listOf("👍", "👌", "✅", "💯", "🙌", "👏", "🤝", "🫡", "✔️", "🆗", "🤙", "💪", "☑️", "🎯")
    ),
    EmojiMoodSpec(
        id = "no",
        labelKey = "chats.react.moodNo",
        icon = OmmeshIcons.ThumbDown,
        items = listOf("👎", "❌", "🙅", "🛑", "⛔", "🚫", "😒", "🙄", "🤨", "😑", "🤦", "❎")
    ),
    EmojiMoodSpec(
        id = "party",
        labelKey = "chats.react.moodParty",
        icon = OmmeshIcons.Party,
        items = listOf("🎉", "🥳", "🎊", "🎈", "🍾", "🥂", "🎁", "🎂", "🏆", "🎆", "🎇", "✨", "🪩", "🍻")
    ),
    EmojiMoodSpec(
        id = "joy",
        labelKey = "chats.react.moodJoy",
        icon = OmmeshIcons.Smile,
        items = listOf("😀", "😃", "😄", "😁", "😆", "😅", "🤣", "😂", "🙂", "😊", "😇", "🤩", "😎", "🥳", "😺", "😸", "😹")
    ),
    EmojiMoodSpec(
        id = "sad",
        labelKey = "chats.react.moodSad",
        icon = OmmeshIcons.Sad,
        items = listOf("😢", "😭", "😞", "😔", "😟", "🙁", "🥺", "🥹", "😥", "😓", "😩", "😫", "💔", "😿")
    )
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
 * `apps/web/src/components/EmojiPicker.tsx` and `apps/web/src/lib/emojiData.ts`.
 * Loads all 8 localized Unicode groups (~1,580 entries) asynchronously from Android assets
 * and renders each 8-emoji row in a single hardware-accelerated Canvas for 120fps scrolling.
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
    val lang = LocalOmmeshLang.current
    val locale = remember(lang) {
        if (lang == OmmeshI18n.LANG_RU) Locale.forLanguageTag("ru") else Locale.US
    }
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
    var selectedMood by remember { mutableStateOf<EmojiMoodSpec?>(null) }
    var recentList by remember { mutableStateOf(ReactionStore.recent(context)) }
    var activeTabId by remember { mutableStateOf("top") }
    var catalog by remember { mutableStateOf(EmojiCatalogStore.cached(lang)) }

    LaunchedEffect(context, lang) {
        val hit = EmojiCatalogStore.cached(lang)
        if (hit != null) {
            catalog = hit
        } else {
            catalog = EmojiCatalogStore.load(context, lang)
        }
    }

    val sections = remember(recentList, catalog, lang) {
        buildList {
            add(EmojiSectionDisplay("top", null, TOP_REACTIONS))
            if (recentList.isNotEmpty()) {
                val recentTitle = OmmeshI18n.t("chats.react.groupRecent", lang = lang).uppercase(locale)
                add(EmojiSectionDisplay("recent", recentTitle, recentList))
            }
            val radioTitle = OmmeshI18n.t("chats.react.groupRadio", lang = lang).uppercase(locale)
            add(EmojiSectionDisplay("radio", radioTitle, RADIO_REACTIONS))
            catalog?.groups?.forEach { group ->
                if (group.items.isNotEmpty()) {
                    val labelKey = SECTION_LABEL_KEYS[group.id]
                    val title = labelKey?.let { OmmeshI18n.t(it, lang = lang).uppercase(locale) }
                    add(EmojiSectionDisplay(group.id, title, group.items.map { it.emoji }))
                }
            }
        }
    }

    val searching = query.trim().isNotEmpty()
    val filteredEmojis: List<String>? = remember(query, searching, selectedMood, catalog) {
        when {
            searching -> catalog?.let { EmojiCatalogStore.search(it, query).map { entry -> entry.emoji } } ?: emptyList()
            selectedMood != null -> selectedMood!!.items
            else -> null
        }
    }

    val rows: List<PickerListRow> = remember(sections, filteredEmojis, searching, selectedMood, catalog, lang) {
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
                val heading = if (searching) {
                    OmmeshI18n.t("chats.react.found", "count" to filteredEmojis.size, lang = lang).uppercase(locale)
                } else {
                    OmmeshI18n.t(selectedMood!!.labelKey, lang = lang).uppercase(locale)
                }
                add(PickerListRow.Header("found", heading))
                filteredEmojis.chunked(8).forEachIndexed { idx, chunk ->
                    add(PickerListRow.EmojiRow("found", idx, chunk))
                }
            } else if (catalog != null || !searching) {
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

    val tabShape = c.shape(18.dp)
    val moodShape = c.shape(15.dp)
    val clearShape = c.shape(13.dp)
    val searchShape = c.shape(20.dp)
    val handleShape = c.shape(2.dp)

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
                        .clip(handleShape)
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
                    EMOJI_TABS.forEach { tab ->
                        val on = filteredEmojis == null && activeTabId == tab.id
                        val tabLabel = i18n(tab.labelKey)
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(tabShape)
                                .background(if (on) c.selected else Color.Transparent)
                                .clickable {
                                    hideKeyboard()
                                    if (filteredEmojis != null) {
                                        query = ""
                                        selectedMood = null
                                    }
                                    activeTabId = tab.id
                                    onExpandFull()
                                    val targetIdx = if (tab.id == "top") 0 else (sectionIndexMap[tab.id] ?: 0)
                                    scope.launch {
                                        if (abs(targetIdx - listState.firstVisibleItemIndex) > 16) {
                                            listState.scrollToItem(targetIdx)
                                        } else {
                                            listState.animateScrollToItem(targetIdx)
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            OmmeshIcon(
                                imageVector = tab.icon,
                                tint = if (on) c.text else c.textMuted,
                                size = 19.dp,
                                contentDescription = tabLabel
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(tabShape)
                        .clickable(onClick = onFold),
                    contentAlignment = Alignment.Center
                ) {
                    OmmeshIcon(
                        imageVector = OmmeshIcons.ChevronUp,
                        tint = c.textMuted,
                        size = 19.dp,
                        contentDescription = i18n("chats.react.less")
                    )
                }
            }
            HorizontalDivider(color = c.border, thickness = 1.dp)
        }

        // Scrollable `.emoji-scroll` body: pinned to Top + fixed height + clipToBounds = 0 relayouts & clean header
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
                                    .clip(searchShape)
                                    .background(c.hover)
                                    .padding(start = 12.dp, end = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OmmeshIcon(
                                    imageVector = OmmeshIcons.Search,
                                    tint = c.textMuted,
                                    size = 17.dp,
                                    contentDescription = i18n("chats.react.find")
                                )
                                Box(
                                    modifier = Modifier.weight(1f),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (query.isEmpty()) {
                                        Text(
                                            text = i18n("chats.react.search"),
                                            color = c.textMuted,
                                            fontSize = 14.sp
                                        )
                                    }
                                    BasicTextField(
                                        value = query,
                                        onValueChange = {
                                            query = it
                                            selectedMood = null
                                            if (it.isNotEmpty()) onExpandFull()
                                        },
                                        singleLine = true,
                                        textStyle = LocalTextStyle.current.copy(color = c.text, fontSize = 14.sp),
                                        cursorBrush = SolidColor(c.accent),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                        keyboardActions = KeyboardActions(
                                            onSearch = {
                                                val firstHit = filteredEmojis?.firstOrNull()
                                                if (firstHit != null) {
                                                    hideKeyboard()
                                                    ReactionStore.note(context, firstHit)
                                                    recentList = ReactionStore.recent(context)
                                                    onPick(firstHit)
                                                }
                                            }
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                if (!searching) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(1.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        EMOJI_MOODS.forEach { mood ->
                                            val isOn = selectedMood?.id == mood.id
                                            val moodLabel = i18n(mood.labelKey)
                                            Box(
                                                modifier = Modifier
                                                    .size(30.dp)
                                                    .clip(moodShape)
                                                    .background(if (isOn) c.accentSubtle else Color.Transparent)
                                                    .clickable {
                                                        selectedMood = if (isOn) null else mood
                                                    },
                                                contentAlignment = Alignment.Center
                                            ) {
                                                OmmeshIcon(
                                                    imageVector = mood.icon,
                                                    tint = if (isOn) c.accent else c.textMuted,
                                                    size = 18.dp,
                                                    contentDescription = moodLabel
                                                )
                                            }
                                        }
                                    }
                                }
                                if (searching || selectedMood != null) {
                                    Box(
                                        modifier = Modifier
                                            .size(26.dp)
                                            .clip(clearShape)
                                            .background(c.borderStrong)
                                            .clickable {
                                                query = ""
                                                selectedMood = null
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        OmmeshIcon(
                                            imageVector = OmmeshIcons.Close,
                                            tint = c.text,
                                            size = 13.dp,
                                            contentDescription = i18n("common.clear")
                                        )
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
                                            .clip(clearShape)
                                            .clickable {
                                                ReactionStore.clearRecent(context)
                                                recentList = emptyList()
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        OmmeshIcon(
                                            imageVector = OmmeshIcons.Close,
                                            tint = c.textMuted,
                                            size = 14.dp,
                                            contentDescription = i18n("chats.react.clearRecent")
                                        )
                                    }
                                }
                            }
                        }

                        is PickerListRow.EmojiRow -> {
                            // Single hardware-accelerated Canvas per row (1 Compose node instead of 40) = 120fps scroll
                            val cornerRadiusDp = c.radius(12.dp)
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
                                                    recentList = ReactionStore.recent(context)
                                                    onPick(picked)
                                                }
                                            }
                                        }
                                    }
                            ) {
                                val cellW = size.width / 8f
                                val cy = size.height / 2f + emojiBaselineOffset
                                val cornerPx = cornerRadiusDp.toPx()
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
                                text = i18n("chats.react.nothing"),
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
