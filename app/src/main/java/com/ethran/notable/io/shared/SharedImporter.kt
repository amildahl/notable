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
import org.jsoup.Jsoup
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

private const val DEFAULT_TITLE = "Shared PDF"
private const val MAX_PAGE_BYTES = 200_000_000L
private const val MAX_HTML_BYTES = 10_000_000L
private const val MAX_IMAGE_BYTES = 15_000_000L
private const val MAX_IMAGES = 60

/** Makes a new notebook of what another app shared. */
@Singleton
class SharedImporter @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val importEngine: ImportEngine,
    private val appRepository: AppRepository,
    private val web: WebSource,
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
                is SharedContent.Link -> importPage(content.url, folder)
                is SharedContent.ShownPage ->
                    importArticle(readArticle(Jsoup.parse(content.html, content.url), content.url, isShown = true), folder)

                SharedContent.Text -> Target.Failed("There is no web link in the shared text")
            }
        } catch (e: UnreadablePageException) {
            if (e.mayBeShown && content is SharedContent.Link) Target.WebPage(content.url, e.message.orEmpty())
            else Target.Failed(e.message.orEmpty())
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

    private suspend fun importPage(url: String, folder: File): Target {
        // Named so in case it is one, by which the importer knows it.
        val file = File(folder, "shared.pdf")
        val page = web.download(url, MAX_PAGE_BYTES, file)
        if (page.mimeType == "application/pdf") {
            val name = Uri.parse(page.url).lastPathSegment.orEmpty().removeSuffix(".pdf").ifBlank { DEFAULT_TITLE }
            return importPdf(file, name)
        }
        if (page.mimeType != null && "html" !in page.mimeType) {
            return Target.Failed("This link is no web page or PDF, but ${page.mimeType}")
        }
        if (file.length() > MAX_HTML_BYTES) return Target.Failed("This page is too large to import")
        return importArticle(readArticle(Jsoup.parse(file, page.charset, page.url), requestedUrl = url), folder)
    }

    private suspend fun importArticle(article: WebArticle, folder: File): Target {
        val pdf = File(folder, "${sanitizeFileName(article.title)}.pdf")
        writeArticlePdf(article, downloadImages(article, folder), pdf)
        return importPdf(pdf, article.title)
    }

    /** By their address. One that can't be had is no reason to do without the article. */
    private fun downloadImages(article: WebArticle, folder: File): Map<String, ByteArray> {
        val file = File(folder, "image")
        return article.body.select("img").map { it.absUrl("src") }.filter { it.startsWith("http") }.distinct()
            .take(MAX_IMAGES)
            .mapNotNull { url ->
                try {
                    val _ = web.download(url, MAX_IMAGE_BYTES, file)
                    articleImage(file)?.let { url to it }
                } catch (e: IOException) {
                    log.w("Left out an image: ${e.message}")
                    null
                }
            }.toMap()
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
