package com.ethran.notable.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeScrollSpeedTest {

    private fun speedAt(fingerY: Float) = edgeScrollSpeed(fingerY, viewHeight = 1000, edgeZone = 100f)

    @Test
    fun fingerAwayFromTheEdges_doesNotScroll() {
        for (y in listOf(100f, 500f, 900f)) assertEquals("at $y", 0f, speedAt(y))
    }

    @Test
    fun fingerNearAnEdge_scrollsTowardsIt_fasterTheNearer() {
        assertTrue("down at the bottom", speedAt(950f) > 0f)
        assertTrue("faster at the edge", speedAt(1000f) > speedAt(950f))
        assertEquals("up at the top", -speedAt(950f), speedAt(50f), 0.001f)
        assertEquals("no faster past the edge", speedAt(1000f), speedAt(1500f))
    }
}
