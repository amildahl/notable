package com.ethran.notable.io.shared

import android.webkit.WebView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONTokener

/** The script, in the assets, that finds what a page shows. */
const val SHOWN_PAGE_SCRIPT = "shared/shown-page.js"

/**
 * The HTML of what this view shows, without what the page hides, or null if something lies over it.
 * [script] is the content of [SHOWN_PAGE_SCRIPT]. To be called on the main thread.
 */
suspend fun WebView.shownPage(script: String): String? {
    val result = CompletableDeferred<String?>()
    evaluateJavascript(script) { val _ = result.complete(it) }
    val json = result.await() ?: return null
    return withContext(Dispatchers.Default) { JSONTokener(json).nextValue() as? String }
}
