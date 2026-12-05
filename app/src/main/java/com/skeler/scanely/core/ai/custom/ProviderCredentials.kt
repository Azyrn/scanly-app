package com.skeler.scanely.core.ai.custom

import kotlinx.serialization.Serializable

@Serializable
data class ProviderCredentials(
    val url: String = "",
    val apiKey: String = "",
    val model: String = "",
    val protocol: ProviderProtocol = ProviderProtocol.DEFAULT,
    val authStyle: AuthStyle = AuthStyle.DEFAULT,
    val customAuthHeader: String = ""
) {
    val isComplete: Boolean
        get() = url.isNotBlank() && apiKey.isNotBlank() && model.isNotBlank() &&
            (authStyle != AuthStyle.CUSTOM || customAuthHeader.isNotBlank())
}
