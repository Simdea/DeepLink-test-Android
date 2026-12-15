package com.simdea.deeplinktester.ui.diagnostics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.simdea.deeplinktester.ai.AiCopilotException
import com.simdea.deeplinktester.ai.AiPreferencesStore
import com.simdea.deeplinktester.core.ai.AiCopilotService
import com.simdea.deeplinktester.core.ai.AiPromptBuilder
import com.simdea.deeplinktester.core.ai.AiTaskType
import com.simdea.deeplinktester.core.ai.DiagnosticContext
import com.simdea.deeplinktester.core.ai.DiagnosticExplanation
import com.simdea.deeplinktester.core.diagnostics.AasaValidationResult
import com.simdea.deeplinktester.core.diagnostics.AasaValidator
import com.simdea.deeplinktester.core.diagnostics.AssetLinksValidationResult
import com.simdea.deeplinktester.core.diagnostics.AssetLinksValidator
import com.simdea.deeplinktester.core.diagnostics.AttributionDecoder
import com.simdea.deeplinktester.core.diagnostics.DecodedAttribution
import com.simdea.deeplinktester.core.diagnostics.RedirectTraceResult
import com.simdea.deeplinktester.core.diagnostics.RedirectTracer
import com.simdea.deeplinktester.core.diagnostics.UserAgentPreset
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.core.network.HttpInspectorClient
import com.simdea.deeplinktester.core.template.EnvironmentVariableValue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class DiagnosticsTab(val title: String) {
    REDIRECTS("Redirects"),
    ATTRIBUTION("Attribution"),
    APP_LINKS_AASA("App Links & AASA")
}

data class DiagnosticsUiState(
    val urlInput: String = "",
    val selectedTab: DiagnosticsTab = DiagnosticsTab.REDIRECTS,
    val selectedUserAgent: UserAgentPreset = UserAgentPreset.ANDROID_MOBILE,
    val expectedPackageName: String = "",
    val expectedSha256: String = "",
    val expectedBundleId: String = "",
    val isTracing: Boolean = false,
    val isValidatingDomain: Boolean = false,
    val traceResult: RedirectTraceResult? = null,
    val attribution: DecodedAttribution? = null,
    val assetLinksResult: AssetLinksValidationResult? = null,
    val aasaResult: AasaValidationResult? = null,
    val errorMessage: String? = null,
    val showRawAssetLinksJson: Boolean = false,
    val showRawAasaJson: Boolean = false,
    val launchError: String? = null,
    val intentConfig: IntentConfig = IntentConfig(),
    val isExplainingWithAi: Boolean = false,
    val aiExplanation: DiagnosticExplanation? = null,
    val aiError: Throwable? = null,
    val showCloudDisclosureDialog: Boolean = false
) {
    val isBusy: Boolean
        get() = isTracing || isValidatingDomain
}

