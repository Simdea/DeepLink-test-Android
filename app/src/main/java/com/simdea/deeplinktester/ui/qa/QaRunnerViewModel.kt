package com.simdea.deeplinktester.ui.qa

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.core.template.EnvironmentVariableValue
import com.simdea.deeplinktester.core.template.TemplateResolver
import com.simdea.deeplinktester.data.Deeplink
import com.simdea.deeplinktester.data.DeeplinkDao
import com.simdea.deeplinktester.data.EnvironmentDao
import com.simdea.deeplinktester.data.EnvironmentWithVariables
import com.simdea.deeplinktester.data.QaDao
import com.simdea.deeplinktester.data.QaItemResultEntity
import com.simdea.deeplinktester.data.QaRunEntity
import com.simdea.deeplinktester.platform.LaunchResult
import com.simdea.deeplinktester.qa.QaDeviceInfo
import com.simdea.deeplinktester.qa.QaReportFormatter
import com.simdea.deeplinktester.qa.QaResultStatus
import com.simdea.deeplinktester.qa.QaTestItemResult
import com.simdea.deeplinktester.qa.QaTestRun
import com.simdea.deeplinktester.ui.environments.EnvironmentsViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class QaExportFormat(val label: String, val mimeType: String, val extension: String) {
    MARKDOWN("Markdown", "text/markdown", "md"),
    JSON("JSON", "application/json", "json"),
    CSV("CSV", "text/csv", "csv")
}

data class QaLaunchFeedback(
    val isSuccess: Boolean,
    val message: String
)

data class QaRunnerUiState(
    val isLoading: Boolean = true,
    val collectionName: String = "",
    val environmentId: Int? = null,
    val environmentName: String? = null,
    val activeRun: QaTestRun? = null,
    val currentIndex: Int = 0,
    val isShowingSummary: Boolean = false,
    val lastLaunchFeedback: QaLaunchFeedback? = null,
    val missingVariables: Set<String> = emptySet(),
    val pastRuns: List<QaTestRun> = emptyList(),
    val statusMessage: String? = null
) {
    val currentItem: QaTestItemResult?
        get() = activeRun?.items?.getOrNull(currentIndex)
}

