package com.skeler.scanely.core.ai.custom

import com.skeler.scanely.core.billing.ProEntitlementGate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

internal data class CustomProviderConfig(
    val url: String,
    val apiKey: String,
    val model: String,
    val protocol: ProviderProtocol = ProviderProtocol.DEFAULT,
    val authStyle: AuthStyle = AuthStyle.DEFAULT,
    val customAuthHeader: String = ""
) {
    fun headers(): Map<String, String> = buildMap {
        putAll(authStyle.headersFor(apiKey, customAuthHeader))
        // Anthropic rejects native requests without this header.
        if (protocol == ProviderProtocol.ANTHROPIC) put("anthropic-version", ANTHROPIC_VERSION)
    }

    private companion object {
        const val ANTHROPIC_VERSION = "2023-06-01"
    }
}

/** Where an AI request that may use the user's own endpoint goes. */
internal sealed interface EndpointChoice {
    data class Own(val config: CustomProviderConfig) : EndpointChoice
    data object Scanly : EndpointChoice

    /**
     * The user switched their own endpoint on, but Pro, which it needs, was not confirmed. Neither
     * route: Scanly would spend credits the user did not choose to spend.
     */
    data object NeedsPro : EndpointChoice
    data object NeedsConfiguration : EndpointChoice
}

@Singleton
internal class CustomProviderResolver @Inject constructor(
    private val settings: EndpointSettings,
    private val proEntitlementGate: ProEntitlementGate
) {
    /**
     * Whether the user has switched their own endpoint on, for screens that need to say so.
     *
     * Deliberately not the Pro check [resolve] makes: this drives copy and quoted prices, and a
     * flow that blocks on the server answering would leave both blank on every cold start. What
     * gets *routed* is still decided by [resolve] alone.
     */
    val isSwitchedOn: Flow<Boolean> = settings.enabled

    suspend fun resolve(): CustomProviderConfig? = (choose() as? EndpointChoice.Own)?.config

    suspend fun choose(): EndpointChoice {
        val stored = settings.snapshot.first()
        if (!stored.enabled) return EndpointChoice.Scanly
        val credentials = stored.credentials
        if (!stored.verified || !credentials.isComplete) return EndpointChoice.NeedsConfiguration
        if (!proEntitlementGate.awaitPro()) return EndpointChoice.NeedsPro
        val model = credentials.model.trim()
        val url = EndpointUrl.normalize(
            credentials.url,
            credentials.protocol,
            model
        ) ?: return EndpointChoice.NeedsConfiguration
        return EndpointChoice.Own(
            CustomProviderConfig(
                url,
                credentials.apiKey.trim(),
                model,
                credentials.protocol,
                credentials.authStyle,
                credentials.customAuthHeader
            )
        )
    }
}
