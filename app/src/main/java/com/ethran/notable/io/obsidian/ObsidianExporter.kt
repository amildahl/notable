package com.ethran.notable.io.obsidian

import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import com.ethran.notable.data.AppRepository
import com.ethran.notable.data.datastore.GlobalAppSettings
import com.ethran.notable.data.db.Page
import com.ethran.notable.data.db.getPageIndex
import com.ethran.notable.data.model.BackgroundType
import com.ethran.notable.data.personal.DiagramSourceDao
import com.ethran.notable.di.IoDispatcher
import com.ethran.notable.io.ExportTarget
import com.ethran.notable.io.PageContentRenderer
import com.ethran.notable.io.RenderTarget
import com.ethran.notable.io.pageFileName
import com.ethran.notable.io.sanitizeFileName
import com.ethran.notable.navigation.DeepLink
import com.ethran.notable.recognition.PageTextUpdater
import com.ethran.notable.utils.AppResult
import com.ethran.notable.utils.DomainError
import io.shipbook.shipbooksdk.ShipBook
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

/** The folder for the page images, inside the chosen one. */
private const val IMAGE_FOLDER = "attachments"

/** SQLite before Android 12 takes at most 999. */
private const val MAX_QUERY_IDS = 900

/** The properties come first in a note, so its start is enough to see whose it is. */
private const val NOTE_START_CHARS = 4096

/**
 * Exports a page or a notebook to a folder of Markdown notes, such as an Obsidian vault: a note with the recognized text
 * and an image of each page.
 *
 * The note is found again by the link in its `source` property, also after it was renamed within its folder, or the
 * notebook was. A note without that link is never written to.
 */
