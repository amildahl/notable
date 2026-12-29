package com.ethran.notable.recognition

import com.ethran.notable.data.db.Stroke

/** Strokes to recognize together. ([left], [top]) is their corner on the page, and [height] how far down they reach. */
class InkChunk(val strokes: List<Stroke>, val left: Float, val top: Float, val width: Float, val height: Float)

/**
 * Cuts a page's ink into chunks no taller than the view a recognizer reads, as a page can be much taller than that.
 *
 * Cuts are made only at blank gaps between lines of writing: half a line of text is recognized as garbage, with no sign
 * that it happened. Ported from LineSegmentation in github.com/ivanlee1999/notable by Yifan Li (GPL-3.0).
 */
object InkChunks {
    /** A gap has to be this many times the median height of a stroke to be one between lines, not one within a line. */
    private const val GAP_RATIO = 1.5f

    /** And at least this, in page pixels: less is the space between the parts of a letter. */
    private const val MIN_GAP = 40f

    /** A stroke taller than [viewHeight] can't be made to fit, and is a chunk of its own. */
    fun of(strokes: List<Stroke>, viewHeight: Float): List<InkChunk> {
        val chunks = mutableListOf<InkChunk>()
        var current = emptyList<Stroke>()
        for (line in lines(strokes)) {
            val both = current + line
            if (current.isNotEmpty() && both.maxOf { it.bottom } - both.minOf { it.top } > viewHeight) {
                chunks += chunk(current)
                current = line
            } else {
                current = both
            }
        }
        if (current.isNotEmpty()) chunks += chunk(current)
        return chunks
    }

    private fun chunk(strokes: List<Stroke>): InkChunk {
        val left = strokes.minOf { it.left }
        val top = strokes.minOf { it.top }
        return InkChunk(
            strokes, left, top, width = strokes.maxOf { it.right } - left, height = strokes.maxOf { it.bottom } - top
        )
    }

    /** The strokes grouped by the blank gaps between them, from top to bottom: mostly one line of text each. */
    private fun lines(strokes: List<Stroke>): List<List<Stroke>> {
        if (strokes.isEmpty()) return emptyList()
        val medianHeight = strokes.map { it.bottom - it.top }.sorted()[strokes.size / 2]
        val gap = maxOf(MIN_GAP, GAP_RATIO * medianHeight)

        val lines = mutableListOf<MutableList<Stroke>>()
        var bottom = 0f
        for (stroke in strokes.sortedBy { it.top }) {
            if (lines.isEmpty() || stroke.top - bottom > gap) {
                lines += mutableListOf(stroke)
                bottom = stroke.bottom
            } else {
                lines.last() += stroke
                bottom = maxOf(bottom, stroke.bottom)
            }
        }
        return lines
    }
}
