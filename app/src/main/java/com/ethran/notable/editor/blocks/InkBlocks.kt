package com.ethran.notable.editor.blocks

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.ethran.notable.data.db.Stroke
import com.ethran.notable.editor.state.Operation
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Which strokes belong together as an ink block. Holding a finger on any of a block's strokes selects them all.
 *
 * All of them are in memory, since a finger that holds a stroke can't wait for the database; [InkBlockStore] reads and
 * writes them. Strokes keep their block when they are erased, so that an undo brings it back too.
 */
object InkBlocks {
    /** Saves that each stroke is now in the block given for it, or in none, in the order of the calls. */
    fun interface Store {
        fun save(pageId: String, changed: Map<String, String?>)
    }

    @Volatile
    internal var store: Store? = null

    private val blockByStroke = ConcurrentHashMap<String, String>()

    /** Changes with every group and ungroup: reading it lets the UI follow them. */
    var version by mutableIntStateOf(0)
        private set

    fun blockOf(strokeId: String): String? = blockByStroke[strokeId]

    /** The block that all [strokes] are in, if it is the same. */
    fun commonBlock(strokes: List<Stroke>): String? {
        val block = blockOf(strokes.firstOrNull()?.id ?: return null)
        return block?.takeIf { strokes.all { stroke -> blockOf(stroke.id) == it } }
    }

    /** Makes the strokes one block, taking them out of those they are in. Returns the operation that undoes it. */
    fun group(pageId: String, strokeIds: List<String>): Operation {
        val block = newBlockId()
        return change(pageId, strokeIds.associateWith { block })
    }

    /** Takes the strokes out of their blocks. Returns the operation that undoes it. */
    fun ungroup(pageId: String, strokeIds: List<String>): Operation =
        change(pageId, strokeIds.associateWith { null })

    private fun change(pageId: String, blocks: Map<String, String?>): Operation {
        val before = blocks.mapValues { blockOf(it.key) }
        set(pageId, blocks)
        return Operation.Beside { change(pageId, before) }
    }

    private fun set(pageId: String, blocks: Map<String, String?>) {
        for ((strokeId, block) in blocks) {
            if (block != null) blockByStroke[strokeId] = block else blockByStroke -= strokeId
        }
        store?.save(pageId, blocks)
        version++
    }

    /** Strokes were made from others ([ids]: from, to). Pieces stay in the block; the copy of one is a new block. */
    internal fun follow(pageId: String, ids: List<Pair<String, String>>, areCopies: Boolean) {
        val copies = HashMap<String, String>()
        val blocks = HashMap<String, String?>()
        for ((from, to) in ids) {
            val block = blockOf(from) ?: continue
            blocks[to] = if (areCopies) copies.getOrPut(block, ::newBlockId) else block
        }
        if (blocks.isNotEmpty()) set(pageId, blocks)
    }

    /** Adds what is stored. A stroke grouped meanwhile stays where it is. */
    internal fun load(stored: Map<String, String>) {
        for ((strokeId, block) in stored) {
            val _ = blockByStroke.putIfAbsent(strokeId, block)
        }
        version++
    }

    internal fun clearForTest() = blockByStroke.clear()

    private fun newBlockId() = UUID.randomUUID().toString()
}