@Singleton
class ObsidianExporter @Inject constructor(
    private val appRepository: AppRepository,
    private val renderer: PageContentRenderer,
    private val pageTexts: PageTextUpdater,
    private val diagrams: DiagramSourceDao,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    private val log = ShipBook.getLogger("ObsidianExporter")

    // One export at a time: two of the same note would each write what the other did not see.
    private val mutex = Mutex()

    private class Content(val name: String, val note: ObsidianNote, val pages: List<Page>)

    /**
     * Exports to the folder in the settings, and returns what to tell the user. Edits have to be saved before. With
     * [onlyChanged], page images that are as new as their page are not drawn again.
     */
    suspend fun export(target: ExportTarget, onlyChanged: Boolean = false): AppResult<String, DomainError> =
        withContext(ioDispatcher) {
            val folder = GlobalAppSettings.current.obsidianFolder?.let(::File)
                ?: return@withContext failure("Choose the Obsidian folder in the settings first")
            // Not made anew: a vault that is gone was moved, or is on a card that is out.
            if (!folder.isDirectory) return@withContext failure("The Obsidian folder is missing: $folder")
            try {
                mutex.withLock {
                    val content = when (target) {
                        is ExportTarget.Book -> bookContent(target.bookId)
                        is ExportTarget.Page -> pageContent(target.pageId)
                    } ?: return@withLock failure("There is nothing to export")
                    for (page in content.pages) writeImage(File(folder, IMAGE_FOLDER), page, onlyChanged)
                    // Last, so that a note never refers to an image not there yet.
                    AppResult.Success("Exported to ${writeNote(folder, content).name}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                log.e("Obsidian export ran out of memory", e)
                failure("Not enough memory to export to Obsidian")
            } catch (e: Exception) {
                log.e("Obsidian export failed: ${e.message}", e)
                failure("Could not export to Obsidian: ${e.message}")
            }
        }

    private fun failure(message: String) = AppResult.Error(DomainError.FileError(message))

    private suspend fun bookContent(bookId: String): Content? {
        val book = appRepository.bookRepository.getById(bookId) ?: return null
        val byId = book.pageIds.chunked(MAX_QUERY_IDS)
            .flatMap { appRepository.pageRepository.getByIds(it) }.associateBy { it.id }
        val pages = book.pageIds.mapNotNull { byId[it] }
        if (pages.isEmpty()) return null
        val sections = pages.map { section(it, title = "Page ${book.getPageIndex(it.id) + 1}") }
        val note = ObsidianNote(isoTime(book.createdAt), isoTime(book.updatedAt), DeepLink.Book(bookId).toUri(), sections)
        return Content(sanitizeFileName(book.title), note, pages)
    }

    private suspend fun pageContent(pageId: String): Content? {
        val page = appRepository.pageRepository.getById(pageId) ?: return null
        val book = page.notebookId?.let { appRepository.bookRepository.getById(it) }
        val created = isoTime(page.createdAt)
        val name = if (book != null) pageFileName(book.title, book.getPageIndex(pageId) + 1)
        else "Quick page ${created.replace('T', ' ').replace(':', '-')}"
        val note = ObsidianNote(created, isoTime(page.updatedAt), DeepLink.Page(pageId).toUri(), listOf(section(page, null)))
        return Content(name, note, listOf(page))
    }

    private suspend fun section(page: Page, title: String?): ObsidianNote.Section {
        val sources = diagrams.getOfPage(page.id).associate { it.imageId to it.mermaid }
        // A diagram that was removed from the page keeps its source until the next start, for an undo.
        val mermaid = if (sources.isEmpty()) emptyList()
        else renderer.loadPageContent(page.id)?.images.orEmpty().mapNotNull { sources[it.id] }
        return ObsidianNote.Section(title, pageTexts.textOf(page).orEmpty(), mermaid, imageName(page))
    }

    /** Never changes, so that notes keep showing the image, and is unique, as Obsidian finds images by name alone. */
    private fun imageName(page: Page) = "notable-${page.id}.png"

    private suspend fun writeImage(folder: File, page: Page, onlyChanged: Boolean) {
        val _ = folder.mkdirs()
        val file = File(folder, imageName(page))
        // The image's file gets the time of what it shows, so that it can be told from an older one.
        val shown = maxOf(page.updatedAt.time, backgroundTime(page)) / 1000 * 1000
        if (onlyChanged && file.isFile && file.lastModified() == shown) return
        val bitmap = renderer.renderPageBitmap(page.id, RenderTarget.Full)
        try {
            replace(file) { new ->
                new.outputStream().buffered().use {
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException("no image of page ${page.id}")
                }
                val _ = new.setLastModified(shown)
            }
        } finally {
            bitmap.recycle()
        }
    }

    /** When the file that the page shows was changed, 0 if it shows none. A PDF can change under its notebook. */
    private fun backgroundTime(page: Page) =
        if (BackgroundType.fromKey(page.backgroundType) == BackgroundType.Native) 0L else File(page.background).lastModified()

    private fun writeNote(folder: File, content: Content): File {
        // These have a meaning in Obsidian's links.
        val name = content.name.replace(Regex("""[#^\[\]]"""), " ").trim().ifEmpty { "Notable" }
        val file = existingNote(folder, name, content.note.source)
            ?: generateSequence(1) { it + 1 }.map { File(folder, if (it == 1) "$name.md" else "$name $it.md") }
                .first { !it.exists() }
        val old = if (file.exists()) file.readText() else null
        val new = content.note.mergedInto(old)
        if (new != old) replace(file) { it.writeText(new) }
        return file
    }

    private fun existingNote(folder: File, name: String, source: String): File? {
        fun isIt(file: File) = file.isFile && sourceOfNote(startOf(file)) == source
        return File(folder, "$name.md").takeIf(::isIt)
            ?: folder.listFiles { file -> file.extension.equals("md", ignoreCase = true) }?.firstOrNull(::isIt)
    }

    private fun startOf(file: File): String = file.bufferedReader().use { reader ->
        val start = CharArray(NOTE_START_CHARS)
        val length = reader.read(start)
        if (length < 0) "" else String(start, 0, length)
    }

    /** Writes beside [file] and moves it there, so that the vault never has half a file, nor loses the old one. */
    private inline fun replace(file: File, write: (File) -> Unit) {
        // Obsidian ignores files that start with a dot.
        val new = File(file.parentFile, ".${file.name}.new")
        try {
            write(new)
            // The move can reach the disk before the text does: losing power in between would leave an empty note.
            RandomAccessFile(new, "rw").use { it.fd.sync() }
            if (!new.renameTo(file)) throw IOException("can't write ${file.name}")
        } finally {
            val _ = new.delete()
        }
    }
}

private fun isoTime(date: Date): String = DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(
    Instant.ofEpochMilli(date.time).atZone(ZoneId.systemDefault()).truncatedTo(ChronoUnit.SECONDS)
)

/** The path of the folder [tree] from the system's folder picker, or null if it is not on the device or its card. */
fun folderPath(tree: Uri): String? {
    if (tree.authority != "com.android.externalstorage.documents") return null
    val id = DocumentsContract.getTreeDocumentId(tree)
    val path = id.substringAfter(':', "")
    val root = when (val volume = id.substringBefore(':')) {
        "primary" -> Environment.getExternalStorageDirectory()
        "home" -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        else -> File("/storage", volume)
    }
    return File(root, path).path.trimEnd('/')
}
