package com.ethran.notable.recognition

import com.ethran.notable.data.AppRepository
import com.ethran.notable.data.db.Notebook
import com.ethran.notable.data.db.getPageIndex
import com.ethran.notable.data.personal.PageTextDao
import com.ethran.notable.di.IoDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** A page whose handwriting has the searched words. [bookTitle] and [pageNumber] are null for a quick page. */
data class PageMatch(
    val pageId: String,
    val bookId: String?,
    val bookTitle: String?,
    val pageNumber: Int?,
    val snippet: String,
)

/** Finds pages by the text recognized on them. */
class PageSearch @Inject constructor(
    private val texts: PageTextDao,
    private val appRepository: AppRepository,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    /** The pages with all words of [query], in any order and case; the latest edited first. */
    suspend fun find(query: String): List<PageMatch> = withContext(ioDispatcher) {
        val words = query.split(BLANK).filter { it.isNotEmpty() }
        if (words.isEmpty()) return@withContext emptyList()
        val books = HashMap<String, Notebook?>()
        texts.getAll()
            .sortedByDescending { it.pageUpdatedAt }
            .mapNotNull { row -> snippet(row.text.replace(BLANK, " "), words)?.let { row.pageId to it } }
            .mapNotNull { (pageId, snippet) ->
                // The text of a deleted page is only removed at the next start.
                val page = appRepository.pageRepository.getById(pageId) ?: return@mapNotNull null
                val book = page.notebookId?.let { id -> books.getOrPut(id) { appRepository.bookRepository.getById(id) } }
                PageMatch(pageId, book?.id, book?.title, book?.getPageIndex(pageId)?.let { it + 1 }, snippet)
            }
    }

    private companion object {
        val BLANK = Regex("\\s+")
    }
}

/** How much text to show on each side of a match. */
private const val SNIPPET_MARGIN = 60

/** The part of [text] around the first of [words] in it, or null unless it has them all. */
internal fun snippet(text: String, words: List<String>): String? {
    val places = words.map { text.indexOf(it, ignoreCase = true) }
    if (places.any { it < 0 }) return null
    val first = places.min()
    val start = (first - SNIPPET_MARGIN).coerceAtLeast(0)
    val end = (first + SNIPPET_MARGIN).coerceAtMost(text.length)
    return (if (start > 0) "…" else "") + text.substring(start, end).trim() + if (end < text.length) "…" else ""
}
