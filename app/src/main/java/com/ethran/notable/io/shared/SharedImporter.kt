package com.ethran.notable.io.shared

import android.content.Context
import android.net.Uri
import com.ethran.notable.data.AppRepository
import com.ethran.notable.di.ApplicationScope
import com.ethran.notable.io.ImportEngine
import com.ethran.notable.io.ImportOptions
import com.ethran.notable.io.getDisplayName
import com.ethran.notable.io.sanitizeFileName
import com.ethran.notable.navigation.DeepLinkResolver.Target
import com.ethran.notable.utils.fold
import dagger.hilt.android.qualifiers.ApplicationContext
import io.shipbook.shipbooksdk.ShipBook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

private const val DEFAULT_TITLE = "Shared PDF"

/** Makes a new notebook of what another app shared. */
@Singleton
class SharedImporter @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val importEngine: ImportEngine,
    private val appRepository: AppRepository,
    @param:ApplicationScope private val applicationScope: CoroutineScope,
) {
    private val log = ShipBook.getLogger("SharedImporter")

    /** Returns the new notebook's first page, or why there is none. Goes on if the activity is recreated. */
    suspend fun import(content: SharedContent): Target = applicationScope.async(Dispatchers.IO) {
        val folder = File(context.cacheDir, "shared/${UUID.randomUUID()}")
        try {
            val _ = folder.mkdirs()
            when (content) {
                is SharedContent.Pdf -> importPdf(content.uri, folder)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.e("Could not import what was shared: ${e.message}", e)
            Target.Failed("Import failed: ${e.message}")
        } finally {
            val _ = folder.deleteRecursively()
        }
    }.await()

    private suspend fun importPdf(uri: Uri, folder: File): Target {
        val title = getDisplayName(context, uri)?.let { if (it.endsWith(".pdf", ignoreCase = true)) it.dropLast(4) else it }
            ?: DEFAULT_TITLE
        // The importer wants to keep access to a file it is given, which what is shared does not allow.
        val pdf = File(folder, "${sanitizeFileName(title)}.pdf")
        val input = context.contentResolver.openInputStream(uri) ?: throw FileNotFoundException("the file is gone")
        input.use { from -> pdf.outputStream().use { val _ = from.copyTo(it) } }
        return importPdf(pdf, title)
    }

    /** [pdf] is copied into the library. */
    private suspend fun importPdf(pdf: File, title: String): Target =
        importEngine.import(Uri.fromFile(pdf), ImportOptions(bookTitle = title)).fold(
            onSuccess = { pageIds ->
                val pageId = pageIds.first()
                Target.Editor(pageId, appRepository.pageRepository.getById(pageId)?.notebookId)
            },
            onError = { Target.Failed("Import failed: ${it.userMessage}") },
        )
}
