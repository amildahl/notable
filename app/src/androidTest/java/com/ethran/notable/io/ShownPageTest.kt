package com.ethran.notable.io

import android.content.Context
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ethran.notable.io.shared.SHOWN_PAGE_SCRIPT
import com.ethran.notable.io.shared.readArticle
import com.ethran.notable.io.shared.shownPage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

private const val URL = "https://example.com/ink"

/** What is imported of a page open in the app: all that the user can see of it, and nothing that the site hides. */
@RunWith(AndroidJUnit4::class)
class ShownPageTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun shown(html: String): String? = runBlocking {
        withTimeout(20_000) {
            withContext(Dispatchers.Main) {
                val view = WebView(context)
                try {
                    val loaded = CompletableDeferred<Unit>()
                    view.settings.javaScriptEnabled = true
                    view.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String) { val _ = loaded.complete(Unit) }
                    }
                    val width = View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY)
                    val height = View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY)
                    view.measure(width, height)
                    view.layout(0, 0, 1000, 1200)
                    view.loadDataWithBaseURL(URL, html, "text/html", "UTF-8", null)
                    loaded.await()
                    view.shownPage(context.assets.open(SHOWN_PAGE_SCRIPT).bufferedReader().use { it.readText() })
                } finally {
                    view.destroy()
                }
            }
        }
    }

    /** The marks, as `[a]`, of the paragraphs that are kept. */
    private fun marks(html: String): String =
        Regex("""\[\w+]""").findAll(Jsoup.parse(shown(html)!!).text()).joinToString("") { it.value }

    private fun paragraph(mark: String) = "<p>[$mark] ${"A pen lays down ink as it moves. ".repeat(12)}</p>"

    @Test
    fun anArticleBuiltByAScript_isReadToItsEnd() {
        val html = """<html><head><title>Ink</title></head><body><script>
            document.body.innerHTML = '<article>${paragraph("first").repeat(30)}<ink-note></ink-note>${paragraph("last")}</article>';
            document.querySelector('ink-note').attachShadow({mode: 'open'}).innerHTML = '${paragraph("shadow")}';
            </script></body></html>"""

        val article = readArticle(Jsoup.parse(shown(html)!!, URL), URL, isShown = true)

        assertEquals("Ink", article.title)
        val text = article.body.text()
        assertEquals(30, Regex("""\[first]""").findAll(text).count())
        assertEquals("in order", true, text.indexOf("[shadow]") in 1 until text.indexOf("[last]"))
    }

    @Test
    fun anArticleInABoxThatScrolls_isReadToItsEnd() = assertEquals(
        "[a][b][c][d]",
        marks(
            "<body style='margin:0;overflow:hidden'><div style='position:fixed;top:0;bottom:0;overflow-y:auto'>" +
                    "${paragraph("a")}<div style='height:5000px'></div>${paragraph("b")}" +
                    "<div style='overflow-x:hidden'>${paragraph("c")}</div>${paragraph("d")}</div></body>"
        ),
    )

    @Test
    fun whatTheSiteHides_isLeftOut() {
        val hidden = listOf(
            "display:none", "visibility:hidden", "opacity:0", "filter:blur(5px)", "height:0;overflow:hidden",
            "position:absolute;left:-9999px;width:500px",
        ).joinToString("") { "<div style='$it'>${paragraph("hidden")}</div>" }
        assertEquals("[a][b]", marks("<body>${paragraph("a")}$hidden${paragraph("b")}</body>"))
        assertEquals(
            "cut off after the teaser", "[a][b]",
            marks("<body><div style='max-height:400px;overflow:hidden'>${paragraph("a")}<div style='height:400px'></div>${paragraph("cut")}</div>${paragraph("b")}</body>"),
        )
        assertEquals(
            "a page that can't be scrolled", "[a]",
            marks("<body style='overflow:hidden'>${paragraph("a")}<div style='height:3000px'></div>${paragraph("below")}</body>"),
        )
    }

    @Test
    fun aPageUnderAnOverlay_isNotRead() = assertNull(
        shown("<body>${paragraph("a").repeat(30)}<div style='position:fixed;top:0;left:0;right:0;bottom:0;background:white'>Subscribe</div></body>")
    )
}
