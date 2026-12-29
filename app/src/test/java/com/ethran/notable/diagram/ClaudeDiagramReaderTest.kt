package com.ethran.notable.diagram

import com.ethran.notable.utils.AppResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClaudeDiagramReaderTest {
    private val sent = mutableListOf<Request>()

    private fun reader(status: Int, body: String, key: String? = KEY) = ClaudeDiagramReader(
        { key },
        OkHttpClient.Builder().addInterceptor { chain ->
            sent += chain.request()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status).message("")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build(),
    )

    private fun read(status: Int, body: String, key: String? = KEY) = runBlocking { reader(status, body, key).read(ByteArray(3), null) }

    private fun answer(text: String, stopReason: String = "end_turn") =
        """{"stop_reason": "$stopReason", "content": [{"type": "thinking", "thinking": ""}, {"type": "text", "text": "$text"}]}"""

    private fun message(result: AppResult<String, *>) = (result as AppResult.Error).error.userMessage

    @Test
    fun `the source is taken from the answer, with or without a fence`() {
        val source = "sequenceDiagram\n  A->>B: Hi"
        assertEquals(AppResult.Success(source), read(200, answer("sequenceDiagram\\n  A->>B: Hi")))
        assertEquals(AppResult.Success(source), read(200, answer("""```mermaid\nsequenceDiagram\n  A->>B: Hi\n```\n""")))
        assertEquals(KEY, sent.first().header("x-api-key"))
        assertEquals("api.anthropic.com", sent.first().url.host)
    }

    @Test
    fun `what is no diagram is an error, also with status 200`() {
        assertTrue("no sequence diagram" in message(read(200, answer("NONE"))))
        assertTrue("declined" in message(read(200, """{"stop_reason": "refusal", "content": []}""")))
        assertTrue("too large" in message(read(200, answer("sequenceDiagram", stopReason = "max_tokens"))))
        assertTrue("could not be read" in message(read(200, "<html>")))
    }

    @Test
    fun `a refused, missing or malformed key is told, never shown`() {
        val messages = listOf(
            message(read(401, """{"error": {"message": "invalid x-api-key $KEY"}}""")),
            message(read(200, "", key = null)),
            // OkHttp's own message about such a header quotes it.
            message(read(200, "", key = "$KEY\nx")),
        )
        for (message in messages) {
            assertTrue(message, "key" in message)
            assertFalse(message, KEY in message)
        }
        assertEquals("only the first was sent", 1, sent.size)
    }

    @Test
    fun `a second try tells what was wrong with the first`() {
        val body = requestBody(ByteArray(3), RejectedDiagram("sequenceDiagram\nA->", "Parse error on line 2"))
        val content = body["messages"]!!.jsonArray.single().jsonObject["content"]!!.jsonArray
        assertEquals("image", content[0].jsonObject["type"]!!.jsonPrimitive.content)
        val text = content[1].jsonObject["text"]!!.jsonPrimitive.content
        assertTrue(text, "A->" in text && "Parse error on line 2" in text)
    }

    private companion object {
        const val KEY = "sk-ant-test-123"
    }
}
