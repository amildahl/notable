package com.ethran.notable.data.personal

import java.util.concurrent.CopyOnWriteArrayList

/**
 * Tells which strokes and images were made from which. Copies and the pieces of a trimmed stroke get new ids, so what is
 * kept beside the page under the old id has to follow them.
 */
object ContentCopies {
    enum class Kind {
        /** Pasted, duplicated, or on a copied page: something new. */
        COPY,

        /** What an eraser left of a stroke: still the same writing. */
        PIECE,
    }

    fun interface Listener {
        /**
         * Each pair is an id and that of what was made from it, now or soon on [toPageId]. Called on any thread, also in
         * the middle of an edit: don't wait here.
         */
        fun onCopied(toPageId: String, ids: List<Pair<String, String>>, kind: Kind)
    }

    private val listeners = CopyOnWriteArrayList<Listener>()

    fun addListener(listener: Listener) {
        val _ = listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: Listener) {
        val _ = listeners.remove(listener)
    }

    fun report(toPageId: String, ids: List<Pair<String, String>>, kind: Kind) {
        if (ids.isNotEmpty()) for (listener in listeners) listener.onCopied(toPageId, ids, kind)
    }
}
