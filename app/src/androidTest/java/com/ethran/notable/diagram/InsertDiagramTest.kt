package com.ethran.notable.diagram

import android.content.Context
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ethran.notable.data.db.CryptoHelper
import com.ethran.notable.data.personal.ContentCopies
import com.ethran.notable.data.personal.DiagramSource
import com.ethran.notable.editor.EditorControlTower
import com.ethran.notable.editor.SelectionAction
import com.ethran.notable.editor.state.ClipboardStore
import com.ethran.notable.editor.state.History
import com.ethran.notable.testing.SheetPageViews
import com.ethran.notable.testing.TestNotebookSeeder
import com.ethran.notable.testing.createEditorViewModelForTest
import com.ethran.notable.testing.createPersonalDatabaseForTest
import com.ethran.notable.testing.onMain
import com.ethran.notable.testing.waitForCondition
import com.ethran.notable.utils.AppResult
import io.mockk.mockk
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class InsertDiagramTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()

    @Test(timeout = 60_000)
    fun aDiagram_isOneUndoStep_leavesTheSketch_andItsCopiesKeepTheSource() = runBlocking<Unit> {
        val views = SheetPageViews(app)
        val personal = createPersonalDatabaseForTest(app)
        val scope = MainScope()
        val sources = DiagramSources(personal.diagramSourceDao(), scope)
        val selectionToReset = mutableListOf<() -> Unit>()
        try {
            sources.run()
            val pageId = TestNotebookSeeder.seedNotebook(views.data.db, pageCount = 1, strokesPerPage = 5).pageIds.single()
            val editor = createEditorViewModelForTest(app, views.data.db, views.data.pageDataManager)
            val view = views.open(pageId, width = 400, height = 600) { editor.selectionState.liftedIds }
            val history = History(view, views.data.appEventBus)
            val selection = EditorControlTower(scope, view, history, editor, ClipboardStore).selection
            selectionToReset += { selection.state.reset() }
            val diagrams = DiagramViewModel(app, mockk(), sources, mockk(relaxed = true))
            val sketch = view.strokes.toList()

            onMain {
                selection.select(emptyList(), view.strokes)
                diagrams.insert(Diagram(SOURCE, createBitmap(900, 300)), selection)
            }
            assertTrue("shown", waitForCondition(5000) { selection.state.selection?.images?.size == 1 })
            onMain { selection.drop() }

            val image = view.images.single()
            assertEquals("fits the view", 400, image.width)
            assertTrue("beside the sketch", image.y > sketch.maxOf { it.bottom })
            assertEquals("the sketch is as it was", sketch.toSet(), view.strokes.toSet())
            assertEquals(SOURCE, sources.of(image.id))
            views.data.pageSaver.saveAll()
            assertEquals(image.id, views.data.db.ImageDao().getById(image.id).id)

            onMain {
                history.undo()
                assertTrue("one undo", view.images.isEmpty())
                history.redo()
                selection.select(view.images, emptyList())
                selection.onAction(SelectionAction.Duplicate)
                selection.drop()
            }
            val copy = view.images.single { it.id != image.id }
            assertTrue("stored", waitForCondition(5000) { runBlocking { personal.diagramSourceDao().get(copy.id) } != null })
            assertEquals(DiagramSource(copy.id, pageId, SOURCE), personal.diagramSourceDao().get(copy.id))
            File(image.uri!!.removePrefix("file://")).delete()
        } finally {
            ContentCopies.removeListener(sources)
            onMain { selectionToReset.forEach { it() } }
            scope.cancel()
            views.close()
            personal.close()
        }
    }

    @Test
    fun aDiagramGoesRightOfTheSketch_ifThereIsRoom() {
        val view = Rect(0, 1000, 1400, 2800)
        assertEquals(Rect(540, 1100, 1140, 1400), placeBeside(Rect(100, 1100, 500, 1500), view, 600, 300))
        assertEquals(Rect(400, 1540, 1400, 2040), placeBeside(Rect(600, 1100, 1300, 1500), view, 1000, 500))
        assertEquals("made smaller", Rect(0, 1540, 1400, 1890), placeBeside(Rect(600, 1100, 1300, 1500), view, 2800, 700))
    }

    @Test
    fun theKey_isStoredEncrypted_andCanBeRemoved() = runBlocking<Unit> {
        val key = ClaudeKey(app, CryptoHelper())
        val file = File(app.noBackupFilesDir, "claude_api_key")
        val before = if (file.exists()) file.readText() else null
        try {
            assertTrue(key.set(" sk-ant-secret ") is AppResult.Success)
            assertEquals("sk-ant-secret", key.get())
            assertFalse("sk-ant" in file.readText())
            key.set("")
            assertNull(key.get())
            assertFalse(file.exists())
        } finally {
            if (before != null) file.writeText(before)
        }
    }

    private companion object {
        const val SOURCE = "sequenceDiagram\n  A->>B: Hi"
    }
}
