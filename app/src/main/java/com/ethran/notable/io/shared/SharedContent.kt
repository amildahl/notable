package com.ethran.notable.io.shared

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat

/** What another app shared to Notable. */
sealed interface SharedContent {
    data class Pdf(val uri: Uri) : SharedContent
}

/** What [intent] shares, or null if nothing that can be imported. */
fun sharedIn(intent: Intent): SharedContent? {
    if (intent.action != Intent.ACTION_SEND) return null
    // Reopened from recents: what started the task was already imported.
    if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return null
    if (intent.type != "application/pdf") return null
    return IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let(SharedContent::Pdf)
}
