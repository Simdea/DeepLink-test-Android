package com.simdea.deeplinktester.ui.environments

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.simdea.deeplinktester.core.model.EnvironmentSpec
import com.simdea.deeplinktester.core.model.EnvironmentVariableSpec
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.core.model.IntentConfigSpec
import com.simdea.deeplinktester.core.sync.SyncState
import com.simdea.deeplinktester.core.template.EnvironmentVariableValue
import com.simdea.deeplinktester.core.template.ResolvedDeeplink
import com.simdea.deeplinktester.core.template.ResolvedTemplate
import com.simdea.deeplinktester.core.template.TemplateResolver
import com.simdea.deeplinktester.data.EnvironmentDao
import com.simdea.deeplinktester.data.EnvironmentEntity
import com.simdea.deeplinktester.data.EnvironmentVariableEntity
import com.simdea.deeplinktester.data.EnvironmentWithVariables
import com.simdea.deeplinktester.data.preferences.ActiveEnvironmentPreferences
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class EnvironmentImportSummary(
    val createdEnvironments: Int,
    val updatedEnvironments: Int,
    val addedVariables: Int,
    val updatedVariables: Int
)

data class ResolvedLaunchPayload(
    val uri: String,
    val intentConfig: IntentConfig,
    val missingKeys: Set<String>
)

