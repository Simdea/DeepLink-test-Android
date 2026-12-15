package com.simdea.deeplinktester.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.firebase.firestore.FirebaseFirestore
import com.simdea.deeplinktester.DeepLinkApplication
import com.simdea.deeplinktester.core.sync.SyncState
import com.simdea.deeplinktester.data.Collection
import com.simdea.deeplinktester.data.Deeplink
import com.simdea.deeplinktester.data.DeeplinkCollectionCrossRef
import com.simdea.deeplinktester.data.EnvironmentEntity
import com.simdea.deeplinktester.data.EnvironmentVariableEntity
import com.simdea.deeplinktester.data.SyncDao
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await
import java.util.UUID
import java.util.concurrent.TimeUnit

data class RemoteCollectionDoc(
    val remoteId: String,
    val name: String,
    val updatedAt: Long,
    val deletedAt: Long? = null
)

data class RemoteDeeplinkDoc(
    val remoteId: String,
    val title: String,
    val uri: String,
    val intentConfigJson: String? = null,
    val collectionIds: List<String> = emptyList(),
    val isFavorite: Boolean = false,
    val timestamp: Long = 0L,
    val updatedAt: Long,
    val deletedAt: Long? = null
)

data class RemoteEnvironmentVariableDoc(
    val key: String,
    val value: String,
    val isSecret: Boolean = false
)

data class RemoteEnvironmentDoc(
    val remoteId: String,
    val name: String,
    val variables: List<RemoteEnvironmentVariableDoc> = emptyList(),
    val createdAt: Long = 0L,
    val updatedAt: Long,
    val deletedAt: Long? = null
)

data class SyncRunSummary(
    val pushedCollections: Int = 0,
    val pulledCollections: Int = 0,
    val pushedEnvironments: Int = 0,
    val pulledEnvironments: Int = 0,
    val pushedDeeplinks: Int = 0,
    val pulledDeeplinks: Int = 0
)

interface CloudSyncRemote {
    suspend fun fetchCollections(uid: String): List<RemoteCollectionDoc>
    suspend fun upsertCollection(uid: String, doc: RemoteCollectionDoc)
    suspend fun fetchEnvironments(uid: String): List<RemoteEnvironmentDoc>
    suspend fun upsertEnvironment(uid: String, doc: RemoteEnvironmentDoc)
    suspend fun fetchDeeplinks(uid: String): List<RemoteDeeplinkDoc>
    suspend fun upsertDeeplink(uid: String, doc: RemoteDeeplinkDoc)
}

class FirebaseCloudSyncRemote(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) : CloudSyncRemote {

    override suspend fun fetchCollections(uid: String): List<RemoteCollectionDoc> {
        val snap = firestore.collection("users").document(uid)
            .collection("collections").get().await()
        return snap.documents.mapNotNull { doc ->
            val name = doc.getString("name") ?: return@mapNotNull null
            RemoteCollectionDoc(
                remoteId = doc.id,
                name = name,
                updatedAt = doc.getLong("updatedAt") ?: 0L,
                deletedAt = doc.getLong("deletedAt")
            )
        }
    }

    override suspend fun upsertCollection(uid: String, doc: RemoteCollectionDoc) {
        val payload = hashMapOf<String, Any?>(
            "name" to doc.name,
            "updatedAt" to doc.updatedAt,
            "deletedAt" to doc.deletedAt
        )
        firestore.collection("users").document(uid)
            .collection("collections").document(doc.remoteId)
            .set(payload).await()
    }

    override suspend fun fetchEnvironments(uid: String): List<RemoteEnvironmentDoc> {
        val snap = firestore.collection("users").document(uid)
            .collection("environments").get().await()
        return snap.documents.mapNotNull { doc ->
            val name = doc.getString("name") ?: return@mapNotNull null
            val rawVars = doc.get("variables") as? List<*> ?: emptyList<Any>()
            val vars = rawVars.mapNotNull { entry ->
                val map = entry as? Map<*, *> ?: return@mapNotNull null
                val key = map["key"] as? String ?: return@mapNotNull null
                RemoteEnvironmentVariableDoc(
                    key = key,
                    value = map["value"] as? String ?: "",
                    isSecret = map["isSecret"] as? Boolean ?: false
                )
            }
            RemoteEnvironmentDoc(
                remoteId = doc.id,
                name = name,
                variables = vars,
                createdAt = doc.getLong("createdAt") ?: 0L,
                updatedAt = doc.getLong("updatedAt") ?: 0L,
                deletedAt = doc.getLong("deletedAt")
            )
        }
    }

