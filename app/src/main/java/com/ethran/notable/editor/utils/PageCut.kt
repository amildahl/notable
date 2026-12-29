package com.ethran.notable.editor.utils

import android.graphics.Rect
import androidx.compose.ui.geometry.Offset
import com.ethran.notable.data.db.Image
import com.ethran.notable.data.db.Stroke
import com.ethran.notable.data.model.SimplePointF
import com.ethran.notable.editor.PageView
import com.ethran.notable.editor.drawing.inkBounds
import com.ethran.notable.editor.state.Operation
import com.ethran.notable.editor.state.SelectionState
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/** A drag over a page cut is sideways only if it goes this much further across than down or up. */
private const val SIDEWAYS_RATIO = 2f

/** The width, in page pixels, of the columns [upwardRoom] compares. */
private const val COLUMN_WIDTH = 8f

/** Where a stroke or an image is on the page. */
internal class CutItem(val left: Float, val top: Float, val right: Float, val bottom: Float)

private fun Stroke.asCutItem() = CutItem(left, top, right, bottom)

private fun Image.asCutItem() =
    CutItem(x.toFloat(), y.toFloat(), (x + width).toFloat(), (y + height).toFloat())

/** How high [cutLine] is at [x]. Past its ends it goes on level. */
internal fun cutHeightAt(cutLine: List<SimplePointF>, x: Float): Float {
    for (i in 1 until cutLine.size) {
        val from = cutLine[i - 1]
        val to = cutLine[i]
        if (x < minOf(from.x, to.x) || x > maxOf(from.x, to.x)) continue
        if (from.x == to.x) return from.y
        return from.y + (to.y - from.y) * (x - from.x) / (to.x - from.x)
    }
    return if (x < cutLine.first().x) cutLine.first().y else cutLine.last().y
}

/** Whether [item] is below [cutLine]: its middle is, so a letter's tail across the line stays with its letter. */
internal fun isBelowCut(item: CutItem, cutLine: List<SimplePointF>): Boolean =
    (item.top + item.bottom) / 2 > cutHeightAt(cutLine, (item.left + item.right) / 2)

/** [strokes] above and below [cutLine]. */
fun divideStrokesFromCut(strokes: List<Stroke>, cutLine: List<SimplePointF>): Pair<List<Stroke>, List<Stroke>> {
    val (below, above) = strokes.partition { isBelowCut(it.asCutItem(), cutLine) }
    return above to below
}

/** A finger's [drag] as a page cut follows it: up or down, unless it is clearly sideways. */
internal fun alongOneAxis(drag: Offset): Offset =
    if (abs(drag.x) > SIDEWAYS_RATIO * abs(drag.y)) Offset(drag.x, 0f) else Offset(0f, drag.y)

/**
 * How far [moving] can go up before a part of it reaches [staying] or the top of the page. Items one above the
 * other are compared by their bounds; items beside each other don't hold each other back.
 */
internal fun upwardRoom(moving: List<CutItem>, staying: List<CutItem>): Float {
    if (moving.isEmpty()) return 0f
    fun column(x: Float) = floor(x / COLUMN_WIDTH).toInt()
    val first = column(moving.minOf { it.left })
    val last = column(moving.maxOf { it.right })
    val floors = FloatArray(last - first + 1) // the top of the page, where nothing is above
    for (item in staying) {
        for (i in maxOf(column(item.left), first)..minOf(column(item.right), last))
            floors[i - first] = maxOf(floors[i - first], item.bottom)
    }
    val room = moving.minOf { item ->
        (column(item.left)..column(item.right)).minOf { item.top - floors[it - first] }
    }
    return room.coerceAtLeast(0f)
}

/**
 * [drag], in page pixels, as far as a page cut lets [moving] follow it, in whole pixels, as images are placed on
 * those: down and right freely, up to what is [staying] above, left to the page's edge.
 */
internal fun pageCutOffset(drag: Offset, moving: List<CutItem>, staying: List<CutItem>): Offset {
    val wanted = alongOneAxis(drag)
    val y = if (wanted.y < 0) maxOf(wanted.y, -floor(upwardRoom(moving, staying))) else wanted.y
    val x = if (wanted.x < 0) maxOf(wanted.x, -floor(moving.minOf { it.left }.coerceAtLeast(0f))) else wanted.x
    return Offset(x.roundToInt().toFloat(), y.roundToInt().toFloat())
}

/**
 * Moves the strokes and images below the open page cut by [drag] (page pixels, see [pageCutOffset]), and the cut
 * with them, so that the next drag goes on from there. Returns the operations that undo it, or null if nothing moved.
 */
fun moveBelowPageCut(page: PageView, state: SelectionState, drag: Offset): List<Operation>? {
    val cutLine = state.firstPageCut ?: return null
    // After a drag up the line may lie among the ink above it, so what was moved before is moved again.
    fun moves(id: String, item: CutItem) = state.movedByPageCut?.contains(id) ?: isBelowCut(item, cutLine)
    val (strokes, stayingStrokes) = page.strokes.partition { moves(it.id, it.asCutItem()) }
    val (images, stayingImages) = page.images.partition { moves(it.id, it.asCutItem()) }
    val moving = strokes.map { it.asCutItem() } + images.map { it.asCutItem() }
    if (moving.isEmpty()) return null
    val offset = pageCutOffset(drag, moving, stayingStrokes.map { it.asCutItem() } + stayingImages.map { it.asCutItem() })
    if (offset == Offset.Zero) return null

    val movedStrokes = strokes.map { offsetStroke(it, offset) }
    val movedImages = images.map { offsetImage(it, offset) }
    if (strokes.isNotEmpty()) page.updateStrokes(movedStrokes)
    if (images.isNotEmpty()) page.updateImages(movedImages)
    state.movePageCut(offset, movedIds = strokes.mapTo(HashSet()) { it.id }.apply { images.mapTo(this) { it.id } })

    val changed = Rect()
    if (strokes.isNotEmpty()) changed.union(inkBounds(strokes + movedStrokes))
    if (images.isNotEmpty()) changed.union(imageBoundsInt(images + movedImages))
    page.drawAreaPageCoordinates(changed)
    return listOfNotNull(
        Operation.UpdateStroke(strokes).takeIf { strokes.isNotEmpty() },
        Operation.UpdateImage(images).takeIf { images.isNotEmpty() },
    )
}
