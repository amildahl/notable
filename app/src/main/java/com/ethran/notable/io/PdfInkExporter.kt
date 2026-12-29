package com.ethran.notable.io

import android.content.Context
import android.graphics.Color
import androidx.annotation.VisibleForTesting
import com.artifex.mupdf.fitz.Buffer
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.Matrix
import com.artifex.mupdf.fitz.PDFAnnotation
import com.artifex.mupdf.fitz.PDFDocument
import com.artifex.mupdf.fitz.PDFPage
import com.artifex.mupdf.fitz.Point
import com.artifex.mupdf.fitz.Rect
import com.ethran.notable.data.db.BookRepository
import com.ethran.notable.data.db.PageWithData
import com.ethran.notable.data.db.Stroke
import com.ethran.notable.data.model.BackgroundType
import com.ethran.notable.di.IoDispatcher
import com.ethran.notable.editor.drawing.StrokeRenderer
import com.ethran.notable.editor.drawing.StrokeRenderers
import com.ethran.notable.editor.drawing.backgroundWidth
import com.ethran.notable.editor.utils.Pen
import com.ethran.notable.utils.AppResult
import com.ethran.notable.utils.DomainError
import dagger.hilt.android.qualifiers.ApplicationContext
import io.shipbook.shipbooksdk.ShipBook
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.zip.DeflaterOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

/** How much of a page shows through a marker. */
private const val MARKER_OPACITY = 0.5f

/** The pens whose strokes vary in width. The textured ones can't be drawn with shapes, and the others have one width. */
private val SHAPED_PENS = setOf(Pen.FOUNTAIN, Pen.BRUSH, Pen.CALLIGRAPHY)

/** The least part of its width that a stroke of a pressure-sensitive pen gets, however light. */
private const val LIGHTEST_STROKE = 0.25f

/**
 * Saves the ink of a notebook made from a PDF as ink annotations in a copy of that PDF: one annotation per stroke, so
 * other readers show it and can remove it, and the PDF's own content, its text too, stays as it is.
 *
 * An ink annotation has one width, the average one for a pressure-sensitive pen. For the pens that vary it, the
 * annotation also gets the shape that Notable draws, and that is what readers show.
 */
