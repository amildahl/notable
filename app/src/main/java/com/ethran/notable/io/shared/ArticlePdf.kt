package com.ethran.notable.io.shared

import com.artifex.mupdf.fitz.Buffer
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.DocumentWriter
import com.artifex.mupdf.fitz.Matrix
import com.artifex.mupdf.fitz.Rect
import com.artifex.mupdf.fitz.Story
import com.artifex.mupdf.fitz.TreeArchive
import org.jsoup.nodes.Element
import java.io.File
import java.io.IOException

/** In points: the proportions of most BOOX screens, 3 to 4, with the most room for notes on the right. */
private val PAGE = Rect(0f, 0f, 595f, 794f)
private val TEXT_AREA = Rect(54f, 60f, 430f, 730f)

private const val FONT_SIZE = 12.5f

private const val MAX_PAGES = 500

private val STYLE = """
    body { font-family: serif; line-height: 1.45; }
    h1 { font-size: 1.6em; line-height: 1.2; margin: 0 0 0.4em 0; }
    h2 { font-size: 1.3em; } h3 { font-size: 1.1em; }
    p { margin: 0 0 0.7em 0; }
    p.source { font-family: sans-serif; font-size: 0.75em; margin-bottom: 2em; }
    pre, code { font-family: monospace; font-size: 0.85em; }
    blockquote { margin: 0 0 0.7em 1.5em; font-style: italic; }
    figcaption { font-size: 0.8em; font-style: italic; margin-bottom: 1em; }
""".trimIndent()

/**
 * Lays [article] out as the PDF [target], as text, not as an image of it. [images] has the JPEG files by the `src` of
 * the article's images; the others are left out.
 */
fun writeArticlePdf(article: WebArticle, images: Map<String, ByteArray>, target: File) {
    val archive = TreeArchive()
    val names = images.keys.withIndex().associate { (i, source) -> source to "image$i.jpg" }
    for ((source, bytes) in images) {
        val buffer = Buffer()
        buffer.writeBytes(bytes)
        archive.add(names.getValue(source), buffer)
    }
    val story = Story(articleHtml(article, names), STYLE, FONT_SIZE, archive)
    val whole = File(target.path + ".whole")
    val writer = DocumentWriter(whole.path, "pdf", "")
    try {
        var pages = 0
        do {
            if (++pages > MAX_PAGES) throw IOException("the article is too long")
            val hasMore = story.place(TEXT_AREA, Rect())
            val device = writer.beginPage(PAGE)
            story.draw(device, Matrix.Identity())
            writer.endPage()
        } while (hasMore)
        writer.close()
    } finally {
        writer.destroy()
        story.destroy()
        archive.destroy()
    }
    dropUnusedGlyphs(whole, target)
}

/**
 * The writer puts in whole fonts. MuPDF can't reduce its font for Chinese, Japanese and Korean: an article with a single
 * such character takes 20 MB.
 */
private fun dropUnusedGlyphs(whole: File, target: File) {
    val document = Document.openDocument(whole.path)
    try {
        val pdf = document.asPDF()
        pdf.subsetFonts()
        pdf.save(target.path, "garbage,compress")
    } finally {
        document.destroy()
        val _ = whole.delete()
    }
}

private fun articleHtml(article: WebArticle, imageNames: Map<String, String>): String {
    val content = article.body.clone()
    for (image in content.select("img")) {
        val name = imageNames[image.absUrl("src")]
        if (name == null) image.remove()
        else image.clearAttributes().attr("src", name)
    }
    val source = Element("p").addClass("source").text(listOfNotNull(article.byline, article.url).joinToString(" · "))
    val page = Element("body").appendChild(Element("h1").text(article.title)).appendChild(source)
    for (node in content.childNodesCopy()) page.appendChild(node)
    return "<html>${page.outerHtml()}</html>"
}
