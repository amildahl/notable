package com.ethran.notable.editor

import android.os.SystemClock
import androidx.annotation.MainThread
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import com.ethran.notable.ui.convertDpToPixel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.time.Duration.Companion.milliseconds

/** How near the top or bottom of the view a finger scrolls the page. */
private val EDGE_ZONE = 72.dp

/** How far the finger goes towards an edge before the page scrolls that way: a drag may begin near one. */
private val TOWARDS_EDGE = 16.dp

/** The most the page scrolls in a second, in heights of the view: with the finger at the edge or past it. */
private const val MAX_VIEWS_PER_SECOND = 0.8f

/** The pause between two steps, which lets the screen show each one. */
private const val STEP_PAUSE_MS = 60L

/** The longest time one step makes up for, so a slow redraw isn't followed by a jump. */
private const val MAX_STEP_MS = 150L

/**
 * How fast the page scrolls with a dragging finger at [fingerY] in a view [viewHeight] high, in view heights per
 * second: positive down the page, 0 further than [edgeZone] from both edges, faster the nearer to one.
 */
internal fun edgeScrollSpeed(fingerY: Float, viewHeight: Int, edgeZone: Float): Float {
    val intoTop = (edgeZone - fingerY) / edgeZone
    val intoBottom = (fingerY - (viewHeight - edgeZone)) / edgeZone
    return MAX_VIEWS_PER_SECOND * (intoBottom.coerceIn(0f, 1f) - intoTop.coerceIn(0f, 1f))
}

/**
 * Scrolls the page while a selection is dragged near the top or bottom edge of the view, also while the finger rests
 * there. It stops at the ends of a sheet.
 *
 * @param scrollPage moves the page's content by some screen pixels, and returns how far it did move.
 * @param onScrolled called with that move in the same main-thread step, so the selection never leaves the finger.
 * @param showPage shows the page and the selection where they are now.
 */
@MainThread
class SelectionAutoScroll(
    private val scope: CoroutineScope,
    private val page: PageView,
    private val scrollPage: suspend (Offset) -> Offset,
    private val onScrolled: (Offset) -> Unit,
    private val showPage: suspend () -> Unit,
) {
    private var job: Job? = null
    private var speed = 0f
    private var startY = 0f

    /** A drag begins with the finger at [fingerY], in screen pixels. */
    fun start(fingerY: Float) {
        stop()
        startY = fingerY
    }

    /** The dragging finger is at [fingerY], in screen pixels. */
    fun onFingerAt(fingerY: Float) {
        speed = edgeScrollSpeed(fingerY, page.viewHeight, convertDpToPixel(EDGE_ZONE, page.context))
        val towardsEdge = (fingerY - startY) * sign(speed)
        if (speed == 0f || towardsEdge < convertDpToPixel(TOWARDS_EDGE, page.context)) stop()
        else if (job?.isActive != true) job = scope.launch(Dispatchers.Main) { scrollWhileAtEdge() }
    }

    /** No step begins after this. */
    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun scrollWhileAtEdge() {
        var lastStepAt = SystemClock.uptimeMillis()
        while (true) {
            delay(STEP_PAUSE_MS.milliseconds)
            val now = SystemClock.uptimeMillis()
            val seconds = (now - lastStepAt).coerceAtMost(MAX_STEP_MS) / 1000f
            lastStepAt = now
            if (isAtEndOfSheet()) continue
            val moved = scrollPage(Offset(0f, -(speed * page.viewHeight * seconds).roundToInt().toFloat()))
            if (moved == Offset.Zero) continue
            onScrolled(moved)
            showPage()
        }
    }

    // Past its sheet a page can go on for half a view, where what is put down would not show.
    private fun isAtEndOfSheet(): Boolean =
        if (speed > 0) page.sheetArea.bottom < page.viewHeight else page.sheetArea.top > 0
}
