package com.ethran.notable.editor

import android.app.Application
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ethran.notable.data.model.SheetSize
import com.ethran.notable.data.model.SimplePointF
import com.ethran.notable.editor.state.ClipboardStore
import com.ethran.notable.editor.state.History
import com.ethran.notable.editor.state.Mode
import com.ethran.notable.editor.utils.LassoMode
import com.ethran.notable.editor.utils.handleSelect
import com.ethran.notable.testing.SheetPageViews
import com.ethran.notable.testing.createEditorViewModelForTest
import com.ethran.notable.testing.moveViewBy
import com.ethran.notable.testing.onMain
import com.ethran.notable.testing.testImage
import com.ethran.notable.testing.testStroke
import com.ethran.notable.testing.waitForCondition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Space inserted with the select tool: a line from edge to edge, then one finger's drag down. */
@RunWith(AndroidJUnit4::class)
class PageCutTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val views = SheetPageViews(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun tearDown() {
        scope.cancel()
        views.close()
    }

    @Test(timeout = 30_000)
    fun dragOnAScrolledPage_movesTheInkBelowTheCut_asOneEdit() = runBlocking {
        val pageId = views.seedPage(sheet = null)
        val above = testStroke(pageId, y = 900f)
        val below = testStroke(pageId, y = 1000f)
        views.data.db.strokeDao().create(listOf(above, below))
        val view = views.open(pageId, width = 400, height = 600)
        val viewModel = createEditorViewModelForTest(app, views.data.db)
        val history = History(view, views.data.appEventBus)
        val editor = EditorControlTower(scope, view, history, viewModel, ClipboardStore)
        fun tops() = views.data.pageDataManager.getStrokes(pageId).associate { it.id to it.top }
        val written = tops()
        onMain {
            editor.registerObservers()
            view.moveViewBy(pageId, Offset(0f, 650f))
            viewModel.onToolbarAction(ToolbarAction.ChangeMode(Mode.Select))
            viewModel.selectionState.firstPageCut =
                listOf(SimplePointF(0f, 950f), SimplePointF(400f, 950f))
        }

        // A tap on a scroll strip still scrolls, and there is no room to drag up into the ink above.
        onMain { editor.requestScroll(Offset(0f, -50f)) }
        assertTrue("scrolled", waitForCondition(5_000) { view.scroll == Offset(0f, 700f) })

        onMain { editor.insertSpace(Offset(0f, 100f)) }
        assertEquals("the page stays", Offset(0f, 700f), view.scroll)
        assertEquals(mapOf(above.id to above.top, below.id to below.top + 100f), tops())
        // The middle of the stroke, on the screen.
        val x = 120
        val y = 1004 - 700
        assertEquals("its old place", Color.WHITE, view.windowedBitmap.getPixel(x, y))
        assertNotEquals("its new place", Color.WHITE, view.windowedBitmap.getPixel(x, y + 100))

        onMain { history.undo() }
        assertEquals("one undo", written, tops())
    }

    @Test(timeout = 30_000)
    fun imagesMoveToo_andTheCutStaysForTheNextDrag() = runBlocking {
        val pageId = views.seedPage(sheet = null)
        val above = testStroke(pageId, y = 100f)
        val below = testStroke(pageId, y = 300f)
        val image = testImage(pageId, x = 50, y = 320)
        views.data.db.strokeDao().create(listOf(above, below))
        views.data.db.ImageDao().create(listOf(image))
        val view = views.open(pageId, width = 400, height = 600)
        val viewModel = createEditorViewModelForTest(app, views.data.db)
        val history = History(view, views.data.appEventBus)
        val editor = EditorControlTower(scope, view, history, viewModel, ClipboardStore)
        fun places() = view.strokes.associate { it.id to it.top } + view.images.associate { it.id to it.y.toFloat() }
        fun movedBy(y: Float) =
            mapOf(above.id to above.top, below.id to below.top + y, image.id to image.y.toFloat() + y)
        onMain {
            viewModel.onToolbarAction(ToolbarAction.ChangeMode(Mode.Select))
            handleSelect(view, editor.selection, LassoMode.TOUCH, listOf(SimplePointF(10f, 250f), SimplePointF(390f, 250f)))
            editor.insertSpace(Offset(20f, 80f))
            assertEquals("down, not sideways", movedBy(80f), places())
            // Up past where the line first was, then down again: the same ink moves each time.
            editor.insertSpace(Offset(0f, -900f))
            val closed = above.bottom - below.top
            assertEquals("up to the ink above", closed, places().getValue(below.id) - below.top, 1f)
            assertEquals("together", places().getValue(below.id) - below.top, places().getValue(image.id) - image.y, 0f)
            editor.insertSpace(Offset(0f, 40f))
            assertEquals("the ink above stays", above.top, places().getValue(above.id))
            assertTrue("a tap closes it", editor.dropSelection())
            assertFalse(editor.isPageCutOpen)
            repeat(3) { history.undo() }
            assertEquals("one undo for each drag", movedBy(0f), places())
        }
    }

    @Test(timeout = 30_000)
    fun lineAcrossAZoomedPage_opensACut() = checkLineOpensACut(sheet = null, zoom = 2f, from = 5f, to = 195f)

    @Test(timeout = 30_000)
    fun lineAcrossASheetNarrowerThanTheView_opensACut() =
        checkLineOpensACut(SheetSize(400, 600), zoom = 0.5f, from = 5f, to = 395f)

    private fun checkLineOpensACut(sheet: SheetSize?, zoom: Float, from: Float, to: Float) = runBlocking {
        val pageId = views.seedPage(sheet)
        views.data.db.strokeDao().create(listOf(testStroke(pageId)))
        val view = views.open(pageId, width = 400, height = 600)
        val viewModel = createEditorViewModelForTest(app, views.data.db)
        val editor = EditorControlTower(scope, view, History(view, views.data.appEventBus), viewModel, ClipboardStore)
        onMain {
            viewModel.onToolbarAction(ToolbarAction.ChangeMode(Mode.Select))
            view.settleTransform(pageId, listOf(ScreenTransform(scaleFactor = zoom)), snapPivotPx = null)
            handleSelect(view, editor.selection, LassoMode.TOUCH, listOf(SimplePointF(from, 50f), SimplePointF(to, 50f)))
            assertTrue(editor.isPageCutOpen)
        }
    }
}
