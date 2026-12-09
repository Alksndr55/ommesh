package dev.cm4ker.meshnet.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import dev.cm4ker.meshnet.app.ui.components.markedThumb
import dev.cm4ker.meshnet.app.ui.components.sliderThumbRange
import org.junit.Assert.*
import org.junit.Test

class MarkedThumbSemanticsTest {
    @Test fun eachHandleExposesItsLabelValueAndConstrainedAction() {
        val values = listOf(0.25f, 0.75f)
        for (idx in values.indices) {
            val c = SemanticsConfiguration()
            val bounds = sliderThumbRange(values, idx)
            var changed = -1f
            c.markedThumb("handle $idx", "distance $idx", values[idx], bounds, true) { changed = it; true }
            assertEquals(listOf("handle $idx"), c[SemanticsProperties.ContentDescription])
            assertEquals("distance $idx", c[SemanticsProperties.StateDescription])
            assertEquals(values[idx], c[SemanticsProperties.ProgressBarRangeInfo].current)
            val action = c[SemanticsActions.SetProgress].action!!
            assertFalse(action(Float.NaN))
            assertTrue(action(if (idx == 0) 1f else 0f))
            assertEquals(if (idx == 0) 0.73f else 0.27f, changed, 0.0001f)
        }
    }
    @Test fun disabledHandleHasNoSetProgressAction() {
        val c = SemanticsConfiguration()
        c.markedThumb("Signal", null, 0.25f, sliderThumbRange(listOf(0.25f), 0), false) { error("disabled") }
        assertTrue(SemanticsProperties.Disabled in c)
        assertFalse(SemanticsActions.SetProgress in c)
    }
}
