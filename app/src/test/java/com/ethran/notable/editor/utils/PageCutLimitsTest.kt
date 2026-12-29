package com.ethran.notable.editor.utils

import androidx.compose.ui.geometry.Offset
import com.ethran.notable.data.model.SimplePointF
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a page cut moves, and how far. */
class PageCutLimitsTest {

    // Slants down to the right, and wavers back a little on the way, as a hand-drawn line does.
    private val cutLine = listOf(
        SimplePointF(0f, 100f), SimplePointF(210f, 150f), SimplePointF(190f, 152f), SimplePointF(400f, 200f),
    )

    private fun item(left: Float, top: Float, right: Float = left + 40f, bottom: Float = top + 20f) =
        CutItem(left, top, right, bottom)

    @Test
    fun itemsAreParted_byTheHeightOfTheLineAtTheirMiddle() {
        assertTrue("under the high end", isBelowCut(item(0f, 130f), cutLine))
        assertFalse("over the low end", isBelowCut(item(360f, 130f), cutLine))
        assertTrue("past the end of the line", isBelowCut(item(900f, 195f), cutLine))
        // The tail of a letter above the line crosses it.
        assertFalse(isBelowCut(item(0f, 60f, bottom = 120f), cutLine))
    }

    @Test
    fun dragUp_stopsAtWhatIsAboveInTheSameColumns() {
        val staying = listOf(item(0f, 80f), item(300f, 250f))
        assertEquals(Offset(0f, -100f), pageCutOffset(Offset(0f, -500f), listOf(item(0f, 200f)), staying))
        assertEquals("short of it", Offset(0f, -30f), pageCutOffset(Offset(5f, -30f), listOf(item(0f, 200f)), staying))
        // Nothing above: up to the top of the page.
        assertEquals(Offset(0f, -200f), pageCutOffset(Offset(0f, -500f), listOf(item(150f, 200f)), staying))
        // The lowest room of all that moves counts.
        val both = listOf(item(0f, 200f), item(300f, 300f))
        assertEquals(Offset(0f, -30f), pageCutOffset(Offset(0f, -500f), both, staying))
    }

    @Test
    fun dragUp_overContentThatOverlapsAlready_movesNothing() {
        assertEquals(Offset.Zero, pageCutOffset(Offset(0f, -50f), listOf(item(0f, 95f)), listOf(item(0f, 80f))))
    }

    @Test
    fun drag_isSidewaysOnlyIfClearlySo() {
        val moving = listOf(item(60f, 200f))
        assertEquals("down", Offset(0f, 50f), pageCutOffset(Offset(80f, 50f), moving, emptyList()))
        assertEquals("right", Offset(80f, 0f), pageCutOffset(Offset(80f, 30f), moving, emptyList()))
        assertEquals("left, to the edge", Offset(-60f, 0f), pageCutOffset(Offset(-300f, 30f), moving, emptyList()))
    }
}
