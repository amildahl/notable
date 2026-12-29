package com.ethran.notable.io.shared

import net.dankito.readability4j.Readability4J
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.safety.Safelist
import java.io.IOException
import java.net.URI

/**
 * A web page that no notebook can be made of; [message] is for the user. [mayBeShown] if the user might get to read it in
 * a browser, by signing in or because that runs its scripts.
 */
class UnreadablePageException(message: String, val mayBeShown: Boolean = false) : IOException(message)

/** The readable part of a web page. [body] has plain HTML only; the `src` of its images is a full address. */
class WebArticle(val title: String, val byline: String?, val url: String, val body: Element)

private const val NEEDS_LOGIN = "This page needs a login, so Notable can't read it"
private const val FOR_SUBSCRIBERS = "This article is for subscribers, so Notable can't import it"
private const val NO_ARTICLE = "No article was found on this page. It may need a login, or a browser to show it"

/** An article has at least this much text. Less is mostly a cookie notice, a teaser or a login page. */
private const val MIN_TEXT_LENGTH = 500

private val LOGIN_ADDRESS = Regex("""(^|[/._-])(log[-_]?in|sign[-_]?in|sso|oauth2?|accounts)([/._-]|$)""", RegexOption.IGNORE_CASE)
private val NOT_FREE = Regex(""""isAccessibleForFree"\s*:\s*"?false""", RegexOption.IGNORE_CASE)

/** Where pages that load images on scrolling keep the real address. */
private val LAZY_IMAGE_ATTRIBUTES = listOf("data-src", "data-original", "data-lazy-src")

private val KEPT_HTML: Safelist = Safelist.relaxed().addTags("figure", "figcaption", "hr", "section", "article")

/**
 * The article in [page], which was asked for at [requestedUrl]. Changes [page], whose base address is where it came from.
 *
 * Throws [UnreadablePageException] if there is none, or it is not for everyone: a page that says it is for subscribers
 * is left alone even if its text could be read, unless [page] is what the site [isShown] to the user, signed in or not.
 */
fun readArticle(page: Document, requestedUrl: String, isShown: Boolean = false): WebArticle {
    val url = page.baseUri()
    if (isLogin(url) && !isLogin(requestedUrl)) throw UnreadablePageException(NEEDS_LOGIN, mayBeShown = true)
    if (!isShown && page.select("script[type=application/ld+json]").any { NOT_FREE.containsMatchIn(it.data()) }) {
        throw UnreadablePageException(FOR_SUBSCRIBERS, mayBeShown = true)
    }
    showLazyImages(page)
    val asksForPassword = page.selectFirst("input[type=password]") != null

    val article = Readability4J(url, page).parse()
    val body = Jsoup.parseBodyFragment(Jsoup.clean(article.content.orEmpty(), url, KEPT_HTML), url).body()
    if (body.text().length < MIN_TEXT_LENGTH) {
        throw UnreadablePageException(if (asksForPassword) NEEDS_LOGIN else NO_ARTICLE, mayBeShown = true)
    }
    // There is nothing to follow a link with on the page.
    body.select("a").unwrap()
    val title = article.title?.takeIf { it.isNotBlank() } ?: URI(url).host
    body.select("h1").firstOrNull()?.let { if (it.text().trim() == title.trim()) it.remove() }
    return WebArticle(title.trim(), article.byline?.trim()?.takeIf { it.isNotEmpty() }, url, body)
}

private fun isLogin(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    return LOGIN_ADDRESS.containsMatchIn(uri.host.orEmpty()) || LOGIN_ADDRESS.containsMatchIn(uri.path.orEmpty())
}

private fun showLazyImages(page: Document) {
    for (image in page.select("img")) {
        val source = LAZY_IMAGE_ATTRIBUTES.map { image.attr(it) }.firstOrNull { it.isNotBlank() }
            ?: image.attr("srcset").substringBefore(',').trim().substringBefore(' ')
                .takeIf { it.isNotEmpty() && (image.attr("src").isBlank() || image.attr("src").startsWith("data:")) }
        if (source != null) image.attr("src", source)
    }
}