    override suspend fun upsertEnvironment(uid: String, doc: RemoteEnvironmentDoc) {
        val varsPayload = doc.variables.map { variable ->
            hashMapOf(
                "key" to variable.key,
                "value" to variable.value,
                "isSecret" to variable.isSecret
            )
        }
        val payload = hashMapOf<String, Any?>(
            "name" to doc.name,
            "variables" to varsPayload,
            "createdAt" to doc.createdAt,
            "updatedAt" to doc.updatedAt,
            "deletedAt" to doc.deletedAt
        )
        firestore.collection("users").document(uid)
            .collection("environments").document(doc.remoteId)
            .set(payload).await()
    }

    override suspend fun fetchDeeplinks(uid: String): List<RemoteDeeplinkDoc> {
        val snap = firestore.collection("users").document(uid)
            .collection("deeplinks").get().await()
        return snap.documents.mapNotNull { doc ->
            val uri = doc.getString("uri") ?: return@mapNotNull null
            val collectionIds = (doc.get("collectionIds") as? List<*>)
                ?.mapNotNull { it as? String }
                .orEmpty()
            RemoteDeeplinkDoc(
                remoteId = doc.id,
                title = doc.getString("title") ?: uri,
                uri = uri,
                intentConfigJson = doc.getString("intentConfig"),
                collectionIds = collectionIds,
                isFavorite = doc.getBoolean("isFavorite") ?: false,
                timestamp = doc.getLong("timestamp") ?: 0L,
                updatedAt = doc.getLong("updatedAt") ?: 0L,
                deletedAt = doc.getLong("deletedAt")
            )
        }
    }

    override suspend fun upsertDeeplink(uid: String, doc: RemoteDeeplinkDoc) {
        val payload = hashMapOf<String, Any?>(
            "title" to doc.title,
            "uri" to doc.uri,
            "intentConfig" to doc.intentConfigJson,
            "collectionIds" to doc.collectionIds,
            "isFavorite" to doc.isFavorite,
            "timestamp" to doc.timestamp,
            "updatedAt" to doc.updatedAt,
            "deletedAt" to doc.deletedAt
        )
        firestore.collection("users").document(uid)
            .collection("deeplinks").document(doc.remoteId)
            .set(payload).await()
    }
}

