package com.ethran.notable.io

import com.ethran.notable.io.shared.UnreadablePageException
import com.ethran.notable.io.shared.linkIn
import com.ethran.notable.io.shared.readArticle
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WebArticleTest {
    private val url = "https://example.com/news/ink"
    private val paragraph = "<p>" + "E-ink pages are pleasant to read, and to write on, for hours on end. ".repeat(6) + "</p>"

    private fun page(content: String, head: String = "") = """
        <html><head><title>About ink | Example</title><meta property="og:title" content="About ink">$head</head><body>
        <nav><ul><li><a href="/a">Home</a></li><li><a href="/b">Subscribe now</a></li></ul></nav>
        <div class="article"><article>$content</article></div>
        <footer>All rights reserved</footer></body></html>
    """.trimIndent()

    private fun read(html: String, from: String = url) = readArticle(Jsoup.parse(html, from), requestedUrl = url)

    private fun reason(html: String, from: String = url) =
        assertThrows(UnreadablePageException::class.java) { read(html, from) }.message!!

    @Test
    fun `the article is kept, without what surrounds it and scripts`() {
        val image = """<figure><img src="data:image/gif;base64,x" data-src="/img/pen.jpg" onerror="x()"></figure>"""
        val article = read(page("$paragraph<script>track()</script>$paragraph$image<h2>Pens</h2>$paragraph$paragraph"))

        val html = article.body.html()
        assertEquals("About ink", article.title.substringBefore(" |"))
        assertEquals(4, article.body.select("p").count { "pleasant to read" in it.text() })
        assertEquals("https://example.com/img/pen.jpg", article.body.select("img").single().absUrl("src"))
        assertTrue("Pens" in html)
        for (other in listOf("track()", "onerror", "Subscribe", "rights reserved")) assertFalse(other, other in html)
    }

    @Test
    fun `a page behind a login or for subscribers is refused, with the reason`() {
        val login = page("<form><input name=user><input type=password></form><p>Welcome back.</p>")
        assertTrue("login" in reason(login))
        assertTrue("login" in reason(page(paragraph.repeat(4)), from = "https://example.com/users/sign_in?next=ink"))
        assertTrue("No article" in reason(page("<p>Enable JavaScript</p>")))
        // The text is all there, but not meant to be read for free.
        val paid = page(paragraph.repeat(4), """<script type="application/ld+json">{"isAccessibleForFree": "False"}</script>""")
        assertTrue("subscribers" in reason(paid))
    }

    @Test
    fun `an article about logins is no login page`() {
        val about = "https://example.com/blog/sign-in-with-ink"
        val article = readArticle(Jsoup.parse(page(paragraph.repeat(4)), about), requestedUrl = about)
        assertTrue("pleasant" in article.body.text())
    }

    @Test
    fun `the link is found in what apps share`() {
        assertEquals("https://a.org/x?y=1", linkIn("Read this: https://a.org/x?y=1."))
        assertEquals("https://en.wikipedia.org/wiki/Ink_(film)", linkIn("Ink\nhttps://en.wikipedia.org/wiki/Ink_(film)"))
        assertEquals("http://a.org/x", linkIn("a page (http://a.org/x)"))
        assertEquals(null, linkIn("no link, only a.org"))
    }
}