class EnvironmentsViewModel(
    private val environmentDao: EnvironmentDao,
    private val preferences: ActiveEnvironmentPreferences
) : ViewModel() {

    val environments: StateFlow<List<EnvironmentWithVariables>> =
        environmentDao.getAllWithVariables()
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = emptyList()
            )

    val activeEnvironmentId: StateFlow<Int?> =
        preferences.activeEnvironmentIdFlow
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = null
            )

    val activeEnvironment: StateFlow<EnvironmentWithVariables?> =
        combine(environments, activeEnvironmentId) { list, activeId ->
            if (activeId == null) null else list.firstOrNull { it.environment.id == activeId }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = null
        )

    val activeVariablesMap: StateFlow<Map<String, EnvironmentVariableValue>> =
        activeEnvironment
            .map { env ->
                if (env == null) {
                    emptyMap()
                } else {
                    env.variables
                        .filter { it.key.isNotBlank() }
                        .associate { variable ->
                            variable.key.trim() to EnvironmentVariableValue(
                                value = variable.value,
                                isSecret = variable.isSecret
                            )
                        }
                }
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = emptyMap()
            )

    fun selectEnvironment(environmentId: Int?) {
        viewModelScope.launch {
            preferences.setActiveEnvironmentId(environmentId)
        }
    }

    suspend fun createEnvironmentAndGetId(
        name: String,
        activate: Boolean = true
    ): Int? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        val newId = environmentDao.insertEnvironment(
            EnvironmentEntity(name = trimmed)
        ).toInt()
        if (activate) {
            preferences.setActiveEnvironmentId(newId)
        }
        return newId
    }

    fun createEnvironment(name: String, activate: Boolean = true) {
        viewModelScope.launch {
            createEnvironmentAndGetId(name, activate)
        }
    }

    fun renameEnvironment(environment: EnvironmentEntity, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            environmentDao.updateEnvironment(
                environment.copy(
                    name = trimmed,
                    updatedAt = System.currentTimeMillis(),
                    syncState = SyncState.PENDING_UPLOAD
                )
            )
        }
    }

    fun duplicateEnvironment(
        source: EnvironmentWithVariables,
        newName: String? = null,
        activate: Boolean = false
    ) {
        viewModelScope.launch {
            val targetName = newName?.trim()?.takeIf { it.isNotEmpty() }
                ?: "${source.environment.name} (Copy)"
            val newId = environmentDao.insertEnvironment(
                EnvironmentEntity(name = targetName)
            ).toInt()
            if (source.variables.isNotEmpty()) {
                environmentDao.insertVariables(
                    source.variables.map { variable ->
                        EnvironmentVariableEntity(
                            environmentId = newId,
                            key = variable.key,
                            value = variable.value,
                            isSecret = variable.isSecret
                        )
                    }
                )
            }
            if (activate) {
                preferences.setActiveEnvironmentId(newId)
            }
        }
    }

    fun deleteEnvironment(environment: EnvironmentEntity) {
        viewModelScope.launch {
            if (activeEnvironmentId.value == environment.id) {
                preferences.setActiveEnvironmentId(null)
            }
            if (environment.remoteId != null) {
                val now = System.currentTimeMillis()
                environmentDao.updateEnvironment(
                    environment.copy(
                        deletedAt = now,
                        updatedAt = now,
                        syncState = SyncState.PENDING_DELETE
                    )
                )
            } else {
                environmentDao.deleteEnvironment(environment)
            }
        }
    }

    fun upsertVariable(
        environmentId: Int,
        key: String,
        value: String,
        isSecret: Boolean,
        existingVariableId: Int = 0
    ) {
        val trimmedKey = key.trim()
        if (trimmedKey.isEmpty()) return
        viewModelScope.launch {
            if (existingVariableId != 0) {
                environmentDao.updateVariable(
                    EnvironmentVariableEntity(
                        id = existingVariableId,
                        environmentId = environmentId,
                        key = trimmedKey,
                        value = value,
                        isSecret = isSecret
                    )
                )
            } else {
                val existing = environmentDao.getVariablesForEnvironment(environmentId)
                    .first()
                    .firstOrNull { it.key == trimmedKey }
                if (existing != null) {
                    environmentDao.updateVariable(
                        existing.copy(value = value, isSecret = isSecret)
                    )
                } else {
                    environmentDao.insertVariable(
                        EnvironmentVariableEntity(
                            environmentId = environmentId,
                            key = trimmedKey,
                            value = value,
                            isSecret = isSecret
                        )
                    )
                }
            }
            touchEnvironmentSync(environmentId)
        }
    }

    fun deleteVariable(variable: EnvironmentVariableEntity) {
        viewModelScope.launch {
            environmentDao.deleteVariable(variable)
            touchEnvironmentSync(variable.environmentId)
        }
    }

    fun toggleVariableSecret(variable: EnvironmentVariableEntity) {
        viewModelScope.launch {
            environmentDao.updateVariable(variable.copy(isSecret = !variable.isSecret))
            touchEnvironmentSync(variable.environmentId)
        }
    }

    private suspend fun touchEnvironmentSync(environmentId: Int) {
        val env = environmentDao.getEnvironmentById(environmentId) ?: return
        environmentDao.updateEnvironment(
            env.copy(
                updatedAt = System.currentTimeMillis(),
                syncState = SyncState.PENDING_UPLOAD
            )
        )
    }

    fun resolveTemplate(template: String, maskSecrets: Boolean = false): ResolvedTemplate {
        return TemplateResolver.resolve(
            template = template,
            variables = activeVariablesMap.value,
            maskSecrets = maskSecrets
        )
    }

    fun resolveDeeplink(
        uri: String,
        intentConfig: IntentConfigSpec? = null,
        maskSecrets: Boolean = false
    ): ResolvedDeeplink {
        return TemplateResolver.resolveDeeplink(
            uri = uri,
            intentConfig = intentConfig,
            variables = activeVariablesMap.value,
            maskSecrets = maskSecrets
        )
    }

    fun redactSecrets(text: String): String {
        return TemplateResolver.redactSecrets(
            text = text,
            variables = activeVariablesMap.value
        )
    }

    fun resolveForLaunch(uri: String, intentConfig: IntentConfig): ResolvedLaunchPayload {
        return resolveForLaunch(uri, intentConfig, activeVariablesMap.value)
    }

    suspend fun exportEnvironments(): List<EnvironmentSpec> {
        return exportEnvironmentsFromDao(environmentDao)
    }

    suspend fun importEnvironments(specs: List<EnvironmentSpec>): EnvironmentImportSummary {
        return importEnvironmentsIntoDao(environmentDao, specs)
    }

    companion object {
        internal suspend fun exportEnvironmentsFromDao(
            environmentDao: EnvironmentDao
        ): List<EnvironmentSpec> {
            return environmentDao.getAllWithVariables().first().map { envWithVars ->
                EnvironmentSpec(
                    name = envWithVars.environment.name,
                    variables = envWithVars.variables.map { variable ->
                        EnvironmentVariableSpec(
                            key = variable.key,
                            value = variable.value,
                            isSecret = variable.isSecret
                        )
                    }
                )
            }
        }

        internal suspend fun importEnvironmentsIntoDao(
            environmentDao: EnvironmentDao,
            specs: List<EnvironmentSpec>
        ): EnvironmentImportSummary {
            var createdEnvironments = 0
            var updatedEnvironments = 0
            var addedVariables = 0
            var updatedVariables = 0

            val existingAll = environmentDao.getAllWithVariables().first()
            val byName = existingAll.associateBy { it.environment.name.trim() }.toMutableMap()

            for (spec in specs) {
                val envName = spec.name.trim()
                if (envName.isEmpty()) continue

                val existing = byName[envName]
                if (existing == null) {
                    val envId = environmentDao.insertEnvironment(
                        EnvironmentEntity(name = envName)
                    ).toInt()
                    val validVars = spec.variables
                        .mapNotNull { variable ->
                            val k = variable.key.trim()
                            if (k.isEmpty()) null
                            else EnvironmentVariableEntity(
                                environmentId = envId,
                                key = k,
                                value = variable.value,
                                isSecret = variable.isSecret
                            )
                        }
                        .distinctBy { it.key }
                    if (validVars.isNotEmpty()) {
                        environmentDao.insertVariables(validVars)
                        addedVariables += validVars.size
                    }
                    createdEnvironments++
                    byName[envName] = EnvironmentWithVariables(
                        environment = EnvironmentEntity(id = envId, name = envName),
                        variables = validVars
                    )
                } else {
                    val existingVarsByKey = existing.variables.associateBy { it.key.trim() }.toMutableMap()
                    var touched = false
                    for (variable in spec.variables) {
                        val key = variable.key.trim()
                        if (key.isEmpty()) continue
                        val prev = existingVarsByKey[key]
                        if (prev == null) {
                            val inserted = EnvironmentVariableEntity(
                                environmentId = existing.environment.id,
                                key = key,
                                value = variable.value,
                                isSecret = variable.isSecret
                            )
                            val newVarId = environmentDao.insertVariable(inserted).toInt()
                            existingVarsByKey[key] = inserted.copy(id = newVarId)
                            addedVariables++
                            touched = true
                        } else if (variable.value.isNotEmpty() && prev.value != variable.value) {
                            // Preserve local non-empty secrets when an imported bundle stripped them to ""
                            val updated = prev.copy(
                                value = variable.value,
                                isSecret = prev.isSecret || variable.isSecret
                            )
                            environmentDao.updateVariable(updated)
                            existingVarsByKey[key] = updated
                            updatedVariables++
                            touched = true
                        }
                    }
                    if (touched) {
                        updatedEnvironments++
                    }
                }
            }

            return EnvironmentImportSummary(
                createdEnvironments = createdEnvironments,
                updatedEnvironments = updatedEnvironments,
                addedVariables = addedVariables,
                updatedVariables = updatedVariables
            )
        }

        fun resolveForLaunch(
            uri: String,
            intentConfig: IntentConfig,
            variables: Map<String, EnvironmentVariableValue>
        ): ResolvedLaunchPayload {
            val missing = linkedSetOf<String>()
            fun resolveField(value: String): String {
                val res = TemplateResolver.resolve(value, variables, maskSecrets = false)
                missing.addAll(res.missingKeys)
                return res.resolved
            }

            val resolvedUri = resolveField(uri)
            val resolvedConfig = intentConfig.copy(
                action = resolveField(intentConfig.action),
                categories = intentConfig.categories.map { resolveField(it) },
                targetPackage = intentConfig.targetPackage?.let { resolveField(it) },
                targetComponent = intentConfig.targetComponent?.let { resolveField(it) },
                mimeType = intentConfig.mimeType?.let { resolveField(it) },
                extras = intentConfig.extras.map { extra ->
                    extra.copy(value = resolveField(extra.value))
                }
            )
            return ResolvedLaunchPayload(
                uri = resolvedUri,
                intentConfig = resolvedConfig,
                missingKeys = missing
            )
        }

        fun provideFactory(
            environmentDao: EnvironmentDao,
            preferences: ActiveEnvironmentPreferences
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                if (modelClass.isAssignableFrom(EnvironmentsViewModel::class.java)) {
                    return EnvironmentsViewModel(environmentDao, preferences) as T
                }
                throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
            }
        }
    }
}