@Singleton
class PdfInkExporter @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val bookRepository: BookRepository,
    private val pageContentRenderer: PageContentRenderer,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    private val log = ShipBook.getLogger("PdfInkExporter")

    @VisibleForTesting
    internal var penRenderer: StrokeRenderer = StrokeRenderers.current

    /** What ends up in the copy: by index of the PDF's pages, the notebook pages with ink that show them. */
    private class InkedPages(val source: File, val byPdfPage: Map<Int, List<PageWithData>>, val leftOut: Int)

    /**
     * Writes the copy of [bookId]'s PDF to a new file in [folder], named after [name]. Returns what to tell the user.
     * No file that exists is ever written to.
     */
    suspend fun export(bookId: String, folder: File, name: String): AppResult<String, DomainError> =
        withContext(ioDispatcher) {
            val copy = File.createTempFile("inked", ".pdf", context.cacheDir)
            try {
                val pages = inkedPages(bookId)
                    ?: return@withContext failure("This notebook was not made from a PDF")
                if (!pages.source.canRead()) return@withContext failure("Can't read the PDF ${pages.source.name}")
                val missing = writeInkInto(pages.source.copyTo(copy, overwrite = true), pages.byPdfPage)
                val target = newFile(folder, name)
                copy.copyTo(target, overwrite = true) // the empty file just made
                val leftOut = pages.leftOut + missing
                val note = if (leftOut > 0) ". Left out: the ink of $leftOut page(s) that are not in the PDF" else ""
                AppResult.Success("Saved ${target.name}$note")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.e("Could not save the ink into a PDF: ${e.message}", e)
                failure("Error saving $name.pdf: ${e.message}")
            } finally {
                val _ = copy.delete()
            }
        }

    private fun failure(message: String) = AppResult.Error(DomainError.FileError(message))

    /** Null if no page of the notebook shows a PDF. If pages show several, the one that most of them show counts. */
    private suspend fun inkedPages(bookId: String): InkedPages? {
        val book = bookRepository.getById(bookId) ?: return null
        val sources = HashMap<String, Int>()
        val inked = mutableListOf<Triple<String?, Int, PageWithData>>()
        for (pageId in book.pageIds) {
            val data = pageContentRenderer.loadPageContent(pageId) ?: continue
            val background = pageContentRenderer.resolveExportBackgroundType(data) as? BackgroundType.Pdf
            val source = data.page.background.takeIf { background != null }
            if (source != null) sources[source] = (sources[source] ?: 0) + 1
            if (data.strokes.isNotEmpty()) inked += Triple(source, background?.page ?: -1, data)
        }
        val source = sources.maxByOrNull { it.value }?.key ?: return null
        val (onPdf, others) = inked.partition { it.first == source }
        return InkedPages(File(source), onPdf.groupBy({ it.second }, { it.third }), others.size)
    }

    /** Adds the ink to the PDF [file]. Returns how many of the pages the PDF does not have. */
    private fun writeInkInto(file: File, inkByPage: Map<Int, List<PageWithData>>): Int {
        val document = Document.openDocument(file.path)
        try {
            val pdf = document as? PDFDocument ?: throw IOException("not a PDF")
            if (pdf.needsPassword()) throw IOException("the PDF is protected by a password")
            val pageCount = pdf.countPages()
            for ((index, pages) in inkByPage) {
                if (index !in 0..<pageCount) continue
                val pdfPage = pdf.loadPage(index) as PDFPage
                try {
                    for (page in pages) addInk(pdf, pdfPage, page)
                } finally {
                    pdfPage.destroy()
                }
            }
            save(pdf, file)
            return inkByPage.filterKeys { it !in 0..<pageCount }.values.sumOf { it.size }
        } finally {
            document.destroy()
        }
    }

    /** Appends to the [file] if possible, which leaves all that was in it untouched. A damaged one is written anew. */
    private fun save(pdf: PDFDocument, file: File) {
        if (!pdf.hasUnsavedChanges()) return
        if (pdf.canBeSavedIncrementally()) {
            pdf.save(file.path, "incremental")
            return
        }
        val rewritten = File(file.path + ".new")
        try {
            pdf.save(rewritten.path, "compress")
            val _ = rewritten.copyTo(file, overwrite = true)
        } finally {
            val _ = rewritten.delete()
        }
    }

    private fun addInk(pdf: PDFDocument, pdfPage: PDFPage, page: PageWithData) {
        val bounds = pdfPage.bounds
        // The editor shows a PDF page as wide as the sheet.
        val scale = (bounds.x1 - bounds.x0) / backgroundWidth(page.page.sheet)
        // MuPDF counts from the top of the page as shown, the PDF itself mostly from the bottom, before a rotation.
        val toPdf = Matrix(scale, 0f, 0f, scale, bounds.x0, bounds.y0).concat(Matrix.Inverted(pdfPage.transform))
        val shaped = mutableListOf<Pair<PDFAnnotation, Stroke>>()
        for (stroke in page.strokes) {
            if (stroke.points.isEmpty()) continue
            val annotation = pdfPage.createAnnotation(PDFAnnotation.TYPE_INK)
            annotation.setInkList(arrayOf(inkPoints(stroke, scale, bounds.x0, bounds.y0)))
            annotation.setBorderWidth(strokeWidth(stroke) * scale)
            annotation.setColor(
                floatArrayOf(Color.red(stroke.color) / 255f, Color.green(stroke.color) / 255f, Color.blue(stroke.color) / 255f)
            )
            annotation.setOpacity(if (stroke.pen == Pen.MARKER) MARKER_OPACITY else Color.alpha(stroke.color) / 255f)
            annotation.setModificationDate(stroke.updatedAt)
            if (stroke.pen in SHAPED_PENS) shaped += annotation to stroke else annotation.destroy()
        }
        // Draws all the lines. One by one, each would take longer the more there are: seconds for a full page.
        val _ = pdfPage.update()
        for ((annotation, stroke) in shaped) {
            PdfStrokeShape.of(stroke, penRenderer, toPdf)?.let { showShape(pdf, annotation, it, stroke.color) }
            annotation.destroy()
        }
    }

    /** Replaces the line that MuPDF drew for the [annotation] by the [shape]. */
    private fun showShape(pdf: PDFDocument, annotation: PDFAnnotation, shape: PdfStrokeShape, color: Int) {
        val bounds = Rect(shape.bounds.left, shape.bounds.top, shape.bounds.right, shape.bounds.bottom)
        annotation.`object`.put("Rect", bounds)
        val appearance = annotation.`object`.get("AP").get("N")
        appearance.put("BBox", bounds)
        appearance.put("Matrix", Matrix.Identity())
        val opacity = pdf.newDictionary().apply {
            put("ca", Color.alpha(color) / 255f)
            put("CA", Color.alpha(color) / 255f)
        }
        val states = pdf.newDictionary().apply { put("Ink", opacity) }
        appearance.put("Resources", pdf.newDictionary().apply { put("ExtGState", states) })
        val rgb = listOf(Color.red(color), Color.green(color), Color.blue(color))
            .joinToString(" ") { String.format(Locale.ROOT, "%.3f", it / 255f) }
        val packed = ByteArrayOutputStream()
        DeflaterOutputStream(packed).use { it.write("/Ink gs $rgb rg $rgb RG\n${shape.operators}".toByteArray()) }
        val content = Buffer()
        content.writeBytes(packed.toByteArray())
        appearance.put("Filter", pdf.newName("FlateDecode"))
        appearance.writeRawStream(content)
    }

    private fun inkPoints(stroke: Stroke, scale: Float, left: Float, top: Float): Array<Point> {
        val points = stroke.points
        // A dot has to have two ends to be drawn.
        return Array(points.size.coerceAtLeast(2)) {
            val i = it.coerceAtMost(points.size - 1)
            Point(left + points.x(i) * scale + if (it > i) 0.01f else 0f, top + points.y(i) * scale)
        }
    }

    private fun strokeWidth(stroke: Stroke): Float {
        if (stroke.pen != Pen.FOUNTAIN && stroke.pen != Pen.BRUSH) return stroke.size
        var pressure = 0f
        for (i in stroke.points.indices) pressure += stroke.points.pressureOrOne(i)
        return stroke.size * (pressure / stroke.points.size).coerceIn(LIGHTEST_STROKE, 1f)
    }

    /** Makes an empty file in [folder] under the first free name: name.pdf, name (2).pdf and so on. */
    private fun newFile(folder: File, name: String): File {
        val _ = folder.mkdirs()
        return generateSequence(1) { it + 1 }
            .map { File(folder, if (it == 1) "$name.pdf" else "$name ($it).pdf") }
            .first { it.createNewFile() }
    }
}
