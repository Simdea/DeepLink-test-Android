package com.simdea.deeplinktester.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.simdea.deeplinktester.core.model.CollectionSpec
import com.simdea.deeplinktester.core.model.DeepLinkBundleV2
import com.simdea.deeplinktester.core.model.DeepLinkSpec
import com.simdea.deeplinktester.core.model.ExtraType
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.core.model.IntentConfigSpec
import com.simdea.deeplinktester.core.model.IntentExtra
import com.simdea.deeplinktester.core.model.IntentExtraSpec
import com.simdea.deeplinktester.core.model.IntentFlag
import com.simdea.deeplinktester.core.sync.SyncState
import com.simdea.deeplinktester.data.Collection
import com.simdea.deeplinktester.data.CollectionWithDeeplinkCount
import com.simdea.deeplinktester.data.Deeplink
import com.simdea.deeplinktester.data.DeeplinkCollectionCrossRef
import com.simdea.deeplinktester.data.DeeplinkDao
import com.simdea.deeplinktester.data.DeeplinkWithCollections
import com.simdea.deeplinktester.data.EnvironmentDao
import com.simdea.deeplinktester.di.AppContainer
import com.simdea.deeplinktester.ui.environments.EnvironmentsViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant

data class ImportSummary(
    val addedDeeplinks: Int,
    val createdCollections: Int,
    val linkedCollections: Int,
    val createdEnvironments: Int = 0,
    val updatedEnvironments: Int = 0
)

