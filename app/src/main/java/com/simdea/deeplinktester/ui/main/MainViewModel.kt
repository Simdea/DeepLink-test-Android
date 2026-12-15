package com.simdea.deeplinktester.ui.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.simdea.deeplinktester.ai.AiCopilotException
import com.simdea.deeplinktester.ai.AiPreferencesStore
import com.simdea.deeplinktester.core.ai.AiCopilotService
import com.simdea.deeplinktester.core.ai.AiPromptBuilder
import com.simdea.deeplinktester.core.ai.AiTaskType
import com.simdea.deeplinktester.core.ai.AttributionAuditInput
import com.simdea.deeplinktester.core.ai.AttributionAuditReport
import com.simdea.deeplinktester.core.diagnostics.AttributionDecoder
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.core.template.EnvironmentVariableValue
import com.simdea.deeplinktester.data.preferences.ThemeOption
import com.simdea.deeplinktester.data.preferences.UserPreferencesRepository
import com.simdea.deeplinktester.di.AppContainer
import com.simdea.deeplinktester.ui.environments.EnvironmentsViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AiAuditUiState(
    val isVisible: Boolean = false,
    val auditedUrl: String = "",
    val isLoading: Boolean = false,
    val report: AttributionAuditReport? = null,
    val error: Throwable? = null,
    val showCloudDisclosureDialog: Boolean = false
)

class MainViewModel(
    userPreferencesRepository: UserPreferencesRepository? = null,
    private val aiCopilotService: AiCopilotService? = null,
    private val aiPreferencesStore: AiPreferencesStore? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    val themeOption = (userPreferencesRepository?.themeOptionFlow ?: flowOf(ThemeOption.SYSTEM))
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = ThemeOption.SYSTEM
        )

    val onboardingCompleted = (userPreferencesRepository?.onboardingCompletedFlow ?: flowOf(true))
        .map { it }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = null
        )

    private val _aiAuditState = MutableStateFlow(AiAuditUiState())
    val aiAuditState: StateFlow<AiAuditUiState> = _aiAuditState.asStateFlow()
    private var lastAuditInput: AttributionAuditInput? = null

    fun auditLink(
        rawUri: String,
        intentConfig: IntentConfig = IntentConfig(),
        secretVariables: Map<String, EnvironmentVariableValue> = emptyMap()
    ) {
        val trimmed = rawUri.trim()
        if (trimmed.isEmpty()) return

        val resolved = EnvironmentsViewModel.resolveForLaunch(trimmed, intentConfig, secretVariables)
        val rawInput = AttributionAuditInput(
            url = resolved.uri,
            decodedAttribution = AttributionDecoder.decode(resolved.uri),
            intentConfig = resolved.intentConfig,
            secretVariables = secretVariables
        )
        val redactedInput = AiPromptBuilder.redactAttributionAuditInput(rawInput, secretVariables)
        runAudit(redactedInput)
    }

    private fun runAudit(redactedInput: AttributionAuditInput) {
        lastAuditInput = redactedInput
        val service = aiCopilotService
        if (service == null) {
            _aiAuditState.value = AiAuditUiState(
                isVisible = true,
                auditedUrl = redactedInput.url,
                isLoading = false,
                error = AiCopilotException.ProviderNotConfiguredException(AiTaskType.AUDIT_ATTRIBUTION)
            )
            return
        }

        viewModelScope.launch {
            _aiAuditState.value = AiAuditUiState(
                isVisible = true,
                auditedUrl = redactedInput.url,
                isLoading = true
            )
            val result = withContext(ioDispatcher) {
                service.auditAttributionLink(redactedInput)
            }
            result.onSuccess { report ->
                _aiAuditState.update {
                    it.copy(
                        isLoading = false,
                        report = report,
                        error = null,
                        showCloudDisclosureDialog = false
                    )
                }
            }.onFailure { err ->
                _aiAuditState.update {
                    it.copy(
                        isLoading = false,
                        error = err,
                        showCloudDisclosureDialog = err is AiCopilotException.CloudConsentRequiredException
                    )
                }
            }
        }
    }

    fun retryAuditLink() {
        val input = lastAuditInput ?: return
        runAudit(input)
    }

    fun acceptCloudDisclosureAndRetryAudit() {
        viewModelScope.launch {
            aiPreferencesStore?.setHasAcceptedCloudDisclosure(true)
            _aiAuditState.update { it.copy(showCloudDisclosureDialog = false) }
            val input = lastAuditInput ?: return@launch
            runAudit(input)
        }
    }

    fun dismissAuditCloudDisclosure() {
        _aiAuditState.update { it.copy(showCloudDisclosureDialog = false) }
    }

    fun dismissAuditSheet() {
        _aiAuditState.value = AiAuditUiState()
    }

    companion object {
        fun provideFactory(
            appContainer: AppContainer,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return MainViewModel(
                    userPreferencesRepository = appContainer.userPreferencesRepository,
                    aiCopilotService = appContainer.aiRouter,
                    aiPreferencesStore = appContainer.aiPreferencesRepository
                ) as T
            }
        }
    }
}
