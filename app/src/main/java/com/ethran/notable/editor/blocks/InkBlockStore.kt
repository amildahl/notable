package com.ethran.notable.editor.blocks

import com.ethran.notable.data.personal.ContentCopies
import com.ethran.notable.data.personal.PersonalStartTask
import com.ethran.notable.data.personal.StrokeBlock
import com.ethran.notable.data.personal.StrokeBlockDao
import com.ethran.notable.di.ApplicationScope
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import io.shipbook.shipbooksdk.ShipBook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

/** Keeps [InkBlocks] in the personal database, and lets blocks follow the copies and pieces of their strokes. */
@Singleton
class InkBlockStore @Inject constructor(
    private val dao: StrokeBlockDao,
    @param:ApplicationScope private val scope: CoroutineScope,
) : PersonalStartTask, InkBlocks.Store, ContentCopies.Listener {
    private val log = ShipBook.getLogger("InkBlockStore")

    private class Change(val pageId: String, val blocks: Map<String, String?>)

    private val changes = Channel<Change>(Channel.UNLIMITED)

    override suspend fun run() {
        ContentCopies.addListener(this)
        InkBlocks.store = this
        InkBlocks.load(dao.getAll().associate { it.strokeId to it.blockId })
        val _ = scope.launch { for (change in changes) write(change) }
    }

    override fun save(pageId: String, changed: Map<String, String?>) {
        val _ = changes.trySend(Change(pageId, changed))
    }

    override fun onCopied(toPageId: String, ids: List<Pair<String, String>>, kind: ContentCopies.Kind) =
        InkBlocks.follow(toPageId, ids, areCopies = kind == ContentCopies.Kind.COPY)

    private suspend fun write(change: Change) = try {
        val grouped = change.blocks.mapNotNull { (strokeId, block) -> block?.let { StrokeBlock(strokeId, change.pageId, it) } }
        if (grouped.isNotEmpty()) dao.upsert(grouped)
        val ungrouped = change.blocks.filterValues { it == null }.keys
        ungrouped.chunked(MAX_QUERY_IDS).forEach { dao.delete(it) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.e("Could not save the blocks of ${change.blocks.size} strokes: ${e.message}", e)
    }

    private companion object {
        /** SQLite before Android 12 takes at most 999. */
        const val MAX_QUERY_IDS = 900
    }
}

@Module
@InstallIn(SingletonComponent::class)
interface InkBlockModule {
    @Binds
    @IntoSet
    fun startTask(store: InkBlockStore): PersonalStartTask
}
