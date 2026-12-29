package com.ethran.notable.recognition

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ethran.notable.data.PageSaver
import com.ethran.notable.data.datastore.GlobalAppSettings
import com.ethran.notable.data.db.Notebook
import com.ethran.notable.data.db.Page
import com.ethran.notable.data.db.Stroke
import com.ethran.notable.testing.TestDatabaseFactory
import com.ethran.notable.testing.createAppRepositoryForTest
import com.ethran.notable.testing.createPersonalDatabaseForTest
import com.ethran.notable.testing.testStroke
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.milliseconds

@RunWith(AndroidJUnit4::class)
class PageTextUpdaterTest {

    private class FakeRecognizer : HandwritingRecognizer {
        override val isAvailable = true
        val read = mutableListOf<String>()
        var text: (List<Stroke>) -> String? = { "${it.size} strokes" }

        override suspend fun recognize(strokes: List<Stroke>, language: String): String? {
            read += strokes.firstOrNull()?.pageId ?: "blank"
            return text(strokes)
        }

        override suspend fun release() = Unit
    }

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = TestDatabaseFactory.createInMemory(context)
    private val personalDb = createPersonalDatabaseForTest(context)
    private val texts = personalDb.pageTextDao()
    private val repository = createAppRepositoryForTest(context, db)
    private val recognizer = FakeRecognizer()
    private val saves = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val pageSaver = mockk<PageSaver>().also { every { it.saves } returns saves }
    private val updater = PageTextUpdater(
        recognizer, { pageSaver }, repository, db, texts, CoroutineScope(Dispatchers.IO)
    )

    @Before
    fun setUp() = turn(on = false)

    @After
    fun tearDown() {
        turn(on = false)
        db.close()
        personalDb.close()
    }

    private fun turn(on: Boolean, language: String = "en_US") =
        GlobalAppSettings.updateInMemory { it.copy(recognizeHandwriting = on, recognitionLanguage = language) }

    private suspend fun seedPage(page: Page = Page()): String {
        db.pageDao().create(page)
        db.strokeDao().create(testStroke(page.id))
        return page.id
    }

    @Test
    fun onlyChangedPagesAreReadAgain() = runBlocking {
        val (first, second) = seedPage() to seedPage()
        updater.updateAll("en_US")
        assertEquals(setOf(first, second), recognizer.read.toSet())
        recognizer.read.clear()

        db.strokeDao().create(testStroke(second))
        repository.pageRepository.touchUpdatedAt(second)
        updater.updateAll("en_US")

        assertEquals(listOf(second), recognizer.read)
        assertEquals("1 strokes", texts.get(first)?.text)
        assertEquals("2 strokes", texts.get(second)?.text)
        assertEquals(ReadingState(), updater.state.value)
    }

    @Test
    fun aFailingEngine_isLeftAlone_andKeepsTheTextItRead() = runBlocking {
        val page = seedPage()
        updater.updateAll("en_US")
        repeat(5) { val _ = seedPage() }
        repository.pageRepository.touchUpdatedAt(page)
        recognizer.read.clear()
        recognizer.text = { null }

        updater.updateAll("en_US")

        assertEquals(3, recognizer.read.size)
        assertEquals("1 strokes", texts.get(page)?.text)
        assertEquals(3, updater.state.value.failed)
    }

    @Test
    fun itReadsWhenTurnedOn_afterASave_andAnewInAnotherLanguage() = runBlocking {
        val page = seedPage()
        val job = launch(Dispatchers.IO) { updater.keepUpdated(pause = 50.milliseconds) }
        suspend fun awaitReads(count: Int) = withTimeout(10_000) { while (recognizer.read.size < count) delay(20) }
        delay(300)
        assertEquals("off", 0, recognizer.read.size)

        turn(on = true)
        awaitReads(1)
        repository.pageRepository.touchUpdatedAt(page)
        val _ = saves.tryEmit(Unit)
        awaitReads(2)
        turn(on = true, language = "pl_PL")
        awaitReads(3)
        job.cancel()
    }

    @Test
    fun aSearchFindsAllWords_whereTheyAre() = runBlocking {
        val book = Notebook(title = "Shopping")
        repository.bookRepository.createEmpty(book)
        val pages = List(2) { Page(notebookId = book.id) }
        for (page in pages) {
            val _ = seedPage(page)
            repository.bookRepository.addPage(book.id, page.id)
        }
        val quickPage = seedPage()
        recognizer.text = { if (it[0].pageId == pages[0].id) "nothing" else "Oat\nmilk" }
        updater.updateAll("en_US")
        db.pageDao().delete(quickPage)

        val match = PageSearch(texts, repository, Dispatchers.IO).find("MILK oat").single()

        assertEquals(PageMatch(pages[1].id, book.id, "Shopping", 2, "Oat milk"), match)
    }
}
