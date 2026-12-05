package com.skeler.scanely.settings.presentation.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.skeler.scanely.R
import com.skeler.scanely.core.ai.custom.AuthStyle
import com.skeler.scanely.core.ai.custom.ConnectionFailure
import com.skeler.scanely.core.ai.custom.ConnectionTestResult
import com.skeler.scanely.core.ai.custom.CustomProviderTester
import com.skeler.scanely.core.ai.custom.EndpointSettings
import com.skeler.scanely.core.ai.custom.ProviderCredentials
import com.skeler.scanely.core.ai.custom.ProviderProtocol
import com.skeler.scanely.core.billing.ProEntitlementGate
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

data class CustomProviderUiState(
    val credentials: ProviderCredentials = ProviderCredentials(),
    val isPro: Boolean = false,
    val isEnabled: Boolean = false,
    val isTesting: Boolean = false,
    val failure: ConnectionFailure? = null,
    val message: String? = null,
    /** Credentials validated by the latest successful connection test. */
    val verifiedFor: ProviderCredentials? = null
) {
    val isVerified: Boolean get() = verifiedFor != null && verifiedFor == credentials

    val canSave: Boolean get() = isPro && isVerified && !isTesting

    val canTest: Boolean get() = isPro && credentials.isComplete && !isTesting

    val canEdit: Boolean get() = isPro && !isTesting

    /**
     * The "use for AI" switch. Shown to a user whose endpoint is on even without Pro: with Pro
     * unconfirmed every AI request is refused until the endpoint is off (ai_err_custom_needs_pro),
     * and this switch is where that message sends them. Switching on still needs Pro ([setEnabled]).
     */
    val showsEnableSwitch: Boolean get() = isEnabled || (isPro && (isVerified || credentials.isComplete))
}

@HiltViewModel
class CustomProviderViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val settings: EndpointSettings,
    private val tester: CustomProviderTester,
    proEntitlementGate: ProEntitlementGate
) : ViewModel() {

    private val _state = MutableStateFlow(CustomProviderUiState())
    val state: StateFlow<CustomProviderUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val stored = settings.snapshot.first()
            _state.update {
                it.copy(
                    credentials = stored.credentials,
                    isEnabled = stored.enabled,
                    verifiedFor = stored.credentials.takeIf { stored.verified && it.isComplete },
                    message = if (stored.enabled && !stored.credentials.isComplete) {
                        context.getString(R.string.ai_err_custom_configuration)
                    } else {
                        null
                    }
                )
            }
        }
        viewModelScope.launch {
            proEntitlementGate.isPro.collect { isPro ->
                _state.update { it.copy(isPro = isPro) }
            }
        }
    }

    fun setUrl(value: String) = edit { it.copy(url = value) }

    fun setApiKey(value: String) = edit { it.copy(apiKey = value) }

    fun setModel(value: String) = edit { it.copy(model = value) }

    fun setCustomAuthHeader(value: String) = edit { it.copy(customAuthHeader = value) }

    fun setProtocol(value: ProviderProtocol) =
        edit { it.copy(protocol = value, authStyle = value.defaultAuth) }

    fun setAuthStyle(value: AuthStyle) = edit { it.copy(authStyle = value) }

    private fun edit(transform: (ProviderCredentials) -> ProviderCredentials) {
        _state.update {
            if (!it.canEdit) return@update it
            it.copy(credentials = transform(it.credentials), failure = null, message = null)
        }
    }

    fun testConnection() {
        val credentials = _state.value.credentials
        if (!_state.value.canTest) return

        _state.update { it.copy(isTesting = true, failure = null, message = null) }
        viewModelScope.launch {
            val result = tester.test(
                rawUrl = credentials.url,
                apiKey = credentials.apiKey,
                model = credentials.model,
                protocol = credentials.protocol,
                authStyle = credentials.authStyle,
                customAuthHeader = credentials.customAuthHeader
            )
            _state.update { current ->
                // Ignore results for credentials changed while the request was in flight.
                if (current.credentials != credentials) {
                    return@update current.copy(isTesting = false)
                }
                when (result) {
                    is ConnectionTestResult.Success -> current.copy(
                        isTesting = false,
                        verifiedFor = credentials,
                        failure = null,
                        message = context.getString(R.string.cp_connected)
                    )
                    is ConnectionTestResult.Failure -> current.copy(
                        isTesting = false,
                        verifiedFor = null,
                        failure = result.failure
                    )
                }
            }
        }
    }

    fun save() {
        val current = _state.value
        if (!current.canSave) return

        viewModelScope.launch {
            if (!saveCredentials(current.credentials)) return@launch
            _state.update { it.copy(isEnabled = true, message = context.getString(R.string.cp_saved)) }
        }
    }

    private suspend fun saveCredentials(credentials: ProviderCredentials): Boolean = try {
        settings.save(credentials)
        true
    } catch (_: IOException) {
        _state.update { it.copy(message = context.getString(R.string.cp_storage_unavailable)) }
        false
    }

    fun setEnabled(enabled: Boolean) {
        val current = _state.value
        if (enabled && !(current.isPro && current.isVerified)) return
        viewModelScope.launch {
            if (enabled && !saveCredentials(current.credentials)) return@launch
            if (!enabled) settings.disable()
            _state.update { it.copy(isEnabled = enabled) }
        }
    }

    fun clear() {
        viewModelScope.launch {
            settings.clear()
            _state.value = CustomProviderUiState(
                isPro = _state.value.isPro,
                message = context.getString(R.string.cp_removed)
            )
        }
    }

    fun consumeMessage() {
        _state.update { it.copy(message = null) }
    }
}
