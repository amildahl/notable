package com.ethran.notable.editor.blocks

import android.graphics.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import com.ethran.notable.data.db.Stroke
import com.ethran.notable.editor.PageView
import com.ethran.notable.ui.convertDpToPixel

/** How far from a stroke a finger may be to hold it. */
private val FINGER_RADIUS = 10.dp

/** The strokes of the block whose ink is at [position] on the screen. Empty if there is none. */
fun blockAt(page: PageView, position: Offset): List<Stroke> {
    val radius = convertDpToPixel(FINGER_RADIUS, page.context)
    val finger = Rect(
        (position.x - radius).toInt(), (position.y - radius).toInt(),
        (position.x + radius).toInt(), (position.y + radius).toInt(),
    )
    val onPage = page.viewport.value.toPage(finger)
    val touched = page.pageDataManager.getStrokesInRectangle(onPage, page.currentPageId, byBounds = false).orEmpty()
    // The last one drawn lies on top.
    val block = touched.asReversed().firstNotNullOfOrNull { InkBlocks.blockOf(it.id) } ?: return emptyList()
    return page.strokes.filter { InkBlocks.blockOf(it.id) == block }
}
