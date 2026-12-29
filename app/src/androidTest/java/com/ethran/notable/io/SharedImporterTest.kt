package com.ethran.notable.io

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.artifex.mupdf.fitz.Document
import com.ethran.notable.data.db.BookRepository
import com.ethran.notable.data.db.ImageRepository
import com.ethran.notable.data.db.Notebook
import com.ethran.notable.data.db.PageRepository
import com.ethran.notable.data.db.StrokeRepository
import com.ethran.notable.data.events.DefaultAppEventBus
import com.ethran.notable.io.shared.SharedContent
import com.ethran.notable.io.shared.SharedImporter
import com.ethran.notable.io.shared.UnreadablePageException
import com.ethran.notable.io.shared.WebSource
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
import org.junit.Assert.assertFalse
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
        { url, _, target -> download(url, target) },
        CoroutineScope(Dispatchers.IO),
    )

    private fun download(url: String, target: File): WebSource.Download {
        if (url.endsWith(".png")) {
            val image = createBitmap(3000, 1500).apply { eraseColor(Color.RED) }
            target.outputStream().use { val _ = image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            return WebSource.Download(url, "image/png", null)
        }
        if ("members" in url) throw UnreadablePageException("It may need a login", mayBeShown = true)
        if ("gone" in url) throw UnreadablePageException("There is no page at this address")
        val text = "<p>${"Zażółć gęślą jaźń — “ink” on paper. ".repeat(60)}</p>"
        target.writeText(
            "<html><head><title>O piórach</title></head><body><article>$text<img src='/pen.png'><img src='/gone.jpg'>" +
                    "${text.repeat(5)}</article></body></html>"
        )
        return WebSource.Download(url, "text/html", "UTF-8")
    }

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
    fun aSharedLink_becomesANotebookOfTheArticle_withRoomForNotes() = runBlocking {
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Look: https://a.org/pens")

        val book = open(importer.import(sharedIn(intent)!!))

        assertEquals("O piórach", book.title)
        assertTrue("${book.pageIds.size} pages", book.pageIds.size in 3..20)
        val document = Document.openDocument(book.defaultBackground)
        try {
            val pages = List(document.countPages()) { document.loadPage(it) }
            val text = pages.joinToString(" ") { it.toStructuredText().asText() }.replace(Regex("\\s+"), " ")
            assertEquals("all of the text", 360, text.windowed(4).count { it == "jaźń" })
            assertTrue(text.take(100), text.startsWith("O piórach https://a.org/pens Zażółć gęślą jaźń — “ink”"))
            assertTrue("only the used part of the fonts", File(book.defaultBackground).length() < 300_000)
        } finally {
            document.destroy()
        }
        val shown = List(book.pageIds.size) { renderPdfPageAndroid(File(book.defaultBackground), it, 595, 1.01f)!! }
        val red = shown.sumOf { page -> (0 until page.height).count { y -> Color.red(page[200, y]) > 240 && Color.blue(page[200, y]) < 30 && Color.alpha(page[200, y]) == 255 } }
        assertTrue("the image is as wide as the text, so half as high: $red", red in 170..210)
        for (page in shown) {
            val margin = (0 until page.height).count { y -> (440 until 595).any { x -> Color.alpha(page[x, y]) > 0 && page[x, y] != Color.WHITE } }
            assertEquals("ink in the margin", 0, margin)
        }
    }

    @Test
    fun aRefusedLink_tellsWhy() = runBlocking {
        assertEquals(
            Target.Failed("There is no page at this address"), importer.import(SharedContent.Link("https://a.org/gone"))
        )
        assertTrue(importer.import(SharedContent.Text) is Target.Failed)
    }

    @Test
    fun aLinkThatNeedsALogin_isOfferedToTheUser_andImportedAsShown() = runBlocking {
        val offered = importer.import(SharedContent.Link("https://a.org/members"))
        assertEquals("https://a.org/members", (offered as Target.WebPage).url)
        assertFalse("a private address in the log", "members" in "$offered")

        val paid = """<script type="application/ld+json">{"isAccessibleForFree": false}</script>"""
        val html = "<html><head><title>Ink</title>$paid</head><body><article>${"<p>Shown to members, a pen lays down ink.</p>".repeat(40)}</article></body></html>"
        assertEquals("Ink", open(importer.import(SharedContent.ShownPage(offered.url, html))).title)

        val empty = importer.import(SharedContent.ShownPage(offered.url, "<html><body>Sign in</body></html>"))
        assertTrue("the page is open already: $empty", empty is Target.Failed)
    }

    @Test
    fun whatIsNoPdf_makesNoNotebook() = runBlocking {
        val target = importer.import(share("broken.pdf") { it.writeText("no PDF") })
        assertTrue("$target", target is Target.Failed)
        assertTrue(importer.import(SharedContent.Pdf(Uri.parse("content://gone/1"))) is Target.Failed)
        assertEquals(0, repository.bookRepository.getAll().size)
    }
}
