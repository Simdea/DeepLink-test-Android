package com.simdea.deeplinktester.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.simdea.deeplinktester.ai.AiPreferences
import com.simdea.deeplinktester.ai.AiPreferencesStore
import com.simdea.deeplinktester.ai.ByokKeyStore
import com.simdea.deeplinktester.ai.ByokProviderType
import com.simdea.deeplinktester.ai.GeminiNanoProvider
import com.simdea.deeplinktester.ai.NanoAvailability
import com.simdea.deeplinktester.ai.NanoDownloadProgress
import com.simdea.deeplinktester.data.preferences.ThemeOption
import com.simdea.deeplinktester.data.preferences.UserPreferencesRepository
import com.simdea.deeplinktester.di.AppContainer
import com.simdea.deeplinktester.pairing.LanPairingServer
import com.simdea.deeplinktester.pairing.LanPairingState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

class SettingsViewModel(
    private val userPreferencesRepository: UserPreferencesRepository,
    private val aiPreferencesStore: AiPreferencesStore? = null,
    private val byokKeyStore: ByokKeyStore? = null,
    private val geminiNanoProvider: GeminiNanoProvider? = null,
    private val lanPairingServer: LanPairingServer? = null
) : ViewModel() {

    val themeOptionFlow = userPreferencesRepository.themeOptionFlow
    val cloudSyncEnabledFlow = userPreferencesRepository.cloudSyncEnabledFlow
    val syncEnvironmentSecretsFlow = userPreferencesRepository.syncEnvironmentSecretsFlow
    val aiPreferencesFlow = aiPreferencesStore?.preferencesFlow ?: flowOf(AiPreferences())
    val lanPairingState: StateFlow<LanPairingState> =
        lanPairingServer?.state ?: MutableStateFlow(LanPairingState())

    private val _maskedByokKeyPreview = MutableStateFlow(byokKeyStore?.getMaskedPreview())
    val maskedByokKeyPreview: StateFlow<String?> = _maskedByokKeyPreview.asStateFlow()

    private val _nanoAvailability = MutableStateFlow(NanoAvailability.UNAVAILABLE)
    val nanoAvailability: StateFlow<NanoAvailability> = _nanoAvailability.asStateFlow()

    private val _aiSettingsMessage = MutableStateFlow<String?>(null)
    val aiSettingsMessage: StateFlow<String?> = _aiSettingsMessage.asStateFlow()

    init {
        refreshAiStatus()
    }

    fun refreshAiStatus() {
        _maskedByokKeyPreview.value = byokKeyStore?.getMaskedPreview()
        viewModelScope.launch {
            _nanoAvailability.value = geminiNanoProvider?.checkAvailability() ?: NanoAvailability.UNAVAILABLE
        }
    }

    fun saveByokConfig(
        providerType: ByokProviderType,
        modelName: String,
        baseUrl: String,
        newApiKey: String?
    ) {
        viewModelScope.launch {
            aiPreferencesStore?.updateByokConfig(providerType, modelName, baseUrl)
            if (!newApiKey.isNullOrBlank()) {
                byokKeyStore?.saveApiKey(newApiKey)
            }
            _maskedByokKeyPreview.value = byokKeyStore?.getMaskedPreview()
            _aiSettingsMessage.value = if (!newApiKey.isNullOrBlank()) {
                "BYOK API key saved locally (Keystore AES-GCM)"
            } else {
                "BYOK provider settings saved"
            }
        }
    }

    fun clearByokKey() {
        byokKeyStore?.clearApiKey()
        _maskedByokKeyPreview.value = null
        _aiSettingsMessage.value = "BYOK API key cleared"
    }

    fun setPreferOnDeviceOffline(enabled: Boolean) {
        viewModelScope.launch {
            aiPreferencesStore?.setPreferOnDeviceWhenOffline(enabled)
        }
    }

    fun setCloudDisclosureAccepted(accepted: Boolean) {
        viewModelScope.launch {
            aiPreferencesStore?.setHasAcceptedCloudDisclosure(accepted)
        }
    }

    fun downloadGeminiNano() {
        val nano = geminiNanoProvider ?: return
        viewModelScope.launch {
            nano.downloadModel().collectLatest { progress ->
                when (progress) {
                    is NanoDownloadProgress.Started,
                    is NanoDownloadProgress.Progress -> {
                        _nanoAvailability.value = NanoAvailability.DOWNLOADING
                    }
                    NanoDownloadProgress.Completed -> {
                        _nanoAvailability.value = nano.checkAvailability()
                        _aiSettingsMessage.value = "Gemini Nano model ready on device"
                    }
                    is NanoDownloadProgress.Failed -> {
                        _nanoAvailability.value = nano.checkAvailability()
                        _aiSettingsMessage.value = progress.message
                    }
                }
            }
        }
    }

    fun clearAiSettingsMessage() {
        _aiSettingsMessage.value = null
    }

    fun updateThemeOption(themeOption: ThemeOption) {
        viewModelScope.launch {
            userPreferencesRepository.updateThemeOption(themeOption)
        }
    }

    fun updateCloudSyncEnabled(enabled: Boolean) {
        viewModelScope.launch {
            userPreferencesRepository.setCloudSyncEnabled(enabled)
        }
    }

    fun updateSyncEnvironmentSecrets(includeSecrets: Boolean) {
        viewModelScope.launch {
            userPreferencesRepository.setSyncEnvironmentSecrets(includeSecrets)
        }
    }

    fun toggleLanPairing(enabled: Boolean) {
        val server = lanPairingServer ?: return
        if (enabled) {
            runCatching { server.start() }
        } else {
            server.stop()
        }
    }

    fun regenerateLanPin() {
        lanPairingServer?.regeneratePin()
    }

    fun clearLanDispatchLog() {
        lanPairingServer?.clearLog()
    }

    companion object {
        fun provideFactory(
            appContainer: AppContainer,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return SettingsViewModel(
                    userPreferencesRepository = appContainer.userPreferencesRepository,
                    aiPreferencesStore = appContainer.aiPreferencesRepository,
                    byokKeyStore = appContainer.byokKeyStore,
                    geminiNanoProvider = appContainer.geminiNanoProvider,
                    lanPairingServer = appContainer.lanPairingServer
                ) as T
            }
        }
    }
}
