package dev.cm4ker.meshnet.app.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupRestoreTargetTest {
    private val a = "a".repeat(64)
    // Deliberately shares its display prefix. The gate must compare the complete public key.
    private val b = a.dropLast(1) + "b"

    @Test
    fun requiresAnObservedLiveKeyAndTheMatchingSessionAndDatabase() {
        assertFalse(RadioDbStore.matchesRestoreTarget(a, null, a, a, false))
        assertFalse(RadioDbStore.matchesRestoreTarget(a, b, a, a, false))
        assertFalse(RadioDbStore.matchesRestoreTarget(a, a, b, a, false))
        assertFalse(RadioDbStore.matchesRestoreTarget(a, a, a, b, false))
        assertTrue(RadioDbStore.matchesRestoreTarget(a, a.uppercase(), a, a, false))
    }

    @Test
    fun demoAndRealProfilesCannotBeSubstituted() {
        assertTrue(RadioDbStore.matchesRestoreTarget(a, a, a, RadioDbStore.DEMO_KEY, true))
        assertFalse(RadioDbStore.matchesRestoreTarget(a, a, a, RadioDbStore.DEMO_KEY, false))
        assertFalse(RadioDbStore.matchesRestoreTarget(a, a, a, a, true))
        assertFalse(RadioDbStore.matchesRestoreTarget("default", "default", "default", "default", false))
    }
}
