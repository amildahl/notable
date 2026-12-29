package com.ethran.notable.editor.utils

import com.ethran.notable.data.db.Stroke
import com.ethran.notable.data.db.StrokePoint
import com.ethran.notable.data.db.toStrokePoints
import org.junit.Assert.assertEquals
import org.junit.Test

class StrokeTurnTest {

    /** From (10, 20) to (40, 30), with the pen leaning right and a little up. */
    private val stroke = Stroke(
        size = 5f, pen = Pen.FOUNTAIN, maxPressure = 1, top = 20f, bottom = 30f, left = 10f, right = 40f, pageId = "p",
        points = listOf(
            StrokePoint(10f, 20f, 0.2f, tiltX = 50, tiltY = -5, dt = 0.toUShort()),
            StrokePoint(40f, 30f, 0.8f, tiltX = 60, tiltY = -7, dt = 9.toUShort()),
        ).toStrokePoints(),
    )

    private fun turned(turn: StrokeTurn) = turnStroke(stroke, turn, aroundX = 20f, aroundY = 20f)

    private fun check(turn: StrokeTurn, first: Pair<Float, Float>, last: Pair<Float, Float>, tilt: Pair<Int, Int>) {
        val result = turned(turn)
        assertEquals("first", first, result.points.first().run { x to y })
        assertEquals("last", last, result.points.last().run { x to y })
        assertEquals("tilt", tilt, result.points.first().run { tiltX to tiltY })
        assertEquals("pressure", 0.8f, result.points.last().pressure)
        assertEquals("left", minOf(first.first, last.first), result.left)
        assertEquals("right", maxOf(first.first, last.first), result.right)
        assertEquals("top", minOf(first.second, last.second), result.top)
        assertEquals("bottom", maxOf(first.second, last.second), result.bottom)
    }

    @Test
    fun `clockwise, what was right is below`() = check(StrokeTurn.CLOCKWISE, 20f to 10f, 10f to 40f, 5 to 50)

    @Test
    fun `left to right`() = check(StrokeTurn.LEFT_TO_RIGHT, 30f to 20f, 0f to 30f, -50 to -5)

    @Test
    fun `top to bottom`() = check(StrokeTurn.TOP_TO_BOTTOM, 10f to 20f, 40f to 10f, 50 to 5)

    @Test
    fun `a stroke without tilt stays without`() {
        val bare = stroke.copy(points = listOf(StrokePoint(10f, 20f), StrokePoint(40f, 30f)).toStrokePoints())
        assertEquals(null, turnStroke(bare, StrokeTurn.CLOCKWISE, 0f, 0f).points.first().tiltX)
    }
}