class CloudSyncEngine(
    private val syncDao: SyncDao,
    private val remote: CloudSyncRemote
) {
    suspend fun sync(uid: String, includeSecretValues: Boolean): SyncRunSummary {
        var pushedCollections = 0
        var pulledCollections = 0
        var pushedEnvironments = 0
        var pulledEnvironments = 0
        var pushedDeeplinks = 0
        var pulledDeeplinks = 0

        // 1. Sync Collections (last-write-wins by updatedAt)
        val remoteCollections = remote.fetchCollections(uid).associateBy { it.remoteId }
        val localCollections = syncDao.getAllCollectionsForSync()
        val localCollectionsByRemoteId = localCollections
            .filter { it.remoteId != null }
            .associateBy { it.remoteId!! }
            .toMutableMap()

        for (local in localCollections) {
            val remoteId = local.remoteId ?: UUID.randomUUID().toString()
            val remoteDoc = remoteCollections[remoteId]
            val shouldPush = local.remoteId == null ||
                local.syncState != SyncState.SYNCED ||
                remoteDoc == null ||
                local.updatedAt > remoteDoc.updatedAt

            if (shouldPush && (remoteDoc == null || local.updatedAt >= remoteDoc.updatedAt)) {
                val doc = RemoteCollectionDoc(
                    remoteId = remoteId,
                    name = local.name,
                    updatedAt = local.updatedAt,
                    deletedAt = local.deletedAt
                )
                remote.upsertCollection(uid, doc)
                val updatedLocal = local.copy(
                    remoteId = remoteId,
                    syncState = SyncState.SYNCED
                )
                syncDao.updateCollection(updatedLocal)
                localCollectionsByRemoteId[remoteId] = updatedLocal
                pushedCollections++
            }
        }

        for ((remoteId, remoteDoc) in remoteCollections) {
            val existing = localCollectionsByRemoteId[remoteId]
                ?: syncDao.getActiveCollectionByName(remoteDoc.name)
            if (existing == null) {
                if (remoteDoc.deletedAt == null) {
                    val insertedId = syncDao.insertCollection(
                        Collection(
                            name = remoteDoc.name,
                            remoteId = remoteId,
                            updatedAt = remoteDoc.updatedAt,
                            deletedAt = null,
                            syncState = SyncState.SYNCED
                        )
                    ).toInt()
                    localCollectionsByRemoteId[remoteId] = Collection(
                        collectionId = insertedId,
                        name = remoteDoc.name,
                        remoteId = remoteId,
                        updatedAt = remoteDoc.updatedAt,
                        deletedAt = null,
                        syncState = SyncState.SYNCED
                    )
                    pulledCollections++
                }
            } else if (remoteDoc.updatedAt > existing.updatedAt || existing.remoteId == null) {
                val merged = existing.copy(
                    name = remoteDoc.name,
                    remoteId = remoteId,
                    updatedAt = remoteDoc.updatedAt,
                    deletedAt = remoteDoc.deletedAt,
                    syncState = SyncState.SYNCED
                )
                syncDao.updateCollection(merged)
                localCollectionsByRemoteId[remoteId] = merged
                pulledCollections++
            }
        }

        // 2. Sync Environments (last-write-wins; optionally strip isSecret values)
        val remoteEnvs = remote.fetchEnvironments(uid).associateBy { it.remoteId }
        val localEnvs = syncDao.getAllEnvironmentsWithVariablesForSync()
        val localEnvsByRemoteId = localEnvs
            .filter { it.environment.remoteId != null }
            .associateBy { it.environment.remoteId!! }
            .toMutableMap()

        for (localWithVars in localEnvs) {
            val env = localWithVars.environment
            val remoteId = env.remoteId ?: UUID.randomUUID().toString()
            val remoteDoc = remoteEnvs[remoteId]
            val shouldPush = env.remoteId == null ||
                env.syncState != SyncState.SYNCED ||
                remoteDoc == null ||
                env.updatedAt > remoteDoc.updatedAt

            if (shouldPush && (remoteDoc == null || env.updatedAt >= remoteDoc.updatedAt)) {
                val doc = RemoteEnvironmentDoc(
                    remoteId = remoteId,
                    name = env.name,
                    variables = localWithVars.variables.map { v ->
                        RemoteEnvironmentVariableDoc(
                            key = v.key,
                            value = if (v.isSecret && !includeSecretValues) "" else v.value,
                            isSecret = v.isSecret
                        )
                    },
                    createdAt = env.createdAt,
                    updatedAt = env.updatedAt,
                    deletedAt = env.deletedAt
                )
                remote.upsertEnvironment(uid, doc)
                val updatedEnv = env.copy(
                    remoteId = remoteId,
                    syncState = SyncState.SYNCED
                )
                syncDao.updateEnvironment(updatedEnv)
                localEnvsByRemoteId[remoteId] = localWithVars.copy(environment = updatedEnv)
                pushedEnvironments++
            }
        }

        for ((remoteId, remoteDoc) in remoteEnvs) {
            val existingWithVars = localEnvsByRemoteId[remoteId]
                ?: syncDao.getActiveEnvironmentByName(remoteDoc.name)?.let { env ->
                    localEnvs.firstOrNull { it.environment.id == env.id }
                }

            if (existingWithVars == null) {
                if (remoteDoc.deletedAt == null) {
                    val newEnvId = syncDao.insertEnvironment(
                        EnvironmentEntity(
                            name = remoteDoc.name,
                            createdAt = remoteDoc.createdAt.takeIf { it > 0L } ?: remoteDoc.updatedAt,
                            remoteId = remoteId,
                            updatedAt = remoteDoc.updatedAt,
                            deletedAt = null,
                            syncState = SyncState.SYNCED
                        )
                    ).toInt()
                    syncDao.insertVariables(
                        remoteDoc.variables.map { v ->
                            EnvironmentVariableEntity(
                                environmentId = newEnvId,
                                key = v.key,
                                value = v.value,
                                isSecret = v.isSecret
                            )
                        }
                    )
                    pulledEnvironments++
                }
            } else if (remoteDoc.updatedAt > existingWithVars.environment.updatedAt ||
                existingWithVars.environment.remoteId == null
            ) {
                val existingSecretsByKey = existingWithVars.variables
                    .filter { it.isSecret && it.value.isNotEmpty() }
                    .associate { it.key to it.value }

                val envId = existingWithVars.environment.id
                syncDao.updateEnvironment(
                    existingWithVars.environment.copy(
                        name = remoteDoc.name,
                        remoteId = remoteId,
                        updatedAt = remoteDoc.updatedAt,
                        deletedAt = remoteDoc.deletedAt,
                        syncState = SyncState.SYNCED
                    )
                )
                syncDao.deleteVariablesForEnvironment(envId)
                syncDao.insertVariables(
                    remoteDoc.variables.map { v ->
                        val resolvedValue = if (v.isSecret && v.value.isEmpty()) {
                            existingSecretsByKey[v.key].orEmpty()
                        } else {
                            v.value
                        }
                        EnvironmentVariableEntity(
                            environmentId = envId,
                            key = v.key,
                            value = resolvedValue,
                            isSecret = v.isSecret
                        )
                    }
                )
                pulledEnvironments++
            }
        }

        // Refresh collection mapping for deeplink cross-refs
        val refreshedCollectionsByLocalId = syncDao.getAllCollectionsForSync()
            .associateBy { it.collectionId }
        val refreshedCollectionsByRemoteId = refreshedCollectionsByLocalId.values
            .filter { it.remoteId != null }
            .associateBy { it.remoteId!! }

        // 3. Sync Deeplinks (last-write-wins by updatedAt)
        val remoteDeeplinks = remote.fetchDeeplinks(uid).associateBy { it.remoteId }
        val localDeeplinks = syncDao.getAllDeeplinksWithCollectionsForSync()
        val localDeeplinksByRemoteId = localDeeplinks
            .map { it.deeplink }
            .filter { it.remoteId != null }
            .associateBy { it.remoteId!! }
            .toMutableMap()

        for (entry in localDeeplinks) {
            val local = entry.deeplink
            val remoteId = local.remoteId ?: UUID.randomUUID().toString()
            val remoteDoc = remoteDeeplinks[remoteId]
            val shouldPush = local.remoteId == null ||
                local.syncState != SyncState.SYNCED ||
                remoteDoc == null ||
                local.updatedAt > remoteDoc.updatedAt

            if (shouldPush && (remoteDoc == null || local.updatedAt >= remoteDoc.updatedAt)) {
                val collectionRemoteIds = entry.collections
                    .mapNotNull { col -> refreshedCollectionsByLocalId[col.collectionId]?.remoteId ?: col.remoteId }
                val doc = RemoteDeeplinkDoc(
                    remoteId = remoteId,
                    title = local.title,
                    uri = local.deeplink,
                    intentConfigJson = local.intentConfigJson,
                    collectionIds = collectionRemoteIds,
                    isFavorite = local.isFavorite,
                    timestamp = local.timestamp,
                    updatedAt = local.updatedAt,
                    deletedAt = local.deletedAt
                )
                remote.upsertDeeplink(uid, doc)
                val updatedLocal = local.copy(
                    remoteId = remoteId,
                    syncState = SyncState.SYNCED
                )
                syncDao.updateDeeplink(updatedLocal)
                localDeeplinksByRemoteId[remoteId] = updatedLocal
                pushedDeeplinks++
            }
        }

        for ((remoteId, remoteDoc) in remoteDeeplinks) {
            val existing = localDeeplinksByRemoteId[remoteId]
            if (existing == null) {
                if (remoteDoc.deletedAt == null) {
                    val insertedId = syncDao.insertDeeplink(
                        Deeplink(
                            title = remoteDoc.title,
                            deeplink = remoteDoc.uri,
                            timestamp = remoteDoc.timestamp.takeIf { it > 0L } ?: remoteDoc.updatedAt,
                            isFavorite = remoteDoc.isFavorite,
                            intentConfigJson = remoteDoc.intentConfigJson,
                            remoteId = remoteId,
                            updatedAt = remoteDoc.updatedAt,
                            deletedAt = null,
                            syncState = SyncState.SYNCED
                        )
                    ).toInt()
                    val crossRefs = remoteDoc.collectionIds
                        .mapNotNull { colRemoteId -> refreshedCollectionsByRemoteId[colRemoteId] }
                        .filter { it.deletedAt == null }
                        .map { col -> DeeplinkCollectionCrossRef(insertedId, col.collectionId) }
                    if (crossRefs.isNotEmpty()) {
                        syncDao.insertCrossRefs(crossRefs)
                    }
                    pulledDeeplinks++
                }
            } else if (remoteDoc.updatedAt > existing.updatedAt) {
                val updated = existing.copy(
                    title = remoteDoc.title,
                    deeplink = remoteDoc.uri,
                    isFavorite = remoteDoc.isFavorite,
                    intentConfigJson = remoteDoc.intentConfigJson,
                    updatedAt = remoteDoc.updatedAt,
                    deletedAt = remoteDoc.deletedAt,
                    syncState = SyncState.SYNCED
                )
                syncDao.updateDeeplink(updated)
                syncDao.deleteCrossRefsForDeeplink(existing.id)
                if (remoteDoc.deletedAt == null) {
                    val crossRefs = remoteDoc.collectionIds
                        .mapNotNull { colRemoteId -> refreshedCollectionsByRemoteId[colRemoteId] }
                        .filter { it.deletedAt == null }
                        .map { col -> DeeplinkCollectionCrossRef(existing.id, col.collectionId) }
                    if (crossRefs.isNotEmpty()) {
                        syncDao.insertCrossRefs(crossRefs)
                    }
                }
                pulledDeeplinks++
            }
        }

        return SyncRunSummary(
            pushedCollections = pushedCollections,
            pulledCollections = pulledCollections,
            pushedEnvironments = pushedEnvironments,
            pulledEnvironments = pulledEnvironments,
            pushedDeeplinks = pushedDeeplinks,
            pulledDeeplinks = pulledDeeplinks
        )
    }
}

class CloudSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? DeepLinkApplication ?: return Result.failure()
        val container = app.container

        val uid = container.authRepository.currentUserId ?: return Result.success()
        val entitlement = container.entitlementRepository.entitlementState.value
        if (!entitlement.hasCloudSync) return Result.success()

        val cloudSyncEnabled = container.userPreferencesRepository.cloudSyncEnabledFlow.first()
        if (!cloudSyncEnabled) return Result.success()

        val includeSecrets = container.userPreferencesRepository.syncEnvironmentSecretsFlow.first()
        val engine = CloudSyncEngine(
            syncDao = container.database.syncDao(),
            remote = FirebaseCloudSyncRemote()
        )

        return runCatching {
            engine.sync(uid = uid, includeSecretValues = includeSecrets)
        }.fold(
            onSuccess = { Result.success() },
            onFailure = {
                if (runAttemptCount < 3) Result.retry() else Result.failure()
            }
        )
    }
}

object CloudSyncScheduler {
    private const val ONE_TIME_WORK_NAME = "deeplink_cloud_sync_now"
    private const val PERIODIC_WORK_NAME = "deeplink_cloud_sync_periodic"

    private val networkConstraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    fun enqueueImmediateSync(context: Context) {
        val request = OneTimeWorkRequestBuilder<CloudSyncWorker>()
            .setConstraints(networkConstraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(ONE_TIME_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    fun schedulePeriodicSync(context: Context) {
        val request = PeriodicWorkRequestBuilder<CloudSyncWorker>(6, TimeUnit.HOURS)
            .setConstraints(networkConstraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(PERIODIC_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    fun cancelSync(context: Context) {
        val wm = WorkManager.getInstance(context.applicationContext)
        wm.cancelUniqueWork(ONE_TIME_WORK_NAME)
        wm.cancelUniqueWork(PERIODIC_WORK_NAME)
    }
}
