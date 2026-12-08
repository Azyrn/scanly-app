package com.skeler.scanely.core.ai.custom

import com.skeler.scanely.core.network.LenientJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The model lists as the providers return them (shapes from their docs, and for xAI and Mistral
 * from the live API on 2026-12-07, trimmed to the fields read here).
 */
class ModelCatalogTest {
    private fun parse(provider: KeyProvider, json: String) =
        ModelCatalog.parse(provider, LenientJson.parseToJsonElement(json))

    @Test fun `xAI's language models list names image input, and image readers come first`() {
        val models = parse(
            KeyProvider.XAI,
            """{"models":[
                {"id":"grok-text","input_modalities":["text"]},
                {"id":"grok-4.20-0309-reasoning","input_modalities":["text","image"]},
                {"id":"grok-4.20-0309-non-reasoning","input_modalities":["text","image"]}
            ]}"""
        )
        assertEquals(
            listOf("grok-4.20-0309-non-reasoning", "grok-4.20-0309-reasoning", "grok-text"),
            models.map { it.id }
        )
        assertEquals(listOf(true, true, false), models.map { it.readsImages })
    }

    @Test fun `Mistral keeps chat models only, without deprecated ones`() {
        val models = parse(
            KeyProvider.MISTRAL,
            """{"object":"list","data":[
                {"id":"mistral-embed","capabilities":{"completion_chat":false,"vision":false}},
                {"id":"voxtral-mini-latest","capabilities":{"completion_chat":false,"audio_transcription":true}},
                {"id":"old-model","capabilities":{"completion_chat":true,"vision":true},"deprecation":"2026-01-01"},
                {"id":"codestral-latest","capabilities":{"completion_chat":true,"vision":false}},
                {"id":"mistral-medium-latest","capabilities":{"completion_chat":true,"vision":true},"deprecation":null},
                {"id":"mistral-ocr-latest","capabilities":{"completion_chat":true,"vision":true}}
            ]}"""
        )
        assertEquals(listOf("mistral-medium-latest", "codestral-latest"), models.map { it.id })
    }

    @Test fun `Gemini drops the models prefix and anything that cannot generate content`() {
        val models = parse(
            KeyProvider.GEMINI,
            """{"models":[
                {"name":"models/text-embedding-004","supportedGenerationMethods":["embedContent"]},
                {"name":"models/gemini-pro-latest","supportedGenerationMethods":["generateContent","countTokens"]},
                {"name":"models/gemini-flash-latest","supportedGenerationMethods":["generateContent"]},
                {"name":"models/gemini-flash-image","supportedGenerationMethods":["generateContent"]}
            ]}"""
        )
        assertEquals(listOf("gemini-flash-latest", "gemini-pro-latest"), models.map { it.id })
    }

    @Test fun `OpenAI's list says nothing of images, so speech and embedding models are dropped by name`() {
        val models = parse(
            KeyProvider.OPENAI,
            """{"object":"list","data":[
                {"id":"whisper-1"},{"id":"text-embedding-3-large"},{"id":"gpt-4o-mini-tts"},
                {"id":"dall-e-3"},{"id":"gpt-4.1"},{"id":"gpt-5-mini"},{"id":"gpt-4o-transcribe"}
            ]}"""
        )
        assertEquals(listOf("gpt-5-mini", "gpt-4.1"), models.map { it.id })
        assertTrue(models.all { it.readsImages == null })
    }

    @Test fun `OpenRouter reads input modalities and keeps text output models`() {
        val models = parse(
            KeyProvider.OPENROUTER,
            """{"data":[
                {"id":"some/text-only","architecture":{"input_modalities":["text"],"output_modalities":["text"]}},
                {"id":"some/image-maker","architecture":{"input_modalities":["text"],"output_modalities":["image"]}},
                {"id":"google/gemini-flash","architecture":{"input_modalities":["text","image"],"output_modalities":["text"]}}
            ]}"""
        )
        assertEquals(listOf("google/gemini-flash", "some/text-only"), models.map { it.id })
    }

    @Test fun `a body that is not a list yields no models rather than a crash`() {
        assertEquals(emptyList<ModelOption>(), parse(KeyProvider.GROQ, """{"error":{"message":"bad key"}}"""))
        assertEquals(emptyList<ModelOption>(), parse(KeyProvider.GROQ, "42"))
    }

    @Test fun `every preset has an https chat address, a model list and a key page`() {
        KeyProvider.entries.filterNot { it.isCustom }.forEach { provider ->
            assertTrue(provider.name, provider.chatUrl.startsWith("https://"))
            assertTrue(provider.name, provider.modelsUrl?.startsWith("https://") == true)
            assertTrue(provider.name, provider.keyPage?.startsWith("https://") == true)
            assertTrue(provider.name, EndpointUrl.normalize(provider.chatUrl, provider.protocol, "m") != null)
        }
    }

    @Test fun `the image and tool probes carry what they test`() {
        val image = ProbeRequest.imageProbe(ProviderProtocol.ANTHROPIC, "m").toString()
        assertTrue(image.contains("\"type\":\"image\"") && image.contains("/9j/"))
        val tools = ProbeRequest.toolProbe(ProviderProtocol.OPENAI, "m", completionTokens = true).toString()
        assertTrue(tools.contains("\"tools\"") && tools.contains("max_completion_tokens"))
        val anthropicTools = ProbeRequest.toolProbe(ProviderProtocol.ANTHROPIC, "m").toString()
        assertTrue(anthropicTools.contains("input_schema"))
    }

    @Test fun `the audio probe is half a second of valid 16 kHz mono WAV silence`() {
        val wav = ProbeRequest.silentWav()
        assertEquals(44 + 16_000, wav.size)
        assertEquals("RIFF", wav.copyOfRange(0, 4).decodeToString())
        assertEquals("WAVE", wav.copyOfRange(8, 12).decodeToString())
        val header = java.nio.ByteBuffer.wrap(wav).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertEquals(wav.size - 8, header.getInt(4))
        assertEquals(16_000, header.getInt(24))
        assertEquals(16_000, header.getInt(40))
        assertTrue(wav.drop(44).all { it == 0.toByte() })
    }
}
