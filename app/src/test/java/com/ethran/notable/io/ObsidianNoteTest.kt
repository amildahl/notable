package com.ethran.notable.io

import com.ethran.notable.io.obsidian.ObsidianNote
import com.ethran.notable.io.obsidian.ObsidianNote.Section
import com.ethran.notable.io.obsidian.mergedInto
import com.ethran.notable.io.obsidian.sourceOfNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObsidianNoteTest {
    private fun note(text: String, updated: String = "2026-12-28T10:00:00") = ObsidianNote(
        "2026-12-01T09:00:00", updated, "notable://book/1", listOf(Section("Page 1", text, emptyList(), "notable-a.png"))
    )

    @Test
    fun `a new note has the properties, text, diagrams and image`() {
        val section = Section("Page 1", "Buy milk\n%% notable: end %%", listOf("sequenceDiagram\nA->>B: hi\n"), "notable-a.png")
        assertEquals(
            """
            ---
            created: 2026-12-01T09:00:00
            updated: 2026-12-28T10:00:00
            source: notable://book/1
            ---

            %% notable: written by the app, replaced at each export. Write above or below. %%

            ## Page 1

            Buy milk
            % % notable: end % %

            ```mermaid
            sequenceDiagram
            A->>B: hi
            ```

            ![[notable-a.png]]

            %% notable: end %%

            """.trimIndent(),
            note("").copy(sections = listOf(section)).mergedInto(null),
        )
    }

    @Test
    fun `an update keeps what the user wrote around the export`() {
        val edited = note("old text").mergedInto(null)
            .replace("created:", "tags: [work]\ncreated:")
            .replace("%% notable: written", "My own introduction\n\n%% notable: written") + "\nMy own conclusion\n"

        val updated = note("new text", updated = "2027-01-01T00:00:00").mergedInto(edited)

        assertEquals(edited.replace("old text", "new text").replace("2026-12-28T10:00:00", "2027-01-01T00:00:00"), updated)
        assertEquals("a second time changes nothing", updated, note("new text", "2027-01-01T00:00:00").mergedInto(updated))
    }

    @Test
    fun `nothing is lost if the marks or properties were removed`() {
        val withoutMark = note("old text").mergedInto(null).replace("%% notable: end %%", "") + "Mine"
        val updated = note("new text").mergedInto(withoutMark)
        assertTrue(updated.startsWith(withoutMark) && "new text" in updated)
        // The user's text now lies between an old begin mark and the new end mark.
        val again = note("newer text").mergedInto(updated)
        assertTrue(again.startsWith(withoutMark))
        assertFalse("new text" in again)

        assertEquals("notable://book/1", sourceOfNote(note("text").mergedInto(lines("Mine", "---", "source: x", "---"))))
    }

    @Test
    fun `the source is only read from the properties`() {
        assertEquals("notable://book/1", sourceOfNote(lines("---", "tags: a", "source: 'notable://book/1'", "---").replace("\n", "\r\n")))
        assertEquals(null, sourceOfNote(lines("text", "---", "source: notable://book/1", "---")))
    }

    private fun lines(vararg lines: String) = lines.joinToString("\n", postfix = "\n")
}
