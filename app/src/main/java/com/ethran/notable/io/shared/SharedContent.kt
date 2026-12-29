package com.ethran.notable.io.shared

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

/** What another app shared to Notable. */
sealed interface SharedContent {
    data class Pdf(val uri: Uri) : SharedContent
    data class Link(val url: String) : SharedContent

    /** A page that the user opened in Notable, as [html] of what it shows. */
    class ShownPage(val url: String, val html: String) : SharedContent

    /** Text without a link, which nothing is made of. */
    data object Text : SharedContent
}

/** What [intent] shares, or null if nothing that can be imported. */
fun sharedIn(intent: Intent): SharedContent? {
    if (intent.action != Intent.ACTION_SEND) return null
    // Reopened from recents: what started the task was already imported.
    if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
    return when (intent.type) {
        "application/pdf" ->
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(SharedContent::Pdf)

        "text/plain" -> linkIn(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty())?.let(SharedContent::Link)
            ?: SharedContent.Text

        else -> null
    }
}

private val WEB_LINK = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)

/** The first web link in [text]: many apps share it after the title, or in a sentence. */
internal fun linkIn(text: String): String? {
    val link = WEB_LINK.find(text)?.value?.trimEnd('.', ',', ';', ':', '!', '?', '\'') ?: return null
    // A closing bracket belongs to the link only if it opened in it, as in Wikipedia's.
    return if (link.endsWith(')') && '(' !in link) link.dropLast(1) else link
}
