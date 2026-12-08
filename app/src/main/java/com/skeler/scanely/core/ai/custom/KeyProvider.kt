package com.skeler.scanely.core.ai.custom

/**
 * The providers a key can be added for, each with what the user would otherwise have to type.
 *
 * Every URL here was checked against the provider's own documentation on 2026-12-07 (and the model
 * lists of xAI and Mistral against their live APIs). [CUSTOM] is the escape hatch for anything else:
 * the address, protocol and auth header are typed by hand, as before.
 *
 * [chatUrl] goes through [EndpointUrl.normalize] like a typed one, so Gemini's model still lands in
 * the path.
 */
enum class KeyProvider(
    val label: String,
    val protocol: ProviderProtocol,
    val chatUrl: String,
    /** The provider's model list, or null when it has none the app can read. */
    val modelsUrl: String?,
    /** Where a key is created; the "Get a key" link. */
    val keyPage: String?,
    /** Words a model id is preferred for, best first, when the list says nothing about images. */
    val preferredModels: List<String> = emptyList(),
    /** Its speech-to-text, which Audio to Text calls through Scanly's server; null when it has none Scanly reads. */
    val speech: SpeechApi? = null
) {
    OPENAI(
        label = "OpenAI",
        protocol = ProviderProtocol.OPENAI,
        chatUrl = "https://api.openai.com/v1/chat/completions",
        modelsUrl = "https://api.openai.com/v1/models",
        keyPage = "https://platform.openai.com/api-keys",
        preferredModels = listOf("gpt-5-mini", "gpt-5", "gpt-4.1-mini", "gpt-4o-mini"),
        // OpenAI gives word timestamps for whisper-1 only, which the transcript is laid out from.
        speech = SpeechApi(SpeechApi.WHISPER, "https://api.openai.com/v1/audio/transcriptions", "whisper-1")
    ),
    ANTHROPIC(
        label = "Anthropic",
        protocol = ProviderProtocol.ANTHROPIC,
        chatUrl = "https://api.anthropic.com/v1/messages",
        modelsUrl = "https://api.anthropic.com/v1/models?limit=1000",
        keyPage = "https://platform.claude.com/keys/api-keys",
        preferredModels = listOf("claude-sonnet", "claude-haiku", "claude-opus")
    ),
    GEMINI(
        label = "Google Gemini",
        protocol = ProviderProtocol.GEMINI,
        chatUrl = "https://generativelanguage.googleapis.com",
        modelsUrl = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000",
        keyPage = "https://aistudio.google.com/apikey",
        preferredModels = listOf("flash", "pro")
    ),
    XAI(
        label = "xAI",
        protocol = ProviderProtocol.OPENAI,
        chatUrl = "https://api.x.ai/v1/chat/completions",
        // Unlike /v1/models, this one names each model's input modalities.
        modelsUrl = "https://api.x.ai/v1/language-models",
        keyPage = "https://console.x.ai/team/default/api-keys",
        preferredModels = listOf("non-reasoning", "grok"),
        // The model and endpoint Audio to Text uses on Scanly credits, so the transcript is the same.
        speech = SpeechApi(SpeechApi.XAI, "https://api.x.ai/v1/stt", "grok-voice-transcribe-2.0")
    ),
    GROQ(
        label = "Groq",
        protocol = ProviderProtocol.OPENAI,
        chatUrl = "https://api.groq.com/openai/v1/chat/completions",
        modelsUrl = "https://api.groq.com/openai/v1/models",
        keyPage = "https://console.groq.com/keys",
        preferredModels = listOf("qwen", "llama-4", "scout", "maverick"),
        speech = SpeechApi(
            SpeechApi.WHISPER,
            "https://api.groq.com/openai/v1/audio/transcriptions",
            "whisper-large-v3-turbo"
        )
    ),
    MISTRAL(
        label = "Mistral",
        protocol = ProviderProtocol.OPENAI,
        chatUrl = "https://api.mistral.ai/v1/chat/completions",
        modelsUrl = "https://api.mistral.ai/v1/models",
        keyPage = "https://console.mistral.ai/api-keys",
        preferredModels = listOf("mistral-medium-latest", "mistral-small-latest", "mistral-large-latest"),
        speech = SpeechApi(SpeechApi.MISTRAL, "https://api.mistral.ai/v1/audio/transcriptions", "voxtral-mini-latest")
    ),
    OPENROUTER(
        label = "OpenRouter",
        protocol = ProviderProtocol.OPENAI,
        chatUrl = "https://openrouter.ai/api/v1/chat/completions",
        modelsUrl = "https://openrouter.ai/api/v1/models",
        keyPage = "https://openrouter.ai/settings/keys",
        preferredModels = listOf("google/gemini", "flash", "openai/gpt")
    ),
    CUSTOM(
        label = "Other",
        protocol = ProviderProtocol.OPENAI,
        chatUrl = "",
        modelsUrl = null,
        keyPage = null
    );

    val isCustom: Boolean get() = this == CUSTOM

    companion object {
        fun fromName(name: String?): KeyProvider = entries.firstOrNull { it.name == name } ?: CUSTOM
    }
}

/**
 * A provider's speech-to-text as Scanly's server calls it (worker/src/own-stt.ts): [api] names the
 * request and answer shape, one of [XAI], [WHISPER] or [MISTRAL].
 */
data class SpeechApi(val api: String, val url: String, val model: String) {
    companion object {
        const val XAI = "xai"
        const val WHISPER = "whisper"
        const val MISTRAL = "mistral"
    }
}
