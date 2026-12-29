package com.ethran.notable.editor

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ethran.notable.data.model.SheetSize
import com.ethran.notable.editor.state.ClipboardStore
import com.ethran.notable.editor.state.History
import com.ethran.notable.editor.ui.SelectedBitmap
import com.ethran.notable.testing.SheetPageViews
import com.ethran.notable.testing.createEditorViewModelForTest
import com.ethran.notable.testing.onMain
import com.ethran.notable.testing.testStroke
import com.ethran.notable.testing.waitForCondition
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/** A selection dragged to the edge of the view scrolls the page and stays under the finger. */
@RunWith(AndroidJUnit4::class)
class SelectionAutoScrollTest {

    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val views = SheetPageViews(app)
    private val scope = MainScope()
    private lateinit var view: PageView
    private lateinit var history: History
    private lateinit var selection: SelectionController

    private suspend fun selectOn(sheet: SheetSize?, zoom: Float) {
        val pageId = views.seedPage(sheet)
        views.data.db.strokeDao().create(listOf(testStroke(pageId)))
        val viewModel = createEditorViewModelForTest(app, views.data.db, views.data.pageDataManager)
        view = views.open(pageId, width = 400, height = 600) { viewModel.selectionState.liftedIds }
        history = History(view, views.data.appEventBus)
        selection = EditorControlTower(scope, view, history, viewModel, ClipboardStore).selection
        onMain {
            view.settleTransform(pageId, listOf(ScreenTransform(scaleFactor = zoom)), snapPivotPx = null)
            selection.select(emptyList(), view.strokes)
            selection.onAction(SelectionAction.StartDrag(fingerY = 300f))
        }
    }

    @After
    fun tearDown() {
        runBlocking { onMain { selection.onAction(SelectionAction.EndDrag); selection.state.reset() } }
        scope.cancel()
        views.close()
    }

    private fun drag(by: Offset, fingerY: Float) = selection.onAction(SelectionAction.Drag(by, fingerY))

    private fun topOnScreen() = view.toScreenCoordinates(selection.state.selection!!.movedBounds).top

    private fun checkScrollsUnderTheFinger(zoom: Float) = runBlocking {
        selectOn(sheet = null, zoom)
        val original = view.strokes.single().top
        var before = 0
        onMain {
            drag(Offset(0f, 100f), fingerY = 590f)
            before = topOnScreen()
        }
        assertTrue("scrolled down", waitForCondition(10_000) { view.scroll.y > 300f })
        var scrolled = 0f
        onMain {
            assertTrue("left the finger", abs(topOnScreen() - before) <= 2)
            selection.onAction(SelectionAction.EndDrag)
            scrolled = view.scroll.y
        }
        Thread.sleep(400)
        onMain {
            assertEquals("went on after the release", scrolled, view.scroll.y)
            selection.drop()
            assertEquals("put down where it was shown", original + scrolled + 100f / zoom, view.strokes.single().top, 2f)
            history.undo()
            assertEquals("one undo", original, view.strokes.single().top)
        }
    }

    @Test(timeout = 60_000)
    fun fingerRestingAtTheBottom_scrollsUntilItLifts() = checkScrollsUnderTheFinger(zoom = 1f)

    @Test(timeout = 60_000)
    fun zoomedIn_theSelectionStaysUnderTheFinger() = checkScrollsUnderTheFinger(zoom = 1.7f)

    @Test(timeout = 60_000)
    fun movingAwayFromTheEdge_orAtTheTopOfThePage_doesNotScroll() = runBlocking {
        selectOn(sheet = null, zoom = 1f)
        onMain { drag(Offset.Zero, fingerY = 5f) }
        Thread.sleep(300)
        assertEquals("above the page", 0f, view.scroll.y)
        onMain { drag(Offset.Zero, fingerY = 595f) }
        assertTrue("scrolled down", waitForCondition(10_000) { view.scroll.y > 0f })
        var scrolled = 0f
        onMain {
            drag(Offset.Zero, fingerY = 300f)
            scrolled = view.scroll.y
        }
        Thread.sleep(300)
        assertEquals("stopped", scrolled, view.scroll.y)
    }

    @Test(timeout = 60_000)
    fun dragThatBeginsAtTheEdge_scrollsOnlyOnceItGoesTowardsIt() = runBlocking {
        selectOn(sheet = null, zoom = 1f)
        onMain {
            selection.onAction(SelectionAction.StartDrag(fingerY = 560f))
            drag(Offset(80f, -5f), fingerY = 555f)
        }
        Thread.sleep(300)
        assertEquals("sideways", 0f, view.scroll.y)
        onMain { drag(Offset(0f, 45f), fingerY = 600f) }
        assertTrue("down", waitForCondition(10_000) { view.scroll.y > 0f })
    }

    /** Real touches: the finger's place is measured from the box it drags. */
    @Test(timeout = 60_000)
    fun touchHeldAtTheBottom_scrollsUntilItLifts() = runBlocking {
        selectOn(sheet = null, zoom = 1f)
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var screen: View
            scenario.onActivity { activity ->
                activity.setShowWhenLocked(true)
                activity.setTurnScreenOn(true)
                activity.setContent { SelectedBitmap(selection) }
                screen = activity.window.decorView
            }
            assertTrue("on screen", waitForCondition(10_000) { screen.hasWindowFocus() && screen.isLaidOut })
            var top = 0
            scenario.onActivity {
                val origin = IntArray(2).also { screen.findViewById<View>(android.R.id.content).getLocationInWindow(it) }
                fun touch(action: Int, y: Float) = screen.touch(action, x = 120f + origin[0], y = y + origin[1])
                touch(MotionEvent.ACTION_DOWN, 104f)
                for (y in listOf(200f, 400f, 595f)) touch(MotionEvent.ACTION_MOVE, y)
                top = topOnScreen()
            }
            assertTrue("scrolled", waitForCondition(10_000) { view.scroll.y > 200f })
            var scrolled = 0f
            scenario.onActivity {
                assertTrue("left the finger", abs(topOnScreen() - top) <= 2)
                screen.touch(MotionEvent.ACTION_UP, 120f, 595f)
                scrolled = view.scroll.y
            }
            Thread.sleep(300)
            assertEquals("went on after the release", scrolled, view.scroll.y)
        }
    }

    private fun View.touch(action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, action, x, y, 0)
        dispatchTouchEvent(event)
        event.recycle()
    }

    @Test(timeout = 60_000)
    fun endOfTheSheet_stopsTheScroll() = runBlocking {
        selectOn(SheetSize(400, 900), zoom = 1f)
        onMain { drag(Offset.Zero, fingerY = 600f) }
        assertTrue("reached the end", waitForCondition(10_000) { view.scroll.y >= 300f })
        Thread.sleep(400)
        assertTrue("at most one step past it", view.scroll.y < 300f + 600 * 0.15f)
    }
}
