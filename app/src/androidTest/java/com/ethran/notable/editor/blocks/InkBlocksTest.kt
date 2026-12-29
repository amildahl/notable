package com.ethran.notable.editor.blocks

import android.content.Context
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.geometry.Offset
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ethran.notable.data.datastore.GlobalAppSettings
import com.ethran.notable.data.db.Stroke
import com.ethran.notable.data.model.SimplePointF
import com.ethran.notable.data.personal.ContentCopies
import com.ethran.notable.editor.EditorControlTower
import com.ethran.notable.editor.PageView
import com.ethran.notable.editor.SelectionAction
import com.ethran.notable.editor.state.ClipboardStore
import com.ethran.notable.editor.state.History
import com.ethran.notable.editor.utils.Eraser
import com.ethran.notable.editor.utils.handleErase
import com.ethran.notable.gestures.EditorGestureReceiver
import com.ethran.notable.testing.SheetPageViews
import com.ethran.notable.testing.createEditorViewModelForTest
import com.ethran.notable.testing.createPersonalDatabaseForTest
import com.ethran.notable.testing.onMain
import com.ethran.notable.testing.testStroke
import com.ethran.notable.testing.waitForCondition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Each test starts with two strokes grouped, at (100, 100) and (100, 200), and a third at (100, 400) that is not. */
@RunWith(AndroidJUnit4::class)
class InkBlocksTest {

    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val views = SheetPageViews(app)
    private val personal = createPersonalDatabaseForTest(app)
    private val scope = MainScope()
    private val storeScope = CoroutineScope(Dispatchers.IO)
    private val store = InkBlockStore(personal.strokeBlockDao(), storeScope)
    private lateinit var view: PageView
    private lateinit var history: History
    private lateinit var tower: EditorControlTower
    private lateinit var grouped: List<Stroke>

    private val inBlock = Offset(120f, 204f)

    @Before
    fun groupTwoStrokes() = runBlocking {
        // First made here: the view model reads it in a snapshot, which must not be the one that makes it.
        val _ = GlobalAppSettings.current
        InkBlocks.clearForTest()
        store.run()
        val pageId = views.seedPage(sheet = null)
        grouped = listOf(testStroke(pageId, y = 100f), testStroke(pageId, y = 200f))
        views.data.db.strokeDao().create(grouped + testStroke(pageId, y = 400f))
        val viewModel = createEditorViewModelForTest(app, views.data.db, views.data.pageDataManager)
        view = views.open(pageId, 600, 600) { viewModel.selectionState.liftedIds }
        history = History(view, views.data.appEventBus)
        tower = EditorControlTower(scope, view, history, viewModel, ClipboardStore)
        onMain {
            tower.selection.select(emptyList(), view.strokes.filter { it.id in ids(grouped) })
            tower.selection.onAction(SelectionAction.ToggleBlock)
            tower.dropSelection()
        }
    }

    @After
    fun tearDown() {
        runBlocking { onMain { tower.selection.state.reset() } }
        ContentCopies.removeListener(store)
        InkBlocks.store = null
        InkBlocks.clearForTest()
        scope.cancel()
        storeScope.cancel()
        views.close()
        personal.close()
    }

    private fun ids(strokes: List<Stroke>) = strokes.map { it.id }.toSet()

    private fun held(at: Offset) = ids(blockAt(view, at))

    @Test(timeout = 60_000)
    fun groupingMovingAndErasing_canEachBeUndone() = runBlocking {
        onMain {
            assertTrue(tower.startBlockDrag(inBlock))
            assertEquals(ids(grouped), ids(tower.selection.state.selection!!.strokes))
            tower.dragBlock(Offset(300f, 0f), inBlock)
            tower.endBlockDrag()
            tower.dropSelection()
            assertEquals("moved", ids(grouped), held(inBlock + Offset(300f, 0f)))
            assertEquals("not where it was", emptySet<String>(), held(inBlock))
            assertFalse("a stroke of no block", tower.startBlockDrag(Offset(120f, 404f)))

            history.undo()
            assertEquals("move undone", ids(grouped), held(inBlock))
            history.undo()
            assertEquals("grouping undone", emptySet<String>(), held(inBlock))
            history.redo()
            assertEquals("grouped again", ids(grouped), held(inBlock))

            // Cuts the lower stroke in two.
            val lasso = listOf(SimplePointF(115f, 150f), SimplePointF(125f, 150f), SimplePointF(125f, 250f), SimplePointF(115f, 250f))
            val _ = handleErase(view, history, lasso, Eraser.TRIM)
            assertEquals("the other stroke and two pieces", 3, held(Offset(120f, 104f)).size)
            history.undo()
            assertEquals("whole again", ids(grouped), held(inBlock))
        }
    }

