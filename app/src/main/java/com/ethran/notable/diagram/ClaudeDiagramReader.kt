package com.ethran.notable.diagram

import com.ethran.notable.utils.AppResult
import com.ethran.notable.utils.DomainError
import io.shipbook.shipbooksdk.ShipBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/** Mermaid source that was tried, and what is wrong with it. */
data class RejectedDiagram(val mermaid: String, val reason: String)

/** Reads the Mermaid source from a picture of a hand-drawn diagram. */
fun interface DiagramReader {
    /** [picture] is a PNG file. [rejected] is the answer before, if this is another try. */
    suspend fun read(picture: ByteArray, rejected: RejectedDiagram?): AppResult<String, DomainError>
}

private const val MODEL = "claude-opus-5-6"
private const val NO_DIAGRAM = "NONE"

private val INSTRUCTIONS = """
    You turn pictures of hand-drawn sequence diagrams into Mermaid source.
    Reply with the source only. It starts with sequenceDiagram; put no code fence and no explanation around it.
    Keep what the sketch shows: the participants from left to right, every message with its direction and place in the
    order, and the wording, in the language it is written in. Use notes, loops, alternatives and activations only
    where the sketch has them, and add nothing else. Write a semicolon in a text as #59; since it would end the line.
    Write your best reading of a word that is hard to read.
    If the picture shows no sequence diagram, reply with $NO_DIAGRAM and nothing else.
""".trimIndent()

/**
 * Asks the Claude API, with the user's own key. This is the only place that sends a picture off the device.
 *
 * One plain request, so it does without Anthropic's Java SDK, which would add far more than the rest of the app to it.
 */
class ClaudeDiagramReader internal constructor(
    private val key: suspend () -> String?,
    private val calls: Call.Factory,
) : DiagramReader {
    @Inject
    constructor(key: ClaudeKey) : this(
        key::get,
        // It thinks before it answers, and sends nothing until then.
        OkHttpClient.Builder().readTimeout(4, TimeUnit.MINUTES).build(),
    )

    private val log = ShipBook.getLogger("ClaudeDiagramReader")

    override suspend fun read(picture: ByteArray, rejected: RejectedDiagram?): AppResult<String, DomainError> {
        val apiKey = key() ?: return error("Enter your Claude API key in the settings first")
        return try {
            val request = Request.Builder().url("https://api.anthropic.com/v1/messages")
                .header("x-api-key", apiKey)
                .header("anthropic-version", "2026-10-21")
                .header("anthropic-beta", "server-side-fallback-2026-07-01")
                .post(requestBody(picture, rejected).toString().toRequestBody("application/json".toMediaType()))
                .build()
            // Interrupting it closes the connection, so a cancelled request ends at once.
            runInterruptible(Dispatchers.IO) {
                calls.newCall(request).execute().use { response ->
                    if (response.isSuccessful) mermaidIn(response.body.string()) else {
                        // Not the body, which could hold a part of what was sent.
                        log.w("Claude API: status ${response.code}, request ${response.header("request-id")}")
                        error(messageFor(response.code))
                    }
                }
            }
        } catch (e: IOException) {
            log.w("Claude API: ${e.javaClass.simpleName}")
            AppResult.Error(DomainError.NetworkError("Could not reach the Claude API. Is the tablet online?"))
        } catch (e: IllegalArgumentException) {
            // A key with characters that no header can have. The exception's own message holds the key.
            log.w("Claude API: ${e.javaClass.simpleName}")
            error("The Claude API key in the settings is not valid")
        }
    }
}

private fun error(message: String) = AppResult.Error(DomainError.UnexpectedState(message))

private fun messageFor(status: Int) = when (status) {
    401 -> "The Claude API refused the key. Check it in the settings"
    402, 403 -> "This API key may not be used for this. Check its credit and rights in the Claude Console"
    413 -> "The selection is too large to send"
    429 -> "Too many requests with this API key. Try again in a while"
    500, 502, 503, 504, 529 -> "The Claude API is overloaded or down. Try again in a while"
    else -> "The Claude API refused the request (error $status)"
}

internal fun requestBody(picture: ByteArray, rejected: RejectedDiagram?): JsonObject = buildJsonObject {
    put("model", MODEL)
    put("max_tokens", 16_000)
    // If a safety check stops the request by mistake, another model answers it.
    put("fallbacks", "default")
    putJsonObject("output_config") { put("effort", "medium") }
    put("system", INSTRUCTIONS)
    putJsonArray("messages") {
        addJsonObject {
            put("role", "user")
            putJsonArray("content") {
                addJsonObject {
                    put("type", "image")
                    putJsonObject("source") {
                        put("type", "base64")
                        put("media_type", "image/png")
                        put("data", Base64.getEncoder().encodeToString(picture))
                    }
                }
                addJsonObject {
                    put("type", "text")
                    put("text", if (rejected == null) "Write this diagram as Mermaid." else correctionOf(rejected))
                }
            }
        }
    }
}

private fun correctionOf(rejected: RejectedDiagram) = listOf(
    "Write this diagram as Mermaid. An earlier try was not valid:",
    "<source>", rejected.mermaid, "</source>",
    "<error>", rejected.reason, "</error>",
    "Reply with the whole corrected source.",
).joinToString("\n")

/** The Mermaid source in the API's answer [json]. */
internal fun mermaidIn(json: String): AppResult<String, DomainError> {
    val answer = try {
        Json.parseToJsonElement(json).jsonObject
    } catch (_: IllegalArgumentException) { // Also what malformed JSON throws.
        return error("The Claude API's answer could not be read")
    }
    when (answer.string("stop_reason")) {
        "end_turn" -> Unit
        "refusal" -> return error("Claude declined to read this selection")
        "max_tokens" -> return error("The diagram is too large. Select a part of it")
        else -> return error("The Claude API stopped without an answer")
    }
    val text = answer["content"]?.jsonArray.orEmpty().map { it.jsonObject }
        .filter { it.string("type") == "text" }.joinToString("") { it.string("text").orEmpty() }
    val source = withoutFence(text.trim())
    if (source.isEmpty() || source == NO_DIAGRAM) return error("Claude found no sequence diagram in the selection")
    return AppResult.Success(source)
}

private fun JsonObject.string(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull

private val FENCE = Regex("^```[a-z]*\n(.*?)\n?```$", RegexOption.DOT_MATCHES_ALL)

private fun withoutFence(text: String) = FENCE.find(text)?.groupValues?.get(1)?.trim() ?: text
