package com.ethran.notable.io

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.pdf.PdfDocument
import androidx.compose.ui.geometry.Offset
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.PDFAnnotation
import com.artifex.mupdf.fitz.PDFDocument
import com.artifex.mupdf.fitz.PDFPage
import com.ethran.notable.data.db.AppDatabase
import com.ethran.notable.data.db.BookRepository
import com.ethran.notable.data.db.Notebook
import com.ethran.notable.data.db.Page
import com.ethran.notable.data.db.PageRepository
import com.ethran.notable.data.db.Stroke
import com.ethran.notable.data.model.SheetSize
import com.ethran.notable.editor.drawing.StrokeRenderer
import com.ethran.notable.editor.utils.Pen
import com.ethran.notable.testing.TestDatabaseFactory
import com.ethran.notable.testing.createAppRepositoryForTest
import com.ethran.notable.testing.testStroke
import com.ethran.notable.utils.AppResult
import com.ethran.notable.utils.DomainError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Writes a notebook's ink into a copy of its PDF, and reads that copy back. */
@RunWith(AndroidJUnit4::class)
class PdfInkExportTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val folder = File(context.cacheDir, "pdf-ink-test").apply { deleteRecursively(); mkdirs() }
    private val source = File(folder, "source.pdf")

    // Twice as wide as the PDF's pages, in points.
    private val sheet = SheetSize(1190, 1684)
    private lateinit var db: AppDatabase
    private lateinit var exporter: PdfInkExporter

    @Before
    fun setUp() {
        db = TestDatabaseFactory.createInMemory(context)
        val repository = createAppRepositoryForTest(context, db)
        val renderer = PageContentRenderer(context, PageRepository(db.pageDao()), repository)
        exporter = PdfInkExporter(context, repository.bookRepository, renderer, Dispatchers.IO)
        val pdf = PdfDocument()
        for (number in 1..3) {
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, number).create())
            page.canvas.drawText("Text of page $number", 72f, 72f, Paint().apply { textSize = 20f })
            pdf.finishPage(page)
        }
        source.outputStream().use { pdf.writeTo(it) }
        pdf.close()
    }

    @After
    fun tearDown() {
        db.close()
        val _ = folder.deleteRecursively()
    }

    private suspend fun seedNotebook(pages: List<Page>): String {
        val books = BookRepository(db.notebookDao(), db.pageDao())
        val book = Notebook()
        books.createEmpty(book)
        for (page in pages) {
            db.pageDao().create(page.copy(notebookId = book.id))
            books.addPage(book.id, page.id)
        }
        return book.id
    }

    private fun pdfPage(index: Int) = Page(background = source.path, backgroundType = "pdf$index", sheet = sheet)

    private fun <T> read(file: File, block: (PDFDocument) -> T): T {
        val document = Document.openDocument(file.path)
        try {
            return block(document as PDFDocument)
        } finally {
            document.destroy()
        }
    }

    private fun PDFDocument.annotations(page: Int) = (loadPage(page) as PDFPage).annotations.orEmpty().toList()

    private suspend fun export(bookId: String): Pair<File, String> {
        val before = folder.listFiles()!!.toSet()
        val message = (exporter.export(bookId, folder, "Book with ink") as AppResult.Success).data
        return (folder.listFiles()!!.toSet() - before).single() to message
    }

    @Test
    fun theCopy_hasTheInkAsAnnotations_andAllThatThePdfHad() = runBlocking {
        val pages = listOf(pdfPage(0), pdfPage(1), Page(sheet = sheet), pdfPage(2))
        val book = seedNotebook(pages)
        val red = testStroke(pages[0].id, x = 200f, y = 400f).copy(color = Color.RED, size = 6f)
        val marker = testStroke(pages[3].id, x = 20f, y = 1000f).copy(pen = Pen.MARKER)
        val besideThePdf = testStroke(pages[2].id)
        db.strokeDao().create(listOf(red, marker, besideThePdf))
        val original = source.readBytes()

        val (copy, message) = export(book)

        assertArrayEquals("the source is untouched", original, source.readBytes())
        assertArrayEquals("only added to", original, copy.readBytes().copyOf(original.size))
        assertTrue(message, "1 page(s)" in message)
        read(copy) { pdf ->
            assertEquals(3, pdf.countPages())
            for (number in 1..3) assertEquals("Text of page $number", pdf.loadPage(number - 1).toStructuredText().asText().trim())
            val ink = pdf.annotations(0).single()
            assertEquals(PDFAnnotation.TYPE_INK, ink.type)
            assertArrayEquals(floatArrayOf(1f, 0f, 0f), ink.color, 0.01f)
            assertEquals("half as wide in points", 3f, ink.borderWidth, 0.01f)
            val points = ink.inkList.single()
            assertEquals(red.points.size, points.size)
            for ((i, point) in points.withIndex()) {
                assertEquals("x of $i", red.points[i].x / 2, point.x, 0.05f)
                assertEquals("y of $i", red.points[i].y / 2, point.y, 0.05f)
            }
            assertEquals("a page without ink", 0, pdf.annotations(1).size)
            assertTrue("a marker lets the text through", pdf.annotations(2).single().opacity < 1f)
        }
        // And it is drawn there: at (110, 202) of the 595 points across.
        val drawn = renderPdfPageMuPdf(copy.path, pageIndex = 0, targetWidthPx = 1190, resolutionModifier = 1f)!!
        assertEquals("drawn", Color.RED, drawn.getPixel(220, 404))
    }

    @Test
    fun aRotatedPage_getsTheInkWhereItIsShown() = runBlocking {
        read(source) { pdf ->
            (pdf.loadPage(0) as PDFPage).getObject().put("Rotate", 90)
            pdf.save(source.path + ".rotated", "compress")
        }
        val _ = File(source.path + ".rotated").copyTo(source, overwrite = true)
        val _ = File(source.path + ".rotated").delete()
        val page = pdfPage(0).copy(sheet = SheetSize(1684, 1190))
        val book = seedNotebook(listOf(page))
        db.strokeDao().create(testStroke(page.id, x = 1400f, y = 300f).copy(color = Color.BLUE, size = 10f))

        val (copy, _) = export(book)

        val drawn = renderPdfPageMuPdf(copy.path, pageIndex = 0, targetWidthPx = 1684, resolutionModifier = 1f)!!
        assertEquals("lies on its side", 1684 to 1190, drawn.width to drawn.height)
        assertEquals("drawn", Color.BLUE, drawn.getPixel(1420, 304))
    }

    // Drawn by a stand-in: the BOOX pens run on ARM only, and tests must pass on an x86 emulator too.
    @Test
    fun aFountainPenStroke_keepsItsShape_alsoOnARotatedPage() = runBlocking {
        read(source) { pdf ->
            (pdf.loadPage(1) as PDFPage).getObject().put("Rotate", 90)
            pdf.save(source.path + ".rotated", "compress")
        }
        val _ = File(source.path + ".rotated").copyTo(source, overwrite = true)
        val pages = listOf(pdfPage(0), pdfPage(1).copy(sheet = SheetSize(1684, 1190)))
        val book = seedNotebook(pages)
        for (page in pages) db.strokeDao().create(testStroke(page.id, x = 200f, y = 400f).copy(pen = Pen.FOUNTAIN, color = Color.RED))
        // Thin at the left end, 80 high at the right one, where a line of the stroke's width would be 5 high.
        exporter.penRenderer = object : StrokeRenderer {
            override fun drawStroke(canvas: Canvas, stroke: Stroke, offset: Offset): AppResult<Unit, DomainError> {
                val wedge = Path().apply { moveTo(200f, 400f); lineTo(300f, 360f); quadTo(310f, 400f, 300f, 440f); close() }
                canvas.drawPath(wedge, Paint().apply { color = stroke.color })
                canvas.drawLine(300f, 500f, 400f, 500f, Paint().apply { strokeWidth = 20f })
                return AppResult.Success(Unit)
            }
        }

        val (copy, _) = export(book)

        for ((index, width) in listOf(0 to 1190, 1 to 1684)) {
            val drawn = renderPdfPageMuPdf(copy.path, pageIndex = index, targetWidthPx = width, resolutionModifier = 1f)!!
            assertEquals("the thick end of page $index", Color.RED, drawn.getPixel(295, 435))
            assertEquals("beside the thin end", Color.WHITE, drawn.getPixel(210, 420))
            assertEquals("a line", Color.RED, drawn.getPixel(350, 508))
            assertEquals("beside the line", Color.WHITE, drawn.getPixel(350, 515))
        }
        read(copy) { pdf -> assertEquals("still ink", PDFAnnotation.TYPE_INK, pdf.annotations(0).single().type) }
    }

    @Test
    fun aSecondExport_isAnotherFile_andAnotherNotebookHasNone() = runBlocking {
        val page = pdfPage(0)
        val book = seedNotebook(listOf(page))
        db.strokeDao().create(testStroke(page.id))
        val (first, _) = export(book)
        val content = first.readBytes()

        val (second, _) = export(book)

        assertEquals("Book with ink (2).pdf", second.name)
        assertArrayEquals("the first is kept", content, first.readBytes())
        val withoutPdf = exporter.export(seedNotebook(listOf(Page())), folder, "No PDF")
        assertTrue(withoutPdf is AppResult.Error)
        assertTrue("and makes no file", !File(folder, "No PDF.pdf").exists())
    }
}
