package com.ethran.notable.diagram

import com.ethran.notable.data.personal.ContentCopies
import com.ethran.notable.data.personal.DiagramSource
import com.ethran.notable.data.personal.DiagramSourceDao
import com.ethran.notable.data.personal.PersonalStartTask
import com.ethran.notable.di.ApplicationScope
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import io.shipbook.shipbooksdk.ShipBook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException

/**
 * The Mermaid source of the images that were made of sketches. In memory too, as every copy of a stroke or an image asks
 * for it. A deleted image keeps its source, so that an undo brings it back with it.
 */
@Singleton
class DiagramSources @Inject constructor(
    private val dao: DiagramSourceDao,
    @param:ApplicationScope private val scope: CoroutineScope,
) : PersonalStartTask, ContentCopies.Listener {
    private val log = ShipBook.getLogger("DiagramSources")
    private val sources = ConcurrentHashMap<String, String>()

    override suspend fun run() {
        ContentCopies.addListener(this)
        for (row in dao.getAll()) {
            val _ = sources.putIfAbsent(row.imageId, row.mermaid)
        }
    }

    /** The source that the image was drawn from, or null if it is no diagram. */
    fun of(imageId: String): String? = sources[imageId]

    suspend fun add(imageId: String, pageId: String, mermaid: String) = add(listOf(DiagramSource(imageId, pageId, mermaid)))

    private suspend fun add(rows: List<DiagramSource>) {
        for (row in rows) sources[row.imageId] = row.mermaid
        dao.upsert(rows)
    }

    override fun onCopied(toPageId: String, ids: List<Pair<String, String>>, kind: ContentCopies.Kind) {
        val rows = ids.mapNotNull { (from, to) -> of(from)?.let { DiagramSource(to, toPageId, it) } }
        if (rows.isEmpty()) return
        val _ = scope.launch {
            try {
                add(rows)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.e("Could not keep the source of ${rows.size} copied diagrams: ${e.message}", e)
            }
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
interface DiagramSourcesModule {
    @Binds
    @IntoSet
    fun startTask(sources: DiagramSources): PersonalStartTask
}
