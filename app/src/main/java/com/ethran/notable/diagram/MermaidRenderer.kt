package com.ethran.notable.diagram

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.view.View.MeasureSpec
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import com.ethran.notable.utils.AppResult
import com.ethran.notable.utils.DomainError
import dagger.hilt.android.qualifiers.ApplicationContext
import io.shipbook.shipbooksdk.ShipBook
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds

/** What became of Mermaid source. */
sealed interface Rendering {
    class Drawn(val picture: Bitmap) : Rendering
    data class Invalid(val reason: String) : Rendering
}

/** Draws Mermaid source, on the device. An error means that nothing can be drawn here, whatever the source is. */
fun interface DiagramRenderer {
    suspend fun render(mermaid: String): AppResult<Rendering, DomainError>
}

private const val PAGE = "file:///android_asset/mermaid/render.html"

/** Mermaid's text is 16 pixels high, made for a computer screen. This gives about 3.5 mm on a 300 dpi tablet. */
private const val SCALE = 2.6
private const val MAX_SIDE = 3000

/** Mermaid lays the diagram out in a view of this size, which is never shown. */
private const val VIEW_SIDE = 2000

// Loading Mermaid alone takes seconds on a slow tablet.
private val TIME_LIMIT = 60.seconds

/** Runs the Mermaid in the app's assets in a WebView without network, made for one diagram and then removed. */
class MermaidRenderer @Inject constructor(@param:ApplicationContext private val context: Context) : DiagramRenderer {
    private val log = ShipBook.getLogger("MermaidRenderer")

    override suspend fun render(mermaid: String): AppResult<Rendering, DomainError> = withContext(Dispatchers.Main) {
        val result = CompletableDeferred<AppResult<Rendering, DomainError>>()
        val view = try {
            WebView(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The system's WebView is missing or being updated.
            log.e("No WebView: ${e.message}", e)
            return@withContext failure("Diagrams can't be drawn: this device has no working WebView")
        }
        try {
            view.start(mermaid, result)
            withTimeoutOrNull(TIME_LIMIT) { result.await() } ?: failure("Drawing the diagram took too long")
        } finally {
            view.destroy()
        }
    }

    @SuppressLint("SetJavaScriptEnabled") // Only the app's own page is ever loaded.
    private fun WebView.start(mermaid: String, result: CompletableDeferred<AppResult<Rendering, DomainError>>) {
        settings.javaScriptEnabled = true
        settings.blockNetworkLoads = true
        settings.allowContentAccess = false
        addJavascriptInterface(Answer(result), "app")
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                // As a JSON string, so that nothing in it can end the string and run as code.
                val source = JsonPrimitive(mermaid).toString().replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
                view.evaluateJavascript(
                    "typeof mermaid === 'undefined' ? 'missing' : (draw($source, $SCALE, $MAX_SIDE), 'started')"
                ) { state ->
                    if (state != "\"started\"") {
                        val _ = result.complete(failure("Diagrams can't be drawn: this device's WebView is too old"))
                    }
                }
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                val _ = result.complete(failure("Drawing the diagram failed"))
                return true
            }
        }
        val size = MeasureSpec.makeMeasureSpec(VIEW_SIDE, MeasureSpec.EXACTLY)
        measure(size, size)
        layout(0, 0, VIEW_SIDE, VIEW_SIDE)
        loadUrl(PAGE)
    }

    /** What the page calls, on a thread of the WebView. */
    private class Answer(private val result: CompletableDeferred<AppResult<Rendering, DomainError>>) {
        @JavascriptInterface
        fun onPicture(base64: String) {
            val bytes = Base64.decode(base64, Base64.DEFAULT)
            val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            val _ = result.complete(
                if (picture != null) AppResult.Success(Rendering.Drawn(picture)) else failure("Drawing the diagram failed")
            )
        }

        @JavascriptInterface
        fun onInvalid(reason: String) {
            val _ = result.complete(AppResult.Success(Rendering.Invalid(reason)))
        }
    }
}

private fun failure(message: String) = AppResult.Error(DomainError.DrawingError(message))
