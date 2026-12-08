package com.skeler.scanely.core.ai.custom

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** One chat model on a provider's list. [readsImages] is null when the list does not say. */
data class ModelOption(val id: String, val readsImages: Boolean? = null)

/**
 * Reads each provider's model list into chat models, best first for a scan.
 *
 * The lists differ in envelope (`data`, `models`) and in what they say about a model: xAI, Mistral
 * and OpenRouter name image input, Gemini names the methods a model takes, OpenAI and Groq say
 * nothing and also list speech, embedding and image models that cannot answer a chat. Those are
 * dropped by name; anything this cannot rule out stays, and the key check decides.
 */
internal object ModelCatalog {

    private val notChat = listOf(
        "whisper", "tts", "embed", "moderation", "dall-e", "transcribe", "realtime", "audio", "image",
        "guard", "imagen", "veo", "orpheus", "playai", "aqa", "omni-moderation", "sora", "computer-use",
        "codex", "search", "ocr"
    )

    fun parse(provider: KeyProvider, root: JsonElement?): List<ModelOption> {
        val obj = root as? JsonObject
        val items = (obj?.get("data") ?: obj?.get("models") ?: root) as? JsonArray ?: return emptyList()
        val models = items.filterIsInstance<JsonObject>().mapNotNull { option(provider, it) }
        return rank(provider, models.distinctBy { it.id })
    }

    private fun option(provider: KeyProvider, model: JsonObject): ModelOption? {
        val id = when (provider) {
            KeyProvider.GEMINI -> model.string("name")?.removePrefix("models/")
            else -> model.string("id")
        }?.trim()
        if (id.isNullOrEmpty() || !takesChat(provider, model, id)) return null
        return ModelOption(id, readsImages(provider, model))
    }

    private fun takesChat(provider: KeyProvider, model: JsonObject, id: String): Boolean {
        // OpenRouter names each model's output, so its list is read rather than guessed from names.
        if (provider == KeyProvider.OPENROUTER) return outputs(model).let { it.isEmpty() || "text" in it }
        if (notChat.any { id.contains(it, ignoreCase = true) }) return false
        return when (provider) {
            KeyProvider.GEMINI ->
                (model["supportedGenerationMethods"] as? JsonArray)?.any { it.text() == "generateContent" } == true
            // `deprecation` is null on a current model and a date on one being retired.
            KeyProvider.MISTRAL -> capability(model, "completion_chat") == true && model["deprecation"]?.text() == null
            else -> true
        }
    }

    private fun capability(model: JsonObject, name: String): Boolean? =
        ((model["capabilities"] as? JsonObject)?.get(name) as? JsonPrimitive)?.booleanOrNull

    private fun readsImages(provider: KeyProvider, model: JsonObject): Boolean? = when (provider) {
        KeyProvider.XAI -> (model["input_modalities"] as? JsonArray)?.let { list -> list.any { it.text() == "image" } }
        KeyProvider.MISTRAL -> capability(model, "vision")
        KeyProvider.OPENROUTER -> ((model["architecture"] as? JsonObject)?.get("input_modalities") as? JsonArray)
            ?.let { list -> list.any { it.text() == "image" } }
        else -> null
    }

    private fun outputs(model: JsonObject): List<String> {
        val modalities = (model["architecture"] as? JsonObject)?.get("output_modalities") as? JsonArray
        return modalities?.mapNotNull { it.text() }.orEmpty()
    }

    /** Models known to read images first, then the provider's preferred names, then the list's own order. */
    fun rank(provider: KeyProvider, models: List<ModelOption>): List<ModelOption> {
        fun preference(id: String): Int {
            val index = provider.preferredModels.indexOfFirst { id.contains(it, ignoreCase = true) }
            return if (index < 0) Int.MAX_VALUE else index
        }
        return models.withIndex().sortedWith(
            compareBy<IndexedValue<ModelOption>> { if (it.value.readsImages == false) 1 else 0 }
                .thenBy { if (it.value.readsImages == true) 0 else 1 }
                .thenBy { preference(it.value.id) }
                .thenBy { it.index }
        ).map { it.value }
    }

    private fun JsonObject.string(name: String): String? = this[name]?.text()

    private fun JsonElement.text(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
}
