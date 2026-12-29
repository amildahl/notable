package com.ethran.notable.diagram

import androidx.core.graphics.createBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.ethran.notable.utils.AppResult
import com.ethran.notable.utils.DomainError
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SketchCleanerTest {
    private val asked = mutableListOf<RejectedDiagram?>()

    /** Claude answers "1", "2", …; [valid] are those that can be drawn. */
    private fun clean(vararg valid: String) = runBlocking {
        val reader = DiagramReader { _, rejected ->
            asked += rejected
            AppResult.Success("${asked.size}")
        }
        val renderer = DiagramRenderer { mermaid ->
            AppResult.Success(if (mermaid in valid) Rendering.Drawn(createBitmap(1, 1)) else Rendering.Invalid("bad $mermaid"))
        }
        SketchCleaner(reader, renderer).clean(ByteArray(0))
    }

    @Test
    fun invalidMermaid_getsOneMoreTry_withTheError() {
        assertEquals("2", (clean("2") as AppResult.Success).data.mermaid)
        assertEquals(listOf(null, RejectedDiagram("1", "bad 1")), asked)
    }

    @Test
    fun invalidTwice_isAnErrorThatSaysWhy() {
        val result = clean("3") as AppResult.Error
        assertEquals(2, asked.size)
        assertTrue(result.error.userMessage, "bad 2" in result.error.userMessage)
    }

    @Test
    fun withoutAnAnswer_nothingIsTriedAgain() {
        var requests = 0
        val refusing = DiagramReader { _, _ ->
            requests++
            AppResult.Error(DomainError.UnexpectedState("no key"))
        }
        val result = runBlocking { SketchCleaner(refusing, { error("nothing to draw") }).clean(ByteArray(0)) }
        assertEquals(1, requests)
        assertEquals("no key", (result as AppResult.Error).error.userMessage)
    }
}