    @Test(timeout = 60_000)
    fun aCopy_isABlockOfItsOwn() = runBlocking {
        onMain {
            tower.startBlockDrag(inBlock)
            tower.selection.onAction(SelectionAction.Duplicate)
            tower.selection.onAction(SelectionAction.Drag(Offset(300f, 0f), fingerY = 300f))
            val copy = ids(tower.selection.state.selection!!.strokes)
            tower.dropSelection()
            val block = InkBlocks.commonBlock(view.strokes.filter { it.id in copy })
            assertNotEquals("the original's block", InkBlocks.commonBlock(grouped), block)
            assertTrue("no block", block != null)
            assertEquals("the original", ids(grouped), held(inBlock))

            tower.startBlockDrag(inBlock)
            tower.selection.onAction(SelectionAction.ToggleBlock)
            assertNull("ungrouped", InkBlocks.commonBlock(grouped))
            assertTrue("the copy too", copy.all { InkBlocks.blockOf(it) == block })
        }
    }

    @Test(timeout = 60_000)
    fun afterARestart_blocksAreThere() = runBlocking {
        val block = InkBlocks.commonBlock(grouped)
        assertTrue("saved", waitForCondition(5000) { runBlocking { personal.strokeBlockDao().getAll() }.size == 2 })
        InkBlocks.clearForTest()
        assertNull(InkBlocks.commonBlock(grouped))
        InkBlockStore(personal.strokeBlockDao(), storeScope).also { it.run() }.let { ContentCopies.removeListener(it) }
        assertEquals(block, InkBlocks.commonBlock(grouped))
    }

    /** Real touches: the finger that is held on a block goes on to drag it. */
    @Test(timeout = 60_000)
    fun holdingAFinger_selectsTheBlock_andDragsItAtOnce() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var screen: View
            scenario.onActivity { activity ->
                activity.setContent { EditorGestureReceiver(tower) }
                screen = activity.window.decorView
            }
            assertTrue("on screen", waitForCondition(10_000) { screen.hasWindowFocus() && screen.isLaidOut })
            // A gesture is a finger's only if the event says so.
            val finger = MotionEvent.PointerProperties().apply { toolType = MotionEvent.TOOL_TYPE_FINGER }
            val downAt = SystemClock.uptimeMillis()
            fun touch(action: Int, at: Offset) = scenario.onActivity {
                val corner = IntArray(2).also { screen.findViewById<View>(android.R.id.content).getLocationInWindow(it) }
                val place = MotionEvent.PointerCoords().apply { x = at.x + corner[0]; y = at.y + corner[1]; pressure = 1f; size = 1f }
                val event = MotionEvent.obtain(
                    downAt, SystemClock.uptimeMillis(), action, 1, arrayOf(finger), arrayOf(place), 0, 0, 1f, 1f, 0, 0,
                    InputDevice.SOURCE_TOUCHSCREEN, 0,
                )
                screen.dispatchTouchEvent(event)
                event.recycle()
            }
            touch(MotionEvent.ACTION_DOWN, inBlock)
            assertTrue("held", waitForCondition(5000) { tower.selection.state.selection != null })
            touch(MotionEvent.ACTION_MOVE, inBlock + Offset(50f, 0f))
            touch(MotionEvent.ACTION_MOVE, inBlock + Offset(150f, 80f))
            touch(MotionEvent.ACTION_UP, inBlock + Offset(150f, 80f))
            val selection = tower.selection.state.selection!!
            assertEquals(ids(grouped), ids(selection.strokes))
            assertEquals("follows the finger", 150f, selection.displacement.x.toFloat(), 1f)
            assertEquals("follows the finger", 80f, selection.displacement.y.toFloat(), 1f)
        }
    }
}
