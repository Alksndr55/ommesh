package dev.cm4ker.meshnet.app.session

import dev.cm4ker.meshnet.app.model.ChannelRecord
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BackupSettingsTest {
    private val secret = "ab".repeat(16)
    private val channels = JSONArray().put(JSONObject().put("slot", 2).put("secret", secret))
    private val settings = JSONObject().put("theme", "olive").put("chatLevel:ch:2", "off")
        .put("pin:abcdef123456/ch:2", JSONObject().put("at", 7))
    @Test fun channelSettingsFollowConfirmedSecretsNotRequestedSlots() {
        val confirmed = mapBackupSettings(settings, channels, listOf(ChannelRecord(4, "Moved", secret)), true)
        assertFalse(confirmed.skippedScoped)
        assertEquals("off", confirmed.values.getString("chatLevel:ch:4"))
        assertTrue(confirmed.values.has("pin:abcdef123456/ch:4"))
        assertFalse(confirmed.values.has("chatLevel:ch:2"))
        for (observed in listOf(emptyList(), listOf(ChannelRecord(2, "Other", "cd".repeat(16))),
                listOf(ChannelRecord(4, "One", secret), ChannelRecord(5, "Two", secret)))) {
            val partial = mapBackupSettings(settings, channels, observed, true)
            assertTrue(partial.skippedScoped)
            assertEquals(1, partial.values.length())
        }
    }
    @Test fun differentIdentityOnlyReceivesGlobalPreferences() {
        val got = mapBackupSettings(settings, channels, listOf(ChannelRecord(2, "Same", secret)), false)
        assertTrue(got.skippedScoped)
        assertEquals(1, got.values.length())
        assertEquals("olive", got.values.getString("theme"))
    }
}