class QaRunnerViewModel(
    private val collectionId: Int,
    private val deeplinkDao: DeeplinkDao,
    private val environmentDao: EnvironmentDao,
    private val activeEnvironmentIdFlow: Flow<Int?>,
    private val qaDao: QaDao,
    private val launchLink: (uri: String, config: IntentConfig) -> LaunchResult,
    private val deviceInfo: QaDeviceInfo,
    private val clock: () -> Long = { System.currentTimeMillis() }
) : ViewModel() {

    private val _uiState = MutableStateFlow(QaRunnerUiState())
    val uiState: StateFlow<QaRunnerUiState> = _uiState.asStateFlow()

    private var latestDeeplinks: List<Deeplink> = emptyList()
    private var latestVariables: Map<String, EnvironmentVariableValue> = emptyMap()
    private var latestCollectionName: String = ""
    private var latestEnvironmentId: Int? = null
    private var latestEnvironmentName: String? = null
    private var initializedRun = false

    init {
        viewModelScope.launch {
            combine(
                deeplinkDao.getAllCollections(),
                deeplinkDao.getAll(),
                environmentDao.getAllWithVariables(),
                activeEnvironmentIdFlow
            ) { collections, allDeeplinks, environments, activeEnvId ->
                val collection = collections.firstOrNull { it.collectionId == collectionId }
                val items = allDeeplinks
                    .filter { entry -> entry.collections.any { it.collectionId == collectionId } }
                    .map { it.deeplink }
                val activeEnv = activeEnvId?.let { id ->
                    environments.firstOrNull { it.environment.id == id }
                }
                LoadedSuiteContext(
                    collectionName = collection?.name.orEmpty(),
                    deeplinks = items,
                    activeEnvironment = activeEnv
                )
            }.collectLatest { ctx ->
                latestCollectionName = ctx.collectionName
                latestDeeplinks = ctx.deeplinks
                latestEnvironmentId = ctx.activeEnvironment?.environment?.id
                latestEnvironmentName = ctx.activeEnvironment?.environment?.name
                latestVariables = ctx.activeEnvironment?.toVariablesMap() ?: emptyMap()

                _uiState.update { state ->
                    state.copy(
                        collectionName = ctx.collectionName,
                        environmentId = latestEnvironmentId,
                        environmentName = latestEnvironmentName
                    )
                }

                if (!initializedRun) {
                    initializedRun = true
                    if (ctx.deeplinks.isNotEmpty()) {
                        startNewRunInternal(ctx)
                    } else {
                        _uiState.update { it.copy(isLoading = false, activeRun = null) }
                    }
                }
            }
        }

        viewModelScope.launch {
            qaDao.observeRunsForCollection(collectionId).collectLatest { runsWithItems ->
                val domainRuns = runsWithItems.map { it.toDomain() }
                _uiState.update { it.copy(pastRuns = domainRuns) }
            }
        }
    }

    fun launchCurrentItem() {
        val state = _uiState.value
        val run = state.activeRun ?: return
        val item = state.currentItem ?: return
        val sourceDeeplink = latestDeeplinks.firstOrNull { it.id == item.deeplinkId }
        val config = IntentConfig.fromJsonOrNull(sourceDeeplink?.intentConfigJson) ?: IntentConfig()

        val resolved = EnvironmentsViewModel.resolveForLaunch(
            uri = item.originalUri,
            intentConfig = config,
            variables = latestVariables
        )

        if (resolved.missingKeys.isNotEmpty()) {
            val errorMsg = "Missing variable(s): ${resolved.missingKeys.joinToString(", ")}"
            val updatedItem = item.copy(launchError = errorMsg)
            updateItemInRun(run, updatedItem)
            _uiState.update {
                it.copy(
                    missingVariables = resolved.missingKeys,
                    lastLaunchFeedback = QaLaunchFeedback(isSuccess = false, message = errorMsg)
                )
            }
            return
        }

        val result = launchLink(resolved.uri, resolved.intentConfig)
        val (updatedItem, feedback) = when (result) {
            is LaunchResult.Success -> {
                val target = result.resolvedActivity ?: result.resolvedPackage
                val msg = if (target != null) "Launched -> $target" else "Intent launched"
                item.copy(
                    resolvedPackage = result.resolvedPackage,
                    resolvedComponent = result.resolvedActivity,
                    launchError = null
                ) to QaLaunchFeedback(isSuccess = true, message = msg)
            }
            is LaunchResult.NoMatchingHandler -> {
                val safeUri = TemplateResolver.redactSecrets(result.uri, latestVariables)
                val msg = "No matching handler for $safeUri"
                item.copy(
                    resolvedPackage = null,
                    resolvedComponent = null,
                    launchError = msg
                ) to QaLaunchFeedback(isSuccess = false, message = msg)
            }
            is LaunchResult.SecurityBlocked -> {
                val msg = TemplateResolver.redactSecrets(
                    "SecurityException: ${result.message}",
                    latestVariables
                )
                item.copy(launchError = msg) to QaLaunchFeedback(isSuccess = false, message = msg)
            }
            is LaunchResult.InvalidInput -> {
                val msg = TemplateResolver.redactSecrets(
                    "Invalid intent: ${result.reason}",
                    latestVariables
                )
                item.copy(launchError = msg) to QaLaunchFeedback(isSuccess = false, message = msg)
            }
        }

        updateItemInRun(run, updatedItem)
        _uiState.update {
            it.copy(
                missingVariables = emptySet(),
                lastLaunchFeedback = feedback
            )
        }
    }

    fun markCurrentItem(status: QaResultStatus, autoAdvance: Boolean = true) {
        val state = _uiState.value
        val run = state.activeRun ?: return
        val item = state.currentItem ?: return

        val updatedItem = item.copy(
            status = status,
            checkedAt = clock()
        )
        val updatedItems = run.items.map {
            if (it.orderIndex == updatedItem.orderIndex) updatedItem else it
        }
        var updatedRun = run.copy(items = updatedItems)

        viewModelScope.launch {
            qaDao.updateItemResult(updatedItem.toEntity(run.id))
        }

        val isLastItem = state.currentIndex >= updatedItems.lastIndex
        if (autoAdvance && isLastItem) {
            val completedRun = updatedRun.copy(
                completedAt = updatedRun.completedAt ?: clock()
            )
            updatedRun = completedRun
            viewModelScope.launch {
                qaDao.updateRun(completedRun.toEntity())
            }
            _uiState.update {
                it.copy(
                    activeRun = completedRun,
                    isShowingSummary = true,
                    lastLaunchFeedback = null,
                    missingVariables = emptySet()
                )
            }
        } else {
            val nextIndex = if (autoAdvance) state.currentIndex + 1 else state.currentIndex
            _uiState.update {
                it.copy(
                    activeRun = updatedRun,
                    currentIndex = nextIndex,
                    lastLaunchFeedback = if (autoAdvance) null else it.lastLaunchFeedback,
                    missingVariables = if (autoAdvance) emptySet() else it.missingVariables
                )
            }
        }
    }

    fun updateCurrentNotes(notes: String) {
        val run = _uiState.value.activeRun ?: return
        val item = _uiState.value.currentItem ?: return
        val updatedItem = item.copy(notes = notes)
        updateItemInRun(run, updatedItem)
    }

    fun attachScreenshot(screenshotUri: String?) {
        val run = _uiState.value.activeRun ?: return
        val item = _uiState.value.currentItem ?: return
        val updatedItem = item.copy(screenshotUri = screenshotUri)
        updateItemInRun(run, updatedItem)
    }

    fun selectStep(index: Int) {
        val run = _uiState.value.activeRun ?: return
        if (index !in run.items.indices) return
        _uiState.update {
            it.copy(
                currentIndex = index,
                isShowingSummary = false,
                lastLaunchFeedback = null,
                missingVariables = emptySet()
            )
        }
    }

    fun nextStep() {
        val state = _uiState.value
        val run = state.activeRun ?: return
        if (state.currentIndex < run.items.lastIndex) {
            selectStep(state.currentIndex + 1)
        } else {
            finishRun()
        }
    }

    fun previousStep() {
        val state = _uiState.value
        if (state.currentIndex > 0) {
            selectStep(state.currentIndex - 1)
        }
    }

    fun finishRun() {
        val run = _uiState.value.activeRun ?: return
        val completedRun = if (run.completedAt == null) {
            run.copy(completedAt = clock()).also { finished ->
                viewModelScope.launch {
                    qaDao.updateRun(finished.toEntity())
                }
            }
        } else {
            run
        }
        _uiState.update {
            it.copy(
                activeRun = completedRun,
                isShowingSummary = true,
                lastLaunchFeedback = null,
                missingVariables = emptySet()
            )
        }
    }

    fun showStepsView() {
        _uiState.update { it.copy(isShowingSummary = false) }
    }

    fun restartRun() {
        if (latestDeeplinks.isEmpty()) return
        val ctx = LoadedSuiteContext(
            collectionName = latestCollectionName,
            deeplinks = latestDeeplinks,
            activeEnvironment = null
        )
        viewModelScope.launch {
            startNewRunInternal(
                context = ctx,
                explicitEnvId = latestEnvironmentId,
                explicitEnvName = latestEnvironmentName,
                explicitVariables = latestVariables
            )
        }
    }

    fun openPastRun(run: QaTestRun) {
        _uiState.update {
            it.copy(
                activeRun = run,
                currentIndex = 0,
                isShowingSummary = true,
                lastLaunchFeedback = null,
                missingVariables = emptySet()
            )
        }
    }

    fun formatReport(format: QaExportFormat): String? {
        val run = _uiState.value.activeRun ?: return null
        return when (format) {
            QaExportFormat.MARKDOWN -> QaReportFormatter.toMarkdown(run)
            QaExportFormat.JSON -> QaReportFormatter.toJson(run)
            QaExportFormat.CSV -> QaReportFormatter.toCsv(run)
        }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private fun updateItemInRun(run: QaTestRun, updatedItem: QaTestItemResult) {
        val updatedItems = run.items.map {
            if (it.orderIndex == updatedItem.orderIndex) updatedItem else it
        }
        val updatedRun = run.copy(items = updatedItems)
        _uiState.update { it.copy(activeRun = updatedRun) }
        viewModelScope.launch {
            qaDao.updateItemResult(updatedItem.toEntity(run.id))
        }
    }

    private suspend fun startNewRunInternal(
        context: LoadedSuiteContext,
        explicitEnvId: Int? = context.activeEnvironment?.environment?.id,
        explicitEnvName: String? = context.activeEnvironment?.environment?.name,
        explicitVariables: Map<String, EnvironmentVariableValue> =
            context.activeEnvironment?.toVariablesMap() ?: emptyMap()
    ) {
        val startedAt = clock()
        val runEntity = QaRunEntity(
            collectionId = collectionId,
            collectionName = context.collectionName.ifBlank { "Collection #$collectionId" },
            environmentId = explicitEnvId,
            environmentName = explicitEnvName,
            deviceModel = deviceInfo.deviceModel,
            osVersion = deviceInfo.osVersion,
            appVersion = deviceInfo.appVersion,
            startedAt = startedAt,
            completedAt = null
        )
        val runId = qaDao.insertRun(runEntity)
        val itemEntities = context.deeplinks.mapIndexed { index, deeplink ->
            val maskedResolved = TemplateResolver.resolve(
                template = deeplink.deeplink,
                variables = explicitVariables,
                maskSecrets = true
            ).resolved
            QaItemResultEntity(
                runId = runId,
                orderIndex = index,
                deeplinkId = deeplink.id,
                title = deeplink.title.ifBlank { deeplink.deeplink },
                originalUri = deeplink.deeplink,
                resolvedUri = maskedResolved,
                status = QaResultStatus.SKIPPED
            )
        }
        val insertedIds = qaDao.insertItemResults(itemEntities)
        val domainItems = itemEntities.mapIndexed { idx, entity ->
            QaTestItemResult(
                id = insertedIds.getOrElse(idx) { 0L },
                orderIndex = entity.orderIndex,
                deeplinkId = entity.deeplinkId,
                title = entity.title,
                originalUri = entity.originalUri,
                resolvedUri = entity.resolvedUri,
                status = entity.status
            )
        }
        val domainRun = QaTestRun(
            id = runId,
            collectionId = runEntity.collectionId,
            collectionName = runEntity.collectionName,
            environmentId = runEntity.environmentId,
            environmentName = runEntity.environmentName,
            deviceModel = runEntity.deviceModel,
            osVersion = runEntity.osVersion,
            appVersion = runEntity.appVersion,
            startedAt = runEntity.startedAt,
            completedAt = null,
            items = domainItems
        )
        _uiState.update {
            it.copy(
                isLoading = false,
                activeRun = domainRun,
                currentIndex = 0,
                isShowingSummary = false,
                lastLaunchFeedback = null,
                missingVariables = emptySet()
            )
        }
    }

    private data class LoadedSuiteContext(
        val collectionName: String,
        val deeplinks: List<Deeplink>,
        val activeEnvironment: EnvironmentWithVariables?
    )

    private fun EnvironmentWithVariables.toVariablesMap(): Map<String, EnvironmentVariableValue> =
        variables
            .filter { it.key.isNotBlank() }
            .associate { variable ->
                variable.key.trim() to EnvironmentVariableValue(
                    value = variable.value,
                    isSecret = variable.isSecret
                )
            }

    private fun QaTestRun.toEntity(): QaRunEntity = QaRunEntity(
        id = id,
        collectionId = collectionId,
        collectionName = collectionName,
        environmentId = environmentId,
        environmentName = environmentName,
        deviceModel = deviceModel,
        osVersion = osVersion,
        appVersion = appVersion,
        startedAt = startedAt,
        completedAt = completedAt
    )

    private fun QaTestItemResult.toEntity(runId: Long): QaItemResultEntity = QaItemResultEntity(
        id = id,
        runId = runId,
        orderIndex = orderIndex,
        deeplinkId = deeplinkId,
        title = title,
        originalUri = originalUri,
        resolvedUri = resolvedUri,
        status = status,
        resolvedPackage = resolvedPackage,
        resolvedComponent = resolvedComponent,
        launchError = launchError,
        notes = notes,
        screenshotUri = screenshotUri,
        checkedAt = checkedAt
    )

    class Factory(
        private val collectionId: Int,
        private val deeplinkDao: DeeplinkDao,
        private val environmentDao: EnvironmentDao,
        private val activeEnvironmentIdFlow: Flow<Int?>,
        private val qaDao: QaDao,
        private val launchLink: (uri: String, config: IntentConfig) -> LaunchResult,
        private val deviceInfo: QaDeviceInfo
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return QaRunnerViewModel(
                collectionId = collectionId,
                deeplinkDao = deeplinkDao,
                environmentDao = environmentDao,
                activeEnvironmentIdFlow = activeEnvironmentIdFlow,
                qaDao = qaDao,
                launchLink = launchLink,
                deviceInfo = deviceInfo
            ) as T
        }
    }
}
