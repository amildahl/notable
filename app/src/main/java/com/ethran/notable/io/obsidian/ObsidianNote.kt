package com.ethran.notable.io.obsidian

/** What an export writes into its note. The times are in ISO format, and [source] is the `notable://` link. */
data class ObsidianNote(val created: String, val updated: String, val source: String, val sections: List<Section>) {
    /** One page: its [image]'s file name, and what is known of it as text. No [title] if it is the only one. */
    data class Section(val title: String?, val text: String, val mermaid: List<String>, val image: String)
}

// Obsidian comments: shown while editing, hidden while reading.
private const val BEGIN = "%% notable: written by the app, replaced at each export. Write above or below. %%"
private const val END = "%% notable: end %%"

private val FRONTMATTER = Regex("""\A---[ \t]*\r?\n(.*?)^---[ \t]*(?:\r?\n|\z)""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.MULTILINE))

/** The `source` in the frontmatter of the note [text], or null if it has none. */
fun sourceOfNote(text: String): String? {
    val frontmatter = FRONTMATTER.find(text)?.groupValues?.get(1) ?: return null
    return frontmatter.lineSequence().firstOrNull { it.startsWith("source:") }
        ?.removePrefix("source:")?.trim()?.trim('"', '\'')
}

/**
 * The note's text, given the [existing] one, if any. Of that, only the part between the two marks and the three
 * properties of the export are replaced. If the marks are gone, the export goes below everything.
 */
fun ObsidianNote.mergedInto(existing: String?): String {
    val generated = lines(BEGIN, "", body(), END)
    if (existing == null) return lines(newFrontmatter(), generated, "")

    val end = existing.lastIndexOf(END)
    val begin = if (end >= 0) existing.lastIndexOf(BEGIN, end) else -1
    val merged = if (begin >= 0) existing.replaceRange(begin, end + END.length, generated)
    else lines(existing.trimEnd(), "", generated, "")
    return withProperties(merged)
}

private fun ObsidianNote.properties() = listOf("created: $created", "updated: $updated", "source: $source")

private fun ObsidianNote.newFrontmatter() = lines("---", *properties().toTypedArray(), "---", "")

private fun ObsidianNote.withProperties(note: String): String {
    val lines = FRONTMATTER.find(note)?.groups?.get(1) ?: return lines(newFrontmatter(), note)
    val missing = properties().toMutableList()
    val kept = lines.value.lines().dropLast(1).map { line ->
        val own = missing.firstOrNull { line.startsWith(it.substringBefore(' ')) }
        if (own != null) missing -= own
        own ?: line
    }
    return note.replaceRange(lines.range, (kept + missing).joinToString("\n", postfix = "\n"))
}

private fun ObsidianNote.body() = buildString {
    for (section in sections) {
        if (section.title != null) appendLine("## ${section.title}").appendLine()
        // Two percent signs would start a comment, or even pass for the end mark.
        if (section.text.isNotBlank()) appendLine(section.text.trim().replace("%%", "% %")).appendLine()
        for (source in section.mermaid) appendLine("```mermaid").appendLine(source.trim()).appendLine("```").appendLine()
        appendLine("![[${section.image}]]").appendLine()
    }
}.removeSuffix("\n")

private fun lines(vararg lines: String) = lines.joinToString("\n")
