package com.ethran.notable.diagram

import android.graphics.Rect
import com.ethran.notable.data.db.Image
import com.ethran.notable.editor.SelectionController
import com.ethran.notable.editor.state.PlacementMode
import kotlin.math.min

/** Between a sketch and its diagram, in page pixels. */
private const val GAP = 40

/**
 * Where a diagram of [width] by [height] goes: right of the [sketch] if [view], the part of the page on the screen, has
 * room there, or else below it. One wider than [view] is made smaller. All in page pixels.
 */
internal fun placeBeside(sketch: Rect, view: Rect, width: Int, height: Int): Rect {
    val scale = min(1f, view.width().toFloat() / width)
    val w = (width * scale).toInt()
    val h = (height * scale).toInt()
    val fitsRight = sketch.right + GAP + w <= view.right
    val left = if (fitsRight) sketch.right + GAP else sketch.left.coerceIn(view.left, view.right - w)
    val top = if (fitsRight) sketch.top else sketch.bottom + GAP
    return Rect(left, top, left + w, top + h)
}

/** Where the open selection's diagram goes, or null if nothing is selected any more. */
internal fun SelectionController.placeForDiagram(diagram: Diagram): Rect? {
    val sketch = state.selection?.movedBounds ?: return null
    val view = page.viewport.value.toPage(Rect(0, 0, page.viewWidth, page.viewHeight))
    return placeBeside(sketch, view, diagram.picture.width, diagram.picture.height)
}

/**
 * Puts the sketch down where it is, unchanged, and [image] beside it, still selected: like a pasted image it can be moved
 * first, and is on the page, as one undo step, once it is put down.
 */
internal fun SelectionController.openBesideSketch(image: Image) {
    if (page.currentPageId != image.pageId) return
    drop()
    select(images = listOf(image), strokes = emptyList(), mode = PlacementMode.Paste)
}
