package com.ethran.notable.io

import android.content.Context
import android.content.Intent
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ethran.notable.data.db.BookRepository
import com.ethran.notable.data.db.ImageRepository
import com.ethran.notable.data.db.Notebook
import com.ethran.notable.data.db.PageRepository
import com.ethran.notable.data.db.StrokeRepository
import com.ethran.notable.data.events.DefaultAppEventBus
import com.ethran.notable.io.shared.SharedContent
import com.ethran.notable.io.shared.SharedImporter
import com.ethran.notable.io.shared.sharedIn
import com.ethran.notable.navigation.DeepLinkResolver.Target
import com.ethran.notable.testing.TestDatabaseFactory
import com.ethran.notable.testing.createAppRepositoryForTest
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SharedImporterTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = TestDatabaseFactory.createInMemory(context)
    private val repository = createAppRepositoryForTest(context, db)

    // The one folder that the app's own provider can share from.
    private val folder = File(context.cacheDir, "images").apply { mkdirs() }
    private val imported = mutableListOf<File>()

    private val importer = SharedImporter(
        context,
        ImportEngine(
            context, PageRepository(db.pageDao()), BookRepository(db.notebookDao(), db.pageDao()),
            StrokeRepository(db.strokeDao()), ImageRepository(db.ImageDao()), DefaultAppEventBus(), mockk(relaxed = true),
        ),
        repository,
        CoroutineScope(Dispatchers.IO),
    )

    @After
    fun tearDown() {
        db.close()
        for (file in imported) { val _ = file.delete() }
    }

    /** As the system hands it over: readable for now, with no access that could be kept. */
    private fun share(name: String, write: (File) -> Unit): SharedContent {
        val file = File(folder, name).also(write)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        val intent = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri)
        assertEquals(null, sharedIn(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
        return sharedIn(intent)!!
    }

    private suspend fun open(target: Target): Notebook {
        assertTrue("$target", target is Target.Editor)
        val book = repository.bookRepository.getById((target as Target.Editor).bookId!!)!!
        imported += File(book.defaultBackground)
        assertEquals(book.pageIds.first(), target.pageId)
        return book
    }

    @Test
    fun aSharedPdf_becomesANotebook_withItsOwnCopy() = runBlocking {
        val shared = share("Zażółć report.pdf") { file ->
            val pdf = PdfDocument()
            repeat(3) { pdf.finishPage(pdf.startPage(PdfDocument.PageInfo.Builder(300, 400, it + 1).create())) }
            file.outputStream().use(pdf::writeTo)
            pdf.close()
        }

        val book = open(importer.import(shared))

        assertEquals("Zażółć report", book.title)
        assertEquals(3, book.pageIds.size)
        assertTrue(File(folder, "Zażółć report.pdf").delete())
        assertEquals("still there without the original", 3, getPdfPageCount(book.defaultBackground))
        assertEquals("nothing left behind", 0, File(context.cacheDir, "shared").list().orEmpty().size)
    }

    @Test
    fun whatIsNoPdf_makesNoNotebook() = runBlocking {
        val target = importer.import(share("broken.pdf") { it.writeText("no PDF") })
        assertTrue("$target", target is Target.Failed)
        assertTrue(importer.import(SharedContent.Pdf(Uri.parse("content://gone/1"))) is Target.Failed)
        assertEquals(0, repository.bookRepository.getAll().size)
    }
}