class HistoryViewModel(
    private val deeplinkDao: DeeplinkDao,
    private val environmentDao: EnvironmentDao? = null
) : ViewModel() {

    private val _showOnlyFavorites = MutableStateFlow(false)
    val showOnlyFavorites: StateFlow<Boolean> = _showOnlyFavorites.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _collectionSearchQuery = MutableStateFlow("")
    val collectionSearchQuery: StateFlow<String> = _collectionSearchQuery.asStateFlow()

    private val _selectedCollectionId = MutableStateFlow<Int?>(null)
    val selectedCollectionId: StateFlow<Int?> = _selectedCollectionId.asStateFlow()

    val history: StateFlow<List<DeeplinkWithCollections>> = combine(
        deeplinkDao.getAll(),
        _showOnlyFavorites,
        _searchQuery,
        _selectedCollectionId
    ) { deeplinks, onlyFavorites, query, collectionId ->
        val filteredByFavorites = if (onlyFavorites) {
            deeplinks.filter { it.deeplink.isFavorite }
        } else {
            deeplinks
        }
        val filteredBySearch = if (query.isBlank()) {
            filteredByFavorites
        } else {
            filteredByFavorites.filter { it.deeplink.deeplink.contains(query, ignoreCase = true) }
        }
        if (collectionId == null) {
            filteredBySearch
        } else {
            filteredBySearch.filter { it.collections.any { c -> c.collectionId == collectionId } }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val deeplinksInSelectedCollection: StateFlow<List<DeeplinkWithCollections>> = combine(
        history,
        _selectedCollectionId
    ) { history, collectionId ->
        if (collectionId == null) {
            emptyList()
        } else {
            history.filter { it.collections.any { c -> c.collectionId == collectionId } }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    fun onSearchQueryChanged(query: String) {
        _searchQuery.value = query
    }

    fun onCollectionSearchQueryChanged(query: String) {
        _collectionSearchQuery.value = query
    }

    fun onCollectionSelected(collectionId: Int?) {
        _selectedCollectionId.value = collectionId
    }

    fun toggleShowOnlyFavorites() {
        _showOnlyFavorites.value = !_showOnlyFavorites.value
    }

    fun addDeeplink(deeplink: Deeplink) {
        viewModelScope.launch {
            val deeplinkToInsert = if (deeplink.title.isBlank()) {
                deeplink.copy(title = deeplink.deeplink)
            } else {
                deeplink
            }
            deeplinkDao.insert(deeplinkToInsert)
        }
    }

    fun removeDeeplink(deeplink: Deeplink) {
        viewModelScope.launch {
            if (deeplink.remoteId != null) {
                val now = System.currentTimeMillis()
                deeplinkDao.update(
                    deeplink.copy(
                        deletedAt = now,
                        updatedAt = now,
                        syncState = SyncState.PENDING_DELETE
                    )
                )
            } else {
                deeplinkDao.delete(deeplink)
            }
        }
    }

    fun toggleFavorite(deeplink: Deeplink) {
        viewModelScope.launch {
            deeplinkDao.update(
                deeplink.copy(
                    isFavorite = !deeplink.isFavorite,
                    updatedAt = System.currentTimeMillis(),
                    syncState = SyncState.PENDING_UPLOAD
                )
            )
        }
    }

    private val _selectedDeeplinkId = MutableStateFlow<Int?>(null)

    fun selectDeeplink(id: Int?) {
        _selectedDeeplinkId.value = id
    }

    private val _refreshTrigger = MutableStateFlow(0)
    fun triggerRefresh() {
        _refreshTrigger.value++
    }

    val selectedDeeplink: StateFlow<DeeplinkWithCollections?> = combine(
        _selectedDeeplinkId,
        history,
        _refreshTrigger
    ) { id, deeplinks, _ ->
        if (id == null) {
            null
        } else {
            deeplinks.find { it.deeplink.id == id }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun updateDeeplink(deeplink: Deeplink) {
        viewModelScope.launch {
            deeplinkDao.update(
                deeplink.copy(
                    updatedAt = System.currentTimeMillis(),
                    syncState = SyncState.PENDING_UPLOAD
                )
            )
        }
    }

    val collections: StateFlow<List<Collection>> = deeplinkDao.getAllCollections()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val collectionsWithDeeplinkCount: StateFlow<List<CollectionWithDeeplinkCount>> =
        combine(
            deeplinkDao.getCollectionsWithDeeplinkCount(),
            _collectionSearchQuery
        ) { collections, query ->
            if (query.isBlank()) {
                collections
            } else {
                collections.filter { it.collection.name.contains(query, ignoreCase = true) }
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    suspend fun addCollectionAndGetId(name: String): Long {
        return deeplinkDao.insertCollection(Collection(name = name))
    }

    fun addCollection(name: String) {
        viewModelScope.launch {
            deeplinkDao.insertCollection(Collection(name = name))
        }
    }

    fun addDeeplinkToCollection(deeplinkId: Int, collectionId: Int) {
        viewModelScope.launch {
            deeplinkDao.insertDeeplinkCollectionCrossRef(
                DeeplinkCollectionCrossRef(
                    deeplinkId = deeplinkId,
                    collectionId = collectionId
                )
            )
        }
    }

    fun updateCollection(collection: Collection) {
        viewModelScope.launch {
            deeplinkDao.updateCollection(
                collection.copy(
                    updatedAt = System.currentTimeMillis(),
                    syncState = SyncState.PENDING_UPLOAD
                )
            )
        }
    }

    fun deleteCollection(collection: Collection) {
        viewModelScope.launch {
            if (collection.collectionId == _selectedCollectionId.value) {
                _selectedCollectionId.value = null
            }
            if (collection.remoteId != null) {
                val now = System.currentTimeMillis()
                deeplinkDao.updateCollection(
                    collection.copy(
                        deletedAt = now,
                        updatedAt = now,
                        syncState = SyncState.PENDING_DELETE
                    )
                )
            } else {
                deeplinkDao.deleteCollection(collection)
            }
        }
    }

    fun removeDeeplinkFromCollection(deeplinkId: Int, collectionId: Int) {
        viewModelScope.launch {
            deeplinkDao.deleteDeeplinkCollectionCrossRef(
                DeeplinkCollectionCrossRef(
                    deeplinkId = deeplinkId,
                    collectionId = collectionId
                )
            )
        }
    }

    suspend fun buildExportBundle(
        selectedCollectionIds: Set<Int>? = null,
        includeEnvironments: Boolean = true
    ): DeepLinkBundleV2 {
        val allHistory = deeplinkDao.getAll().first()
        val allCollections = deeplinkDao.getAllCollections().first()

        val targetCollections = if (selectedCollectionIds == null) {
            allCollections
        } else {
            allCollections.filter { it.collectionId in selectedCollectionIds }
        }
        val targetCollectionIdSet = targetCollections.map { it.collectionId }.toSet()

        val itemsByCollectionId = mutableMapOf<Int, MutableList<DeepLinkSpec>>()
        val uncategorized = mutableListOf<DeepLinkSpec>()

        for (entry in allHistory) {
            val spec = DeepLinkSpec(
                title = entry.deeplink.title,
                uri = entry.deeplink.deeplink,
                timestamp = entry.deeplink.timestamp,
                isFavorite = entry.deeplink.isFavorite,
                intentConfig = IntentConfig.fromJsonOrNull(entry.deeplink.intentConfigJson)
                    ?.takeIf { !it.isDefault() }
                    ?.toSpec()
            )
            if (entry.collections.isEmpty()) {
                if (selectedCollectionIds == null) {
                    uncategorized.add(spec)
                }
            } else {
                for (collection in entry.collections) {
                    if (collection.collectionId in targetCollectionIdSet) {
                        itemsByCollectionId
                            .getOrPut(collection.collectionId) { mutableListOf() }
                            .add(spec)
                    }
                }
            }
        }

        val collectionSpecs = targetCollections.map { collection ->
            CollectionSpec(
                name = collection.name,
                items = itemsByCollectionId[collection.collectionId].orEmpty()
            )
        }

        val environments = if (includeEnvironments && environmentDao != null) {
            EnvironmentsViewModel.exportEnvironmentsFromDao(environmentDao)
        } else {
            emptyList()
        }

        return DeepLinkBundleV2(
            schemaVersion = DeepLinkBundleV2.CURRENT_SCHEMA_VERSION,
            exportedAt = Instant.now().toString(),
            environments = environments,
            collections = collectionSpecs,
            deeplinks = uncategorized
        )
    }

    suspend fun importBundle(bundle: DeepLinkBundleV2): ImportSummary {
        val existingHistory = deeplinkDao.getAll().first()
        val existingByUri = existingHistory
            .associate { it.deeplink.deeplink to it.deeplink.id }
            .toMutableMap()
        val existingLinks = existingHistory
            .flatMap { entry ->
                entry.collections.map { col -> entry.deeplink.id to col.collectionId }
            }
            .toMutableSet()

        val collectionsByName = deeplinkDao.getAllCollections().first()
            .associate { it.name to it.collectionId }
            .toMutableMap()

        var addedDeeplinks = 0
        var createdCollections = 0
        var linkedCollections = 0

        suspend fun ensureDeeplinkId(spec: DeepLinkSpec): Int {
            val existingId = existingByUri[spec.uri]
            if (existingId != null) return existingId

            val timestamp = if (spec.timestamp > 0L) spec.timestamp else System.currentTimeMillis()
            val title = spec.title.ifBlank { spec.uri }
            val intentConfigJson = spec.intentConfig
                ?.toIntentConfig()
                ?.takeIf { !it.isDefault() }
                ?.toJson()
            deeplinkDao.insert(
                Deeplink(
                    title = title,
                    deeplink = spec.uri,
                    timestamp = timestamp,
                    isFavorite = spec.isFavorite,
                    intentConfigJson = intentConfigJson
                )
            )
            val insertedId = deeplinkDao.getAll().first()
                .filter { it.deeplink.deeplink == spec.uri }
                .maxByOrNull { it.deeplink.id }
                ?.deeplink?.id
                ?: error("Failed to retrieve inserted deeplink ID for ${spec.uri}")

            existingByUri[spec.uri] = insertedId
            addedDeeplinks++
            return insertedId
        }

        for (collectionSpec in bundle.collections) {
            val colName = collectionSpec.name.trim()
            if (colName.isEmpty()) {
                for (item in collectionSpec.items) {
                    ensureDeeplinkId(item)
                }
                continue
            }

            val collectionId = collectionsByName[colName] ?: run {
                val newId = deeplinkDao.insertCollection(Collection(name = colName)).toInt()
                collectionsByName[colName] = newId
                createdCollections++
                newId
            }

            for (item in collectionSpec.items) {
                val deeplinkId = ensureDeeplinkId(item)
                val linkKey = deeplinkId to collectionId
                if (existingLinks.add(linkKey)) {
                    deeplinkDao.insertDeeplinkCollectionCrossRef(
                        DeeplinkCollectionCrossRef(
                            deeplinkId = deeplinkId,
                            collectionId = collectionId
                        )
                    )
                    linkedCollections++
                }
            }
        }

        for (spec in bundle.deeplinks) {
            ensureDeeplinkId(spec)
        }

        val envSummary = if (environmentDao != null && bundle.environments.isNotEmpty()) {
            EnvironmentsViewModel.importEnvironmentsIntoDao(environmentDao, bundle.environments)
        } else {
            null
        }

        return ImportSummary(
            addedDeeplinks = addedDeeplinks,
            createdCollections = createdCollections,
            linkedCollections = linkedCollections,
            createdEnvironments = envSummary?.createdEnvironments ?: 0,
            updatedEnvironments = envSummary?.updatedEnvironments ?: 0
        )
    }

    private fun IntentConfig.toSpec(): IntentConfigSpec = IntentConfigSpec(
        action = action,
        targetPackage = targetPackage,
        category = categories.firstOrNull(),
        flags = flags.map { it.name },
        extras = extras.map { extra ->
            IntentExtraSpec(
                key = extra.key,
                type = extra.type.name.lowercase(),
                value = extra.value
            )
        }
    )

    private fun IntentConfigSpec.toIntentConfig(): IntentConfig = IntentConfig(
        action = action?.takeIf { it.isNotBlank() } ?: IntentConfig.DEFAULT_ACTION,
        categories = category?.takeIf { it.isNotBlank() }?.let { listOf(it) } ?: emptyList(),
        flags = flags.mapNotNull { IntentFlag.fromNameOrNull(it) }
            .ifEmpty { listOf(IntentFlag.FLAG_ACTIVITY_NEW_TASK) },
        targetPackage = targetPackage,
        extras = extras.map { extra ->
            val type = ExtraType.entries.firstOrNull {
                it.name.equals(extra.type.trim(), ignoreCase = true)
            } ?: ExtraType.STRING
            IntentExtra(key = extra.key, type = type, value = extra.value)
        }
    )

    class HistoryViewModelFactory(private val appContainer: AppContainer) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(HistoryViewModel::class.java)) {
                @Suppress("UNCHECKED_CAST")
                return HistoryViewModel(appContainer.deeplinkDao, appContainer.environmentDao) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class")
        }
    }
}
