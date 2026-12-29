package com.ethran.notable.data.personal

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.sqlite.db.SimpleSQLiteQuery
import com.ethran.notable.data.db.AppDatabase
import com.ethran.notable.di.ApplicationScope
import com.ethran.notable.utils.hasUsableStorage
import dagger.Lazy
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds
import io.shipbook.shipbooksdk.ShipBook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

/** What a personal feature does once per app start, after [PersonalData] has cleaned up. Bind it with `@IntoSet`. */
fun interface PersonalStartTask {
    suspend fun run()
}

/**
 * Starts the personal features once the app is shown and may use the storage. First removes the rows of
 * [PersonalDatabase] whose page, stroke or image is gone. That is done only then, before anything can be edited: later,
 * an undo could bring them back.
 */
@Singleton
class PersonalData @Inject constructor(
    @param:ApplicationContext private val context: Context,
    // Lazy: created at app start, maybe before there is storage access.
    private val appDatabase: Lazy<AppDatabase>,
    private val personalDatabase: Lazy<PersonalDatabase>,
    private val startTasks: Lazy<Set<@JvmSuppressWildcards PersonalStartTask>>,
    @param:ApplicationScope private val scope: CoroutineScope,
) : DefaultLifecycleObserver {
    private val log = ShipBook.getLogger("PersonalData")
    private var isStarted = false

    override fun onStart(owner: LifecycleOwner) {
        if (isStarted || !hasUsableStorage(context)) return
        isStarted = true
        scope.launch(Dispatchers.IO) {
            attempt("clean up") { cleanUp() }
            for (task in startTasks.get()) attempt("start ${task::class.simpleName}") { task.run() }
        }
    }

    // A failure here must not take the app down: the notes themselves don't need any of it.
    private suspend fun attempt(what: String, block: suspend () -> Unit) = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.e("Could not $what: ${e.message}", e)
    }

    internal suspend fun cleanUp() {
        val blocks = personalDatabase.get().strokeBlockDao()
        val texts = personalDatabase.get().pageTextDao()
        val diagrams = personalDatabase.get().diagramSourceDao()
        val strokesByPage = blocks.getAll().groupBy({ it.pageId }, { it.strokeId })
        val imagesByPage = diagrams.getAll().groupBy({ it.pageId }, { it.imageId })
        val textPages = texts.getAll().map { it.pageId }
        if (strokesByPage.isEmpty() && imagesByPage.isEmpty() && textPages.isEmpty()) return

        val pages = ids("SELECT id FROM Page")
        for (pageId in (strokesByPage.keys + imagesByPage.keys + textPages) - pages) {
            blocks.deletePage(pageId)
            texts.deletePage(pageId)
            diagrams.deletePage(pageId)
        }
        for ((pageId, strokeIds) in strokesByPage) {
            if (pageId !in pages) continue
            val gone = strokeIds - ids("SELECT id FROM Stroke WHERE pageId = ?", pageId)
            gone.chunked(MAX_QUERY_IDS).forEach { blocks.delete(it) }
        }
        for ((pageId, imageIds) in imagesByPage) {
            if (pageId !in pages) continue
            val gone = imageIds - ids("SELECT id FROM Image WHERE pageId = ?", pageId)
            gone.chunked(MAX_QUERY_IDS).forEach { diagrams.delete(it) }
        }
    }

    private fun ids(query: String, vararg arguments: String): Set<String> =
        appDatabase.get().query(SimpleSQLiteQuery(query, arguments)).use { cursor ->
            buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }

    private companion object {
        /** SQLite before Android 12 takes at most 999. */
        const val MAX_QUERY_IDS = 900
    }
}

@Module
@InstallIn(SingletonComponent::class)
interface PersonalStartModule {
    @Multibinds
    fun startTasks(): Set<@JvmSuppressWildcards PersonalStartTask>
}
