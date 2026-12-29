package com.ethran.notable.io

import android.content.Context
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ethran.notable.data.datastore.GlobalAppSettings
import com.ethran.notable.data.db.Image
import com.ethran.notable.data.db.Notebook
import com.ethran.notable.data.db.Page
import com.ethran.notable.data.db.PageRepository
import com.ethran.notable.data.db.Stroke
import com.ethran.notable.data.personal.DiagramSource
import com.ethran.notable.io.obsidian.ObsidianExporter
import com.ethran.notable.io.obsidian.folderPath
import com.ethran.notable.recognition.HandwritingRecognizer
import com.ethran.notable.recognition.PageTextUpdater
import com.ethran.notable.testing.TestDatabaseFactory
import com.ethran.notable.testing.createAppRepositoryForTest
import com.ethran.notable.testing.createPersonalDatabaseForTest
import com.ethran.notable.testing.testStroke
import com.ethran.notable.utils.AppResult
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ObsidianExporterTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = TestDatabaseFactory.createInMemory(context)
    private val personalDb = createPersonalDatabaseForTest(context)
    private val repository = createAppRepositoryForTest(context, db)
    private val vault = File(context.cacheDir, "vault").apply { deleteRecursively(); mkdirs() }

    private object Recognizer : HandwritingRecognizer {
        override val isAvailable = true
        override suspend fun recognize(strokes: List<Stroke>, language: String) = "${strokes.size} strokes"
        override suspend fun release() = Unit
    }

    private val exporter = ObsidianExporter(
        repository,
        PageContentRenderer(context, PageRepository(db.pageDao()), repository),
        PageTextUpdater(Recognizer, { mockk() }, repository, db, personalDb.pageTextDao(), CoroutineScope(Dispatchers.IO)),
        personalDb.diagramSourceDao(),
        Dispatchers.IO,
    )

    @Before
    fun setUp() = GlobalAppSettings.updateInMemory { it.copy(obsidianFolder = vault.path, recognizeHandwriting = true) }

    @After
    fun tearDown() {
        GlobalAppSettings.updateInMemory { it.copy(obsidianFolder = null, recognizeHandwriting = false) }
        db.close()
        personalDb.close()
        val _ = vault.deleteRecursively()
    }

    private suspend fun seedBook(title: String, pageCount: Int = 2): Pair<Notebook, List<Page>> {
        val book = Notebook(title = title)
        repository.bookRepository.createEmpty(book)
        val pages = List(pageCount) { Page(notebookId = book.id) }
        for (page in pages) {
            db.pageDao().create(page)
            db.strokeDao().create(testStroke(page.id))
            repository.bookRepository.addPage(book.id, page.id)
        }
        return book to pages
    }

    private suspend fun export(book: Notebook, onlyChanged: Boolean = false) {
        val result = exporter.export(ExportTarget.Book(book.id), onlyChanged)
        assertTrue("$result", result is AppResult.Success)
    }

    private fun notes() = vault.listFiles()!!.filter { it.isFile }.map { it.name }.sorted()
    private fun image(page: Page) = File(vault, "attachments/notable-${page.id}.png")

    @Test
    fun aBook_isOneNote_updatedInPlace_alsoWhenRenamed() = runBlocking {
        val (book, pages) = seedBook("Plans #1")
        export(book)
        val note = File(vault, notes().single())
        assertEquals("Plans 1.md", note.name.replace("  ", " "))
        for (page in pages) assertTrue("![[${image(page).name}]]" in note.readText())
        assertTrue("1 strokes" in note.readText())
        note.appendText("Mine\n")
        val renamed = File(vault, "My plans.md").also { val _ = note.renameTo(it) }

        repository.bookRepository.setTitle(book.id, "Other title")
        db.strokeDao().create(testStroke(pages[0].id))
        repository.pageRepository.touchUpdatedAt(pages[0].id)
        export(book)

        assertEquals(listOf("My plans.md"), notes())
        assertTrue("2 strokes" in renamed.readText() && renamed.readText().endsWith("Mine\n"))
    }

    @Test
    fun aForeignNoteWithTheSameName_isNotTouched() = runBlocking {
        val (book, _) = seedBook("Plans")
        val foreign = File(vault, "Plans.md").apply { writeText("not from here") }
        export(book)
        assertEquals("not from here", foreign.readText())
        assertEquals(listOf("Plans 2.md", "Plans.md"), notes())
    }

    @Test
    fun onClosing_onlyChangedPagesAreDrawnAgain() = runBlocking {
        val (book, pages) = seedBook("Plans")
        export(book)
        val time = pages.map { image(it).lastModified() }
        for (page in pages) image(page).let { val before = it.lastModified(); it.writeText("kept"); val _ = it.setLastModified(before) }
        repository.pageRepository.touchUpdatedAt(pages[1].id, System.currentTimeMillis() + 5000)

        export(book, onlyChanged = true)

        assertEquals("kept", image(pages[0]).readText())
        assertTrue(image(pages[1]).length() > 100 && image(pages[1]).lastModified() > time[1])
        assertEquals("no leftovers", 2, image(pages[0]).parentFile!!.list()!!.size)
    }

    @Test
    fun aPage_hasTheSourceOfItsDiagrams_butNotOfRemovedOnes() = runBlocking {
        val page = Page()
        db.pageDao().create(page)
        val image = Image(x = 0, y = 0, width = 10, height = 10, uri = null, pageId = page.id)
        repository.imageRepository.create(image)
        personalDb.diagramSourceDao().upsert(
            listOf(DiagramSource(image.id, page.id, "sequenceDiagram"), DiagramSource("removed", page.id, "gone"))
        )
        val result = exporter.export(ExportTarget.Page(page.id))
        assertTrue("$result", result is AppResult.Success)
        val text = File(vault, notes().single()).readText()
        assertTrue(text, "```mermaid\nsequenceDiagram\n```" in text && "gone" !in text)
        assertTrue("source: notable://page/${page.id}" in text)
    }

    @Test
    fun aChosenFolder_isResolvedToItsPath() {
        fun path(id: String) = folderPath(DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents", id))
        assertEquals("/storage/emulated/0/Documents/My vault", path("primary:Documents/My vault"))
        assertEquals("/storage/1234-ABCD/vault", path("1234-ABCD:vault"))
        assertEquals(null, folderPath(DocumentsContract.buildTreeDocumentUri("com.google.android.apps.docs.storage", "x")))
    }
}
