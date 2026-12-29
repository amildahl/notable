package com.ethran.notable.recognition

import com.ethran.notable.data.db.Stroke
import com.ethran.notable.data.db.StrokePoint
import com.ethran.notable.data.db.toStrokePoints
import com.ethran.notable.editor.utils.Pen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ported in part from LineSegmentationTest in github.com/ivanlee1999/notable by Yifan Li (GPL-3.0). */
class InkChunksTest {
    private val viewHeight = 1872f

    private fun word(top: Float, height: Float = 40f, left: Float = 0f, width: Float = 90f) = Stroke(
        size = 3f, pen = Pen.BALLPEN, pageId = "page",
        top = top, bottom = top + height, left = left, right = left + width,
        points = listOf(StrokePoint(left, top), StrokePoint(left + width, top + height)).toStrokePoints(),
    )

    @Test
    fun `a tall page is cut between lines, into chunks that fit`() {
        // Each line has a word that hangs lower, as with a g.
        val lines = (0 until 30).map { row ->
            (0 until 4).map { word(top = 5000f + row * 150f, height = if (it == 2) 70f else 40f, left = it * 100f) }
        }

        val chunks = InkChunks.of(lines.flatten().shuffled(), viewHeight)

        assertTrue("${chunks.size} chunks", chunks.size > 1)
        assertTrue(chunks.all { it.height <= viewHeight })
        assertEquals("from the top down", chunks.map { it.top }.sorted(), chunks.map { it.top })
        assertEquals("each word once", lines.flatten().map { it.id }.sorted(), chunks.flatMap { it.strokes }.map { it.id }.sorted())
        for (line in lines) assertEquals("a cut line", 1, chunks.count { chunk -> line.any { it in chunk.strokes } })
    }

    @Test
    fun `a stroke taller than the view does not take the text around it along`() {
        val bracket = word(top = 500f, height = 3000f)
        val chunks = InkChunks.of(listOf(word(0f), bracket, word(4000f)), viewHeight)
        assertEquals(listOf(1, 1, 1), chunks.map { it.strokes.size })
        assertEquals(3000f, chunks[1].height, 0f)
    }
}
