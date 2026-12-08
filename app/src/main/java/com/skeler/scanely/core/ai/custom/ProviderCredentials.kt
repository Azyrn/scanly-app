package com.skeler.scanely.core.ai.custom

import kotlinx.serialization.Serializable

@Serializable
data class ProviderCredentials(
    val url: String = "",
    val apiKey: String = "",
    val model: String = "",
    val protocol: ProviderProtocol = ProviderProtocol.DEFAULT,
    val authStyle: AuthStyle = AuthStyle.DEFAULT,
    val customAuthHeader: String = "",
    val provider: KeyProvider = KeyProvider.CUSTOM
) {
    val isComplete: Boolean
        get() = url.isNotBlank() && apiKey.isNotBlank() && model.isNotBlank() &&
            (authStyle != AuthStyle.CUSTOM || customAuthHeader.isNotBlank())

    companion object {
        /** A preset provider's address, protocol and header, so only the key and model are left. */
        fun forProvider(provider: KeyProvider, apiKey: String = "", model: String = ""): ProviderCredentials =
            ProviderCredentials(
                url = provider.chatUrl,
                apiKey = apiKey,
                model = model,
                protocol = provider.protocol,
                authStyle = provider.protocol.defaultAuth,
                provider = provider
            )
    }
}

/** Whether the Document Agent can use a key, and if not, why. */
@Serializable
enum class AgentSupport { YES, NO_TOOLS, NOT_PUBLIC }

/**
 * What a key's model was proven to do by the last check. Stored with the key and compared against
 * the exact credentials it was measured for, like the verified flag: editing anything forgets it.
 */
@Serializable
data class KeyCapabilities(
    /** Reads pictures: AI Scan, and Translate with it. */
    val scan: Boolean = false,
    val agent: AgentSupport = AgentSupport.NO_TOOLS,
    /** Its provider's speech-to-text took the key: Audio to Text. */
    val audio: Boolean = false
)
