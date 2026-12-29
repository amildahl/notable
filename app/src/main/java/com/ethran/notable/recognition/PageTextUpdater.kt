package com.ethran.notable.recognition

import androidx.compose.runtime.snapshotFlow
import androidx.sqlite.db.SimpleSQLiteQuery
import com.ethran.notable.data.AppRepository
import com.ethran.notable.data.PageSaver
import com.ethran.notable.data.datastore.GlobalAppSettings
import com.ethran.notable.data.db.AppDatabase
import com.ethran.notable.data.db.Page
import com.ethran.notable.data.personal.PageText
import com.ethran.notable.data.personal.PageTextDao
import com.ethran.notable.data.personal.PersonalStartTask
import com.ethran.notable.di.ApplicationScope
import dagger.Binds
import dagger.Lazy
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import io.shipbook.shipbooksdk.ShipBook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** How many pages are still to be read, and how many of them the engine failed on. */
data class ReadingState(val unread: Int = 0, val failed: Int = 0)

/**
 * Keeps the text of the pages up to date with their ink, while handwriting recognition is on.
 *
 * It reads pages once writing has stopped for a while, never during it: each save of an edit, which comes every few
 * seconds while there are any, stops the reading and starts the wait again. What is left when the app ends is read after
 * the next start.
 */
@Singleton
class PageTextUpdater @Inject constructor(
    private val recognizer: HandwritingRecognizer,
    private val pageSaver: Lazy<PageSaver>,
    private val appRepository: AppRepository,
    private val appDatabase: AppDatabase,
    private val texts: PageTextDao,
    @param:ApplicationScope private val scope: CoroutineScope,
) : PersonalStartTask {
    private val log = ShipBook.getLogger("PageTextUpdater")

    private val _state = MutableStateFlow(ReadingState())
    val state: StateFlow<ReadingState> = _state.asStateFlow()

    /** The version of each page that the engine failed on. It is not tried again until the page changes or a restart. */
    private val failed = ConcurrentHashMap<String, Long>()

    override suspend fun run() {
        if (!recognizer.isAvailable) return
        val _ = scope.launch { keepUpdated(PAUSE) }
    }

    internal suspend fun keepUpdated(pause: Duration) {
        val language = snapshotFlow {
            GlobalAppSettings.current.takeIf { it.recognizeHandwriting }?.recognitionLanguage
        }.distinctUntilChanged()
        var lastLanguage: String? = null
        combine(language, pageSaver.get().saves.onStart { emit(Unit) }) { current, _ -> current }.collectLatest {
            if (it == null) return@collectLatest
            if (lastLanguage != null && lastLanguage != it) {
                texts.clear()
                failed.clear()
            }
            lastLanguage = it
            delay(pause)
            updateAll(it)
        }
    }

    internal suspend fun updateAll(language: String) = try {
        var failuresInARow = 0
        var unread = outOfDatePages()
        while (true) {
            _state.value = ReadingState(unread.size, failed.size)
            // After a few failures the engine itself is the problem, not the page. The next edit tries again.
            val pageId = unread.firstOrNull()
            if (pageId == null || failuresInARow == MAX_FAILURES_IN_A_ROW) break
            failuresInARow = if (update(pageId, language)) 0 else failuresInARow + 1
            unread = unread.drop(1)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.e("Could not update the text of the pages: ${e.message}", e)
    } finally {
        withContext(NonCancellable) { recognizer.release() }
    }

    /**
     * The text of [page] as saved, for an export, read now if it is out of date. Null if there is none that is up to
     * date, and none can be read; an older one if the engine failed.
     */
    suspend fun textOf(page: Page): String? {
        val settings = GlobalAppSettings.current
        val known = texts.get(page.id)
        if (known != null && known.pageUpdatedAt >= page.updatedAt.time) return known.text
        if (!settings.recognizeHandwriting || !recognizer.isAvailable) return null
        val _ = update(page.id, settings.recognitionLanguage)
        return texts.get(page.id)?.text
    }

    /** The latest edited first. */
    private suspend fun outOfDatePages(): List<String> {
        val read = texts.getAll().associate { it.pageId to it.pageUpdatedAt }
        return appDatabase.query(SimpleSQLiteQuery("SELECT id, updatedAt FROM Page ORDER BY updatedAt DESC")).use {
            buildList {
                while (it.moveToNext()) {
                    val (id, updatedAt) = it.getString(0) to it.getLong(1)
                    if ((read[id] ?: Long.MIN_VALUE) < updatedAt && failed[id] != updatedAt) add(id)
                }
            }
        }
    }

    /** False if the engine failed. */
    private suspend fun update(pageId: String, language: String): Boolean {
        // The time is read with the strokes: ink added from now on leaves the text out of date.
        val data = appRepository.pageRepository.getWithDataById(pageId) ?: return true
        val updatedAt = data.page.updatedAt.time
        val text = recognizer.recognize(data.strokes, language)
        if (text == null) {
            failed[pageId] = updatedAt
            return false
        }
        val _ = failed.remove(pageId)
        texts.upsert(PageText(pageId, text, updatedAt))
        return true
    }

    private companion object {
        /** How long after the last save writing counts as stopped. The save itself comes a few seconds after it. */
        val PAUSE = 5.seconds

        const val MAX_FAILURES_IN_A_ROW = 3
    }
}

@Module
@InstallIn(SingletonComponent::class)
interface PageTextUpdaterModule {
    @Binds
    @IntoSet
    fun startTask(updater: PageTextUpdater): PersonalStartTask
}
