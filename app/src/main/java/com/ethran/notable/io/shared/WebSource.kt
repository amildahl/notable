package com.ethran.notable.io.shared

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.UnknownServiceException
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

/** Gets what is at a web address. */
fun interface WebSource {
    /**
     * Writes it to [target]. Throws an [UnreadablePageException] if the server refuses, any other
     * [java.io.IOException] if it can't be reached.
     */
    fun download(url: String, maxBytes: Long, target: File): Download

    /** [url] is where it came from in the end, after any redirects. */
    data class Download(val url: String, val mimeType: String?, val charset: String?)
}

class HttpWebSource @Inject constructor() : WebSource {
    // Has no cookies: what a page shows a stranger is all that is read.
    private val client by lazy { OkHttpClient.Builder().callTimeout(60.seconds.toJavaDuration()).build() }

    override fun download(url: String, maxBytes: Long, target: File): WebSource.Download {
        // Android allows apps no unencrypted connections, and nearly all sites have the other kind.
        val request = Request.Builder().url(url.replace(Regex("^http:", RegexOption.IGNORE_CASE), "https:"))
            .header("User-Agent", "Mozilla/5.0 (Android; Tablet) Notable").build()
        try {
            client.newCall(request).execute().use { response ->
                when (response.code) {
                    in 200..299 -> Unit
                    401, 402, 403, 407 ->
                        throw UnreadablePageException("The site doesn't let Notable read this page. It may need a login", mayBeShown = true)
                    404, 410 -> throw UnreadablePageException("There is no page at this address")
                    else -> throw UnreadablePageException("The site answered with error ${response.code}")
                }
                val body = response.body
                target.outputStream().use { out ->
                    if (!body.byteStream().copyAtMost(out, maxBytes)) throw UnreadablePageException("This page is too large to import")
                }
                val type = body.contentType()
                return WebSource.Download(
                    response.request.url.toString(), type?.let { "${it.type}/${it.subtype}" }, type?.charset()?.name()
                )
            }
        } catch (_: UnknownServiceException) {
            throw UnreadablePageException("The site has no secure (https) connection")
        }
    }
}

/** False if there is more than [maxBytes]. */
private fun InputStream.copyAtMost(out: OutputStream, maxBytes: Long): Boolean {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0L
    while (true) {
        val count = read(buffer)
        if (count < 0) return true
        total += count
        if (total > maxBytes) return false
        out.write(buffer, 0, count)
    }
}

@Module
@InstallIn(SingletonComponent::class)
interface WebSourceModule {
    @Binds
    fun webSource(http: HttpWebSource): WebSource
}
