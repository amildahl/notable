package com.ethran.notable.diagram

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.get
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ethran.notable.utils.AppResult
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** With the WebView of the device, which on tablets can be years old. */
@RunWith(AndroidJUnit4::class)
class MermaidRendererTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun render(mermaid: String) = runBlocking {
        val result = MermaidRenderer(context).render(mermaid)
        assertTrue("$result", result is AppResult.Success)
        (result as AppResult.Success).data
    }

    private fun draw(mermaid: String): Bitmap {
        val rendering = render(mermaid)
        assertTrue("$rendering", rendering is Rendering.Drawn)
        return (rendering as Rendering.Drawn).picture
    }

    private fun Bitmap.countOf(color: Int): Int = (0 until height).sumOf { y -> (0 until width).count { x -> this[x, y] == color } }

    @Test(timeout = 90_000)
    fun aSequenceDiagram_isDrawnInBlackOnWhite() {
        val simple = draw("sequenceDiagram\n  Alice->>Bob: Zażółć?")
        val picture = draw(
            listOf(
                "sequenceDiagram", "participant A as Tablet", "participant B as Serwer ąę", "A->>+B: GET /notes, it's \"new\"",
                "Note over A,B: not cached", "loop every 5 s", "B-->>A: 304", "end",
                "alt found", "B->>-A: 200", "else", "B-xA: 404", "end",
            ).joinToString("\n")
        )
        // For looking at it: run with the app kept, then `adb shell run-as`.
        File(context.cacheDir, "diagram-test.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }

        assertTrue("${picture.width}x${picture.height}", picture.width in 600..3000 && picture.height in 900..3000)
        assertTrue("more is larger", picture.height > simple.height)
        assertEquals(Color.WHITE, picture[0, 0])
        val ink = picture.countOf(Color.BLACK)
        assertTrue("lines and text: $ink", ink > 5_000 && ink < picture.width * picture.height / 5)
    }

    @Test(timeout = 90_000)
    fun whatIsNoSequenceDiagram_isInvalid_andRunsNoCode() {
        for (source in listOf("sequenceDiagram\n  Alice->>", "flowchart LR\n  A-->B", "'); app.onPicture('", "\"); app.onPicture(\"")) {
            val rendering = render(source)
            assertTrue("$source: $rendering", rendering is Rendering.Invalid)
            assertTrue((rendering as Rendering.Invalid).reason.isNotBlank())
        }
    }
}
