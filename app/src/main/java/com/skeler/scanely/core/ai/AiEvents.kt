package com.skeler.scanely.core.ai

enum class AiMode {
    EXTRACT_TEXT,
    EXTRACT_PDF_TEXT,

    EXTRACT_DATA,

    DESIGN_DOCUMENT,
    TRANSCRIBE_AUDIO,
    ICON_TRANSLATE
}

sealed class AiResult {
    data class Success(
        val text: String,
        val images: Map<String, String> = emptyMap(),
        val links: List<String> = emptyList(),
        val unclear: List<String> = emptyList(),
        val extraction: ScanExtraction? = null
    ) : AiResult()

    data class Error(
        val message: String,
        val code: String? = null,
        val requiredTier: String? = null,
        /** The designer is asking the user something before it builds (and bills) the document. */
        val ask: DesignAsk? = null,
        /** Said by the server: this failure released its hold and billed nothing. */
        val notCharged: Boolean = false
    ) : AiResult() {
        /**
         * Whether a bigger plan is the answer. A size refusal counts only when the server names
         * the plan that lifts it: extraction's page cap, the designer's input and other fixed
         * limits are the same on every plan, and a paywall for them promised an upgrade that would
         * be refused again.
         */
        val isUpgradePath: Boolean
            get() = code in setOf("quota_exceeded", "format_not_in_plan", "budget_exhausted") ||
                (code == "doc_too_large" && requiredTier != null)

        /**
         * The plan does not include this tool at all (translation or extraction on Free), so the
         * paywall must say "Part of Scanly Pro" — not "You've hit your plan's limit".
         */
        val isFeatureLock: Boolean
            get() = code == "format_not_in_plan"
    }
}

/**
 * Whose model answered a run on the user's own key: [provider] is the key's provider ("Mistral"), or
 * for a typed address its host, and [model] the model name. Scanly's own runs carry none.
 */
data class AiRunInfo(val provider: String, val model: String)

enum class AiStage {
    PREPARING,
    UPLOADING,
    PROCESSING,
    GENERATING,
    COMPLETE
}

sealed class AiEvent {
    data class Stage(val stage: AiStage, val message: String? = null) : AiEvent()
    data class Delta(val textSoFar: String) : AiEvent()
    data class Finished(val result: AiResult, val runInfo: AiRunInfo? = null) : AiEvent()
}
