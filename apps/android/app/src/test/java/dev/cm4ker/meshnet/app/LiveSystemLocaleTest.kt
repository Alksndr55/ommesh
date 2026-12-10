package dev.cm4ker.meshnet.app

import dev.cm4ker.meshnet.app.text.OmmeshI18n
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class LiveSystemLocaleTest {
    @Test fun followsSystemAndPreservesExplicitChoice() {
        val prefs = FakeSharedPreferences()
        val previous = OmmeshI18n.currentPreference
        try {
            OmmeshI18n.setPreference(prefs, OmmeshI18n.PREF_SYSTEM)
            OmmeshI18n.onSystemLocaleChanged(Locale.US)
            assertEquals("en", OmmeshI18n.currentLang)
            OmmeshI18n.onSystemLocaleChanged(Locale.forLanguageTag("ru-RU"))
            assertEquals("ru", OmmeshI18n.currentLang)
            OmmeshI18n.onSystemLocaleChanged(Locale.GERMAN)
            assertEquals("en", OmmeshI18n.currentLang)
            OmmeshI18n.setPreference(prefs, "en")
            OmmeshI18n.onSystemLocaleChanged(Locale.forLanguageTag("ru"))
            assertEquals("en", OmmeshI18n.currentLang)
            assertEquals("en", OmmeshI18n.currentPreference)
        } finally {
            OmmeshI18n.setPreference(prefs, previous)
        }
    }
}
