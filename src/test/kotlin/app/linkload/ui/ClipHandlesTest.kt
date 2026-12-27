package app.linkload.ui

import app.linkload.ui.components.handleLefts
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClipHandlesTest {
    @Test fun handlesSitOnTheCutPointsWhenThereIsRoom() = assertEquals(93f to 393f, handleLefts(100f, 400f, 600f, 14f, 2f))

    @Test fun handlesNeverOverlapOrLeaveTheTimeline() {
        for (start in 0..600 step 5) for (length in 0..40 step 2) {
            val (s, e) = handleLefts(start.toFloat(), (start + length).coerceAtMost(600).toFloat(), 600f, 14f, 2f)
            assertTrue(s >= 0f && e <= 586f && e - s >= 16f, "start=$start length=$length -> $s, $e")
        }
    }
}
