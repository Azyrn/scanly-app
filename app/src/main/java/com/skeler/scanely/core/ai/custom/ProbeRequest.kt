package com.skeler.scanely.core.ai.custom

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The key check's requests beyond the plain [ProviderRequest.probe]: each asks the model for one
 * thing a feature needs, and only whether the provider accepts it is read, never the answer.
 */
internal object ProbeRequest {

    /** One tiny picture: a model that cannot read images refuses it, which is what a scan would meet. */
    fun imageProbe(protocol: ProviderProtocol, model: String, completionTokens: Boolean = false): JsonObject {
        val body = ProviderRequest.completion(protocol, model, SYSTEM, IMAGE_PROMPT, listOf(JPEG))
        val limit = if (completionTokens) "max_completion_tokens" else "max_tokens"
        return when (protocol) {
            ProviderProtocol.OPENAI -> JsonObject(body + (limit to JsonPrimitive(MAX_TOKENS)))
            ProviderProtocol.ANTHROPIC -> JsonObject(body + ("max_tokens" to JsonPrimitive(MAX_TOKENS)))
            ProviderProtocol.GEMINI -> body
        }
    }

    /**
     * One tool on offer, in the shape the document agent calls the model with: OpenAI's `tools`
     * (also Gemini's OpenAI-compatible route, which is where the agent sends Gemini) or Anthropic's.
     * A model without tool calling refuses the field.
     */
    fun toolProbe(protocol: ProviderProtocol, model: String, completionTokens: Boolean = false): JsonObject =
        if (protocol == ProviderProtocol.ANTHROPIC) anthropicTool(model) else openAiTool(model, completionTokens)

    private fun anthropicTool(model: String) = buildJsonObject {
        put("model", model)
        put("max_tokens", MAX_TOKENS)
        putJsonArray("tools") {
            add(
                buildJsonObject {
                    put("name", TOOL)
                    put("description", TOOL_DESCRIPTION)
                    put("input_schema", emptySchema())
                }
            )
        }
        putJsonArray("messages") { add(userText()) }
    }

    private fun openAiTool(model: String, completionTokens: Boolean) = buildJsonObject {
        put("model", model)
        put(if (completionTokens) "max_completion_tokens" else "max_tokens", MAX_TOKENS)
        put("stream", false)
        putJsonArray("tools") {
            add(
                buildJsonObject {
                    put("type", "function")
                    putJsonObject("function") {
                        put("name", TOOL)
                        put("description", TOOL_DESCRIPTION)
                        put("parameters", emptySchema())
                    }
                }
            )
        }
        putJsonArray("messages") { add(userText()) }
    }

    private fun emptySchema() = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {}
    }

    private fun userText() = buildJsonObject {
        put("role", "user")
        put("content", "ping")
    }

    /** Half a second of 16 kHz mono 16-bit silence as a WAV file: the audio probe. */
    fun silentWav(): ByteArray {
        val data = SAMPLE_RATE / 2 * BYTES_PER_SAMPLE
        val header = ByteBuffer.allocate(WAV_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()).putInt(WAV_HEADER_BYTES - RIFF_PREAMBLE_BYTES + data)
            put("WAVEfmt ".toByteArray()).putInt(FMT_CHUNK_BYTES).putShort(PCM).putShort(MONO)
            putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * BYTES_PER_SAMPLE)
            putShort(BYTES_PER_SAMPLE.toShort()).putShort(BITS_PER_SAMPLE.toShort())
            put("data".toByteArray()).putInt(data)
        }.array()
        return header + ByteArray(data)
    }

    private const val SAMPLE_RATE = 16_000
    private const val BYTES_PER_SAMPLE = 2
    private const val BITS_PER_SAMPLE = 16
    private const val WAV_HEADER_BYTES = 44
    private const val RIFF_PREAMBLE_BYTES = 8
    private const val FMT_CHUNK_BYTES = 16
    private const val PCM: Short = 1
    private const val MONO: Short = 1
    private const val MAX_TOKENS = 16
    private const val SYSTEM = "Answer in one word."
    private const val IMAGE_PROMPT = "What colour is this square?"
    private const val TOOL = "ping"
    private const val TOOL_DESCRIPTION = "Checks the connection. Takes no arguments."

    /** A 32×32 red square, 644 bytes of JPEG. */
    private const val JPEG =
        "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAA0JCgsKCA0LCgsODg0PEyAVExISEyccHhcgLikxMC4pLSwzOko+MzZGNywtQFdB" +
            "RkxOUlNSMj5aYVpQYEpRUk//2wBDAQ4ODhMREyYVFSZPNS01T09PT09PT09PT09PT09PT09PT09PT09PT09PT09PT09PT09P" +
            "T09PT09PT09PT09PT0//wAARCAAgACADASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAA" +
            "AgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6" +
            "Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXG" +
            "x8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREA" +
            "AgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5" +
            "OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPE" +
            "xcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwDGooorzT7YKKKKACiiigAooooA/9k="
}
