package com.ethran.notable.data.personal

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ethran.notable.data.db.Image
import com.ethran.notable.data.model.SimplePointF
import com.ethran.notable.editor.EditorControlTower
import com.ethran.notable.editor.SelectionAction
import com.ethran.notable.editor.state.ClipboardStore
import com.ethran.notable.editor.state.History
import com.ethran.notable.editor.utils.Eraser
import com.ethran.notable.editor.utils.handleErase
import com.ethran.notable.testing.SheetPageViews
import com.ethran.notable.testing.createEditorViewModelForTest
import com.ethran.notable.testing.createPersonalDatabaseForTest
import com.ethran.notable.testing.onMain
import com.ethran.notable.testing.testStroke
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PersonalDataTest {

    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val views = SheetPageViews(app)
    private val personal = createPersonalDatabaseForTest(app)
    private val scope = MainScope()
    private val copies = mutableListOf<Triple<String, List<Pair<String, String>>, ContentCopies.Kind>>()
    private val listener = ContentCopies.Listener { pageId, ids, kind -> copies += Triple(pageId, ids, kind) }

    @After
    fun tearDown() {
        ContentCopies.removeListener(listener)
        scope.cancel()
        views.close()
        personal.close()
    }

    @Test
    fun cleanUp_removesOnlyWhatIsGone() = runBlocking {
        val pageId = views.seedPage(sheet = null)
        val stroke = testStroke(pageId)
        val image = Image(x = 0, y = 0, width = 10, height = 10, uri = "", pageId = pageId)
        views.data.db.strokeDao().create(stroke)
        views.data.db.ImageDao().create(listOf(image))
        // More than one query's worth of strokes that are gone, on a page that is there.
        val gone = List(1000) { StrokeBlock("gone $it", pageId, "b") }
        personal.strokeBlockDao().upsert(gone + StrokeBlock(stroke.id, pageId, "b") + StrokeBlock("other", "gone page", "c"))
        personal.pageTextDao().upsert(PageText(pageId, "text", 1))
        personal.pageTextDao().upsert(PageText("gone page", "text", 1))
        personal.diagramSourceDao().upsert(
            listOf(DiagramSource(image.id, pageId, "a"), DiagramSource("gone image", pageId, "b"), DiagramSource("x", "gone page", "c"))
        )

        PersonalData(app, { views.data.db }, { personal }, { emptySet() }, scope).cleanUp()

        assertEquals(listOf(stroke.id), personal.strokeBlockDao().getAll().map { it.strokeId })
        assertEquals("text", personal.pageTextDao().get(pageId)?.text)
        assertNull(personal.pageTextDao().get("gone page"))
        assertEquals(listOf(image.id), personal.diagramSourceDao().getAll().map { it.imageId })
    }

    @Test(timeout = 60_000)
    fun everyCopyAndPiece_isReportedWithWhatItCameFrom() = runBlocking {
        val pageId = views.seedPage(sheet = null)
        val stroke = testStroke(pageId) // from x = 100 to 140
        views.data.db.strokeDao().create(stroke)
        val viewModel = createEditorViewModelForTest(app, views.data.db, views.data.pageDataManager)
        val view = views.open(pageId, 400, 600) { viewModel.selectionState.liftedIds }
        val history = History(view, views.data.appEventBus)
        val selection = EditorControlTower(scope, view, history, viewModel, ClipboardStore).selection
        ContentCopies.addListener(listener)
        onMain {
            selection.select(emptyList(), view.strokes)
            selection.onAction(SelectionAction.Copy)
            selection.onAction(SelectionAction.Drag(Offset(0f, 200f), fingerY = 300f))
            selection.drop()
            selection.paste()
            val pasted = selection.state.selection!!.strokes.single().id
            selection.onAction(SelectionAction.Duplicate)
            val duplicate = selection.state.selection!!.strokes.single().id
            selection.onAction(SelectionAction.Delete)
            assertEquals(listOf(stroke.id to pasted, pasted to duplicate), copies.flatMap { it.second })
            assertEquals(setOf(ContentCopies.Kind.COPY), copies.map { it.third }.toSet())
            copies.clear()

            // Cuts the pasted stroke, at y = 100, in two.
            val lasso = listOf(SimplePointF(115f, 50f), SimplePointF(125f, 50f), SimplePointF(125f, 150f), SimplePointF(115f, 150f))
            val _ = handleErase(view, history, lasso, Eraser.TRIM)
            val pieces = view.strokes.map { it.id } - stroke.id
            assertEquals(2, pieces.size)
            assertEquals(listOf(Triple(pageId, pieces.map { pasted to it }, ContentCopies.Kind.PIECE)), copies.toList())
        }
        copies.clear()

        val _ = views.data.pageSaver.saveAll()
        views.data.appRepository.duplicatePage(pageId)
        val (newPage, ids, kind) = copies.single()
        assertEquals(ContentCopies.Kind.COPY, kind)
        assertEquals(views.data.storedStrokes(pageId).map { it.id }.toSet(), ids.map { it.first }.toSet())
        assertEquals(views.data.storedStrokes(newPage).map { it.id }.toSet(), ids.map { it.second }.toSet())
    }
}
