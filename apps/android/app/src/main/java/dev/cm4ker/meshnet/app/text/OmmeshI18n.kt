package dev.cm4ker.meshnet.app.text

import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs

/** Active resolved language code (`"ru"` or `"en"`) propagated reactively through Compose. */
val LocalOmmeshLang = compositionLocalOf { OmmeshI18n.currentLang }

/**
 * Canonical Web-synced i18n runtime backed directly by `apps/web/src/i18n/{en,ru}/{area}.json`
 * bundled at build time into `/i18n/en.json` and `/i18n/ru.json`.
 *
 * Mirrors `apps/web/src/i18n/index.ts`:
 * - Preferences: `"system"` (default at runtime), `"en"`, `"ru"`.
 * - Key format: `"<area>.<key>"` (e.g. `"mesh.profile.signIn"`, `"node.readings.sensors"`).
 * - Plural objects (`one`, `few`, `many`, `other`) selected via CLDR Russian/English rules.
 * - Placeholder substitution: `{name}` replaced from [params].
 */
object OmmeshI18n {
    const val PREF_KEY = "language"
    const val PREF_SYSTEM = "system"
    const val LANG_EN = "en"
    const val LANG_RU = "ru"

    // Default to "ru" before `init(prefs)` so standalone JVM tests keep Russian expectations unless overridden.
    private val _preference = MutableStateFlow(LANG_RU)
    val preferenceFlow: StateFlow<String> = _preference.asStateFlow()

    private val _activeLang = MutableStateFlow(LANG_RU)
    val activeLangFlow: StateFlow<String> = _activeLang.asStateFlow()

    val currentPreference: String get() = _preference.value
    val currentLang: String get() = _activeLang.value
    val isRu: Boolean get() = currentLang == LANG_RU
    val isEn: Boolean get() = currentLang == LANG_EN

    val currentLocale: Locale
        get() = if (isRu) Locale.forLanguageTag("ru") else Locale.US

    private val bundles = HashMap<String, JSONObject>()

    private fun loadBundle(lang: String): JSONObject {
        synchronized(bundles) {
            bundles[lang]?.let { return it }
            val parsed = runCatching {
                val stream = OmmeshI18n::class.java.getResourceAsStream("/i18n/$lang.json")
                if (stream != null) {
                    JSONObject(stream.bufferedReader(Charsets.UTF_8).use { it.readText() })
                } else {
                    JSONObject()
                }
            }.getOrElse { JSONObject() }
            bundles[lang] = parsed
            return parsed
        }
    }

    fun systemLanguage(locale: Locale = Locale.getDefault()): String {
        val sys = locale.language.lowercase(Locale.US)
        return if (sys == LANG_RU) LANG_RU else LANG_EN
    }

    /** Activity handles locale changes itself; never override a language the user pinned. */
    fun onSystemLocaleChanged(locale: Locale) {
        if (currentPreference == PREF_SYSTEM) _activeLang.value = systemLanguage(locale)
    }

    fun resolve(preference: String): String = when (preference.trim().lowercase(Locale.US)) {
        LANG_EN -> LANG_EN
        LANG_RU -> LANG_RU
        else -> systemLanguage()
    }

    fun init(prefs: SharedPreferences) {
        val saved = prefs.getString(PREF_KEY, PREF_SYSTEM) ?: PREF_SYSTEM
        val normalized = when (saved.trim().lowercase(Locale.US)) {
            LANG_EN -> LANG_EN
            LANG_RU -> LANG_RU
            else -> PREF_SYSTEM
        }
        _preference.value = normalized
        _activeLang.value = resolve(normalized)
    }

    fun setPreference(prefs: SharedPreferences, preference: String) {
        val normalized = when (preference.trim().lowercase(Locale.US)) {
            LANG_EN -> LANG_EN
            LANG_RU -> LANG_RU
            else -> PREF_SYSTEM
        }
        prefs.edit().putString(PREF_KEY, normalized).apply()
        _preference.value = normalized
        _activeLang.value = resolve(normalized)
    }

    /** Direct language override for debug parity routes and JVM unit tests. */
    fun setLanguageOverride(lang: String) {
        val code = if (lang.trim().lowercase(Locale.US) == LANG_EN) LANG_EN else LANG_RU
        _preference.value = code
        _activeLang.value = code
    }

    /** Language name in its own language (`"English"`, `"Русский"`), matching Web `languageName`. */
    fun languageName(code: String): String = when (code.lowercase(Locale.US)) {
        LANG_RU -> "Русский"
        else -> "English"
    }

    /** Display value for the Appearance › Language row. */
    fun preferenceDisplayLabel(pref: String = currentPreference, lang: String = currentLang): String =
        if (pref == PREF_SYSTEM) {
            t("common.systemLanguage", "language" to languageName(if (currentPreference == PREF_SYSTEM) currentLang else systemLanguage()), lang = lang)
        } else {
            languageName(pref)
        }

    fun pluralCategory(count: Int, lang: String = currentLang): String {
        val n = abs(count)
        return if (lang == LANG_RU) {
            val mod100 = n % 100
            val mod10 = n % 10
            when {
                mod100 in 11..19 -> "many"
                mod10 == 1 -> "one"
                mod10 in 2..4 -> "few"
                else -> "many"
            }
        } else {
            if (n == 1) "one" else "other"
        }
    }

    /**
     * Resolves a Web i18n key (`"<area>.<key>"`) with optional plural `count` and `{placeholder}` params.
     * Falls back to English when a key is absent from the active language bundle.
     */
    fun t(
        key: String,
        vararg params: Pair<String, Any?>,
        count: Int? = null,
        lang: String = currentLang
    ): String {
        val raw = lookupRaw(key, lang) ?: lookupRaw(key, LANG_EN) ?: return key
        val template = when (raw) {
            is String -> raw
            is JSONObject -> {
                val c = count ?: (params.firstOrNull { it.first == "count" }?.second as? Number)?.toInt() ?: 0
                val cat = pluralCategory(c, lang)
                raw.optString(cat).ifEmpty { raw.optString("other", key) }
            }
            else -> raw.toString()
        }
        var result = template
        if (count != null) {
            result = result.replace("{count}", count.toString())
        }
        for ((k, v) in params) {
            result = result.replace("{$k}", v?.toString().orEmpty())
        }
        return result
    }

    private fun lookupRaw(key: String, lang: String): Any? {
        val b = loadBundle(lang)
        return if (b.has(key) && !b.isNull(key)) b.get(key) else null
    }

    fun tr(ru: String, en: String, lang: String = currentLang): String =
        if (lang == LANG_RU) ru else en
}

/** Reactive Compose lookup against the canonical Web i18n JSON bundles (`apps/web/src/i18n/{en,ru}/{area}.json`). */
@Composable
fun i18n(
    key: String,
    vararg params: Pair<String, Any?>,
    count: Int? = null
): String {
    val lang = LocalOmmeshLang.current
    return OmmeshI18n.t(key, *params, count = count, lang = lang)
}

/** Reactive Compose inline bilingual helper (`ru` when Russian active, `en` when English active). */
@Composable
fun tr(ru: String, en: String): String {
    val lang = LocalOmmeshLang.current
    return if (lang == OmmeshI18n.LANG_RU) ru else en
}