class DiagnosticsViewModel(
    httpClient: HttpInspectorClient,
    initialUrl: String? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    initialLaunchError: String? = null,
    initialIntentConfig: IntentConfig = IntentConfig(),
    private val aiCopilotService: AiCopilotService? = null,
    private val aiPreferencesStore: AiPreferencesStore? = null,
    private val secretVariablesProvider: () -> Map<String, EnvironmentVariableValue> = { emptyMap() }
) : ViewModel() {

    private val redirectTracer = RedirectTracer(httpClient)
    private val assetLinksValidator = AssetLinksValidator(httpClient)
    private val aasaValidator = AasaValidator(httpClient)
    private var lastDiagnosticNotes: String? = null

    private val _uiState = MutableStateFlow(
        DiagnosticsUiState(
            urlInput = initialUrl.orEmpty(),
            attribution = initialUrl?.takeIf { it.isNotBlank() }?.let { AttributionDecoder.decode(it) },
            launchError = initialLaunchError,
            intentConfig = initialIntentConfig
        )
    )
    val uiState: StateFlow<DiagnosticsUiState> = _uiState.asStateFlow()

    fun onUrlChanged(newUrl: String) {
        _uiState.update { state ->
            state.copy(
                urlInput = newUrl,
                attribution = newUrl.takeIf { it.isNotBlank() }?.let { AttributionDecoder.decode(it) },
                errorMessage = null
            )
        }
    }

    fun onTabSelected(tab: DiagnosticsTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun onUserAgentSelected(preset: UserAgentPreset) {
        _uiState.update { it.copy(selectedUserAgent = preset) }
    }

    fun onExpectedPackageNameChanged(value: String) {
        _uiState.update { it.copy(expectedPackageName = value) }
    }

    fun onExpectedSha256Changed(value: String) {
        _uiState.update { it.copy(expectedSha256 = value) }
    }

    fun onExpectedBundleIdChanged(value: String) {
        _uiState.update { it.copy(expectedBundleId = value) }
    }

    fun toggleRawAssetLinksJson() {
        _uiState.update { it.copy(showRawAssetLinksJson = !it.showRawAssetLinksJson) }
    }

    fun toggleRawAasaJson() {
        _uiState.update { it.copy(showRawAasaJson = !it.showRawAasaJson) }
    }

    fun inspectAll() {
        val raw = _uiState.value.urlInput.trim()
        if (raw.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Enter a URL or domain to inspect.") }
            return
        }
        val decoded = AttributionDecoder.decode(raw)
        _uiState.update { it.copy(attribution = decoded, errorMessage = null) }

        val targetUrl = if (raw.contains("://")) raw else "https://$raw"
        runTrace(targetUrl)
        runDomainValidation(targetUrl)
    }

    fun traceRedirectsOnly() {
        val raw = _uiState.value.urlInput.trim()
        if (raw.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Enter a URL to trace redirects.") }
            return
        }
        val targetUrl = if (raw.contains("://")) raw else "https://$raw"
        runTrace(targetUrl)
    }

    fun validateDomainOnly() {
        val raw = _uiState.value.urlInput.trim()
        if (raw.isEmpty()) {
            _uiState.update { it.copy(errorMessage = "Enter a domain or HTTPS URL to validate.") }
            return
        }
        runDomainValidation(raw)
    }

    fun explainWithAi(diagnosticNotes: String? = null) {
        lastDiagnosticNotes = diagnosticNotes
        val service = aiCopilotService
        if (service == null) {
            _uiState.update {
                it.copy(
                    isExplainingWithAi = false,
                    aiError = AiCopilotException.ProviderNotConfiguredException(AiTaskType.DIAGNOSE_FAILURE)
                )
            }
            return
        }

        val state = _uiState.value
        val secrets = secretVariablesProvider()
        val rawContext = DiagnosticContext(
            uri = state.urlInput.trim(),
            intentConfig = state.intentConfig,
            launchError = state.launchError,
            expectedPackageName = state.expectedPackageName.takeIf { it.isNotBlank() },
            expectedSha256 = state.expectedSha256.takeIf { it.isNotBlank() },
            expectedBundleId = state.expectedBundleId.takeIf { it.isNotBlank() },
            redirectTrace = state.traceResult,
            assetLinks = state.assetLinksResult,
            aasa = state.aasaResult,
            attribution = state.attribution,
            diagnosticNotes = diagnosticNotes,
            secretVariables = secrets
        )
        val redactedContext = AiPromptBuilder.redactDiagnosticContext(rawContext, secrets)

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isExplainingWithAi = true,
                    aiError = null,
                    showCloudDisclosureDialog = false
                )
            }
            val result = withContext(ioDispatcher) {
                service.diagnoseFailure(redactedContext)
            }
            result.onSuccess { explanation ->
                _uiState.update {
                    it.copy(
                        isExplainingWithAi = false,
                        aiExplanation = explanation,
                        aiError = null,
                        showCloudDisclosureDialog = false
                    )
                }
            }.onFailure { error ->
                _uiState.update {
                    it.copy(
                        isExplainingWithAi = false,
                        aiError = error,
                        showCloudDisclosureDialog = error is AiCopilotException.CloudConsentRequiredException
                    )
                }
            }
        }
    }

    fun retryExplainWithAi() {
        explainWithAi(lastDiagnosticNotes)
    }

    fun acceptCloudDisclosureAndRetry() {
        viewModelScope.launch {
            aiPreferencesStore?.setHasAcceptedCloudDisclosure(true)
            _uiState.update { it.copy(showCloudDisclosureDialog = false) }
            explainWithAi(lastDiagnosticNotes)
        }
    }

    fun dismissCloudDisclosure() {
        _uiState.update { it.copy(showCloudDisclosureDialog = false) }
    }

    private fun runTrace(targetUrl: String) {
        val ua = _uiState.value.selectedUserAgent
        viewModelScope.launch {
            _uiState.update { it.copy(isTracing = true, errorMessage = null) }
            val result = withContext(ioDispatcher) {
                redirectTracer.trace(url = targetUrl, preset = ua)
            }
            _uiState.update { state ->
                state.copy(
                    isTracing = false,
                    traceResult = result,
                    attribution = result.aggregatedAttribution
                )
            }
        }
    }

    private fun runDomainValidation(domainOrUrl: String) {
        val stateSnapshot = _uiState.value
        val expectedPkg = stateSnapshot.expectedPackageName.takeIf { it.isNotBlank() }
        val expectedSha = stateSnapshot.expectedSha256.takeIf { it.isNotBlank() }
        val expectedBundle = stateSnapshot.expectedBundleId.takeIf { it.isNotBlank() }

        viewModelScope.launch {
            _uiState.update { it.copy(isValidatingDomain = true, errorMessage = null) }
            val (assetLinks, aasa) = withContext(ioDispatcher) {
                val assetJob = async {
                    assetLinksValidator.validate(
                        domainOrUrl = domainOrUrl,
                        expectedPackageName = expectedPkg,
                        expectedSha256 = expectedSha
                    )
                }
                val aasaJob = async {
                    aasaValidator.validate(
                        domainOrUrl = domainOrUrl,
                        expectedBundleId = expectedBundle
                    )
                }
                assetJob.await() to aasaJob.await()
            }
            _uiState.update { state ->
                state.copy(
                    isValidatingDomain = false,
                    assetLinksResult = assetLinks,
                    aasaResult = aasa
                )
            }
        }
    }

    class Factory(
        private val httpClient: HttpInspectorClient,
        private val initialUrl: String? = null,
        private val initialLaunchError: String? = null,
        private val aiCopilotService: AiCopilotService? = null,
        private val aiPreferencesStore: AiPreferencesStore? = null,
        private val secretVariablesProvider: () -> Map<String, EnvironmentVariableValue> = { emptyMap() }
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(DiagnosticsViewModel::class.java)) {
                return DiagnosticsViewModel(
                    httpClient = httpClient,
                    initialUrl = initialUrl,
                    initialLaunchError = initialLaunchError,
                    aiCopilotService = aiCopilotService,
                    aiPreferencesStore = aiPreferencesStore,
                    secretVariablesProvider = secretVariablesProvider
                ) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
        }
    }
}
