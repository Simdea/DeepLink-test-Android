package com.simdea.deeplinktester.sync

import com.simdea.deeplinktester.core.sync.SyncState
import com.simdea.deeplinktester.data.Collection
import com.simdea.deeplinktester.data.Deeplink
import com.simdea.deeplinktester.data.DeeplinkCollectionCrossRef
import com.simdea.deeplinktester.data.DeeplinkWithCollections
import com.simdea.deeplinktester.data.EnvironmentEntity
import com.simdea.deeplinktester.data.EnvironmentVariableEntity
import com.simdea.deeplinktester.data.EnvironmentWithVariables
import com.simdea.deeplinktester.data.SyncDao
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudSyncEngineTest {

    @Test
    fun `bidirectional sync pushes local changes, strips secrets when disabled, and resolves conflicts via updatedAt`() = runTest {
        val syncDao = InMemorySyncDao()
        val remote = InMemoryCloudSyncRemote()

        // Local collection & environment + deeplink
        val localColId = syncDao.insertCollection(
            Collection(name = "Checkout", updatedAt = 200L, syncState = SyncState.PENDING_UPLOAD)
        ).toInt()
        val localEnvId = syncDao.insertEnvironment(
            EnvironmentEntity(name = "Staging", updatedAt = 200L, syncState = SyncState.PENDING_UPLOAD)
        ).toInt()
        syncDao.insertVariables(
            listOf(
                EnvironmentVariableEntity(environmentId = localEnvId, key = "host", value = "stg.app.io", isSecret = false),
                EnvironmentVariableEntity(environmentId = localEnvId, key = "token", value = "local-secret", isSecret = true)
            )
        )
        val localDlId = syncDao.insertDeeplink(
            Deeplink(
                title = "Old Local Title",
                deeplink = "myapp://cart",
                remoteId = "dl-remote-1",
                updatedAt = 100L,
                syncState = SyncState.SYNCED
            )
        ).toInt()
        syncDao.insertCrossRefs(listOf(DeeplinkCollectionCrossRef(localDlId, localColId)))

        // Newer remote version of dl-remote-1 + brand new remote collection
        remote.collections["col-remote-2"] = RemoteCollectionDoc(
            remoteId = "col-remote-2",
            name = "Marketing",
            updatedAt = 300L
        )
        remote.deeplinks["dl-remote-1"] = RemoteDeeplinkDoc(
            remoteId = "dl-remote-1",
            title = "Updated Remote Title",
            uri = "myapp://cart?v=2",
            collectionIds = listOf("col-remote-2"),
            isFavorite = true,
            updatedAt = 500L
        )

        val engine = CloudSyncEngine(syncDao, remote)
        val summary = engine.sync(uid = "user-123", includeSecretValues = false)

        assertEquals(1, summary.pushedCollections)
        assertEquals(1, summary.pulledCollections)
        assertEquals(1, summary.pushedEnvironments)
        assertEquals(1, summary.pulledDeeplinks)

        // Secret value was stripped when pushed to remote
        val pushedEnv = remote.environments.values.single()
        assertEquals("", pushedEnv.variables.first { it.key == "token" }.value)
        assertEquals("stg.app.io", pushedEnv.variables.first { it.key == "host" }.value)

        // Newer remote deeplink won over older local version and linked to pulled Marketing collection
        val syncedDl = syncDao.getDeeplinkByRemoteId("dl-remote-1")
        assertNotNull(syncedDl)
        assertEquals("Updated Remote Title", syncedDl!!.title)
        assertEquals("myapp://cart?v=2", syncedDl.deeplink)
        assertTrue(syncedDl.isFavorite)
        assertEquals(SyncState.SYNCED, syncedDl.syncState)

        val allCols = syncDao.getAllCollectionsForSync()
        assertEquals(2, allCols.size)
        assertTrue(allCols.any { it.name == "Marketing" && it.remoteId == "col-remote-2" })
    }

    @Test
    fun `pulling environment with stripped remote secret preserves existing local secret value`() = runTest {
        val syncDao = InMemorySyncDao()
        val remote = InMemoryCloudSyncRemote()

        val envId = syncDao.insertEnvironment(
            EnvironmentEntity(
                name = "Prod",
                remoteId = "env-prod",
                updatedAt = 100L,
                syncState = SyncState.SYNCED
            )
        ).toInt()
        syncDao.insertVariables(
            listOf(
                EnvironmentVariableEntity(environmentId = envId, key = "api_key", value = "keep-my-local-secret", isSecret = true)
            )
        )

        remote.environments["env-prod"] = RemoteEnvironmentDoc(
            remoteId = "env-prod",
            name = "Prod",
            variables = listOf(
                RemoteEnvironmentVariableDoc(key = "host", value = "api.prod.io", isSecret = false),
                RemoteEnvironmentVariableDoc(key = "api_key", value = "", isSecret = true)
            ),
            updatedAt = 250L
        )

        val engine = CloudSyncEngine(syncDao, remote)
        val summary = engine.sync(uid = "user-123", includeSecretValues = false)

        assertEquals(1, summary.pulledEnvironments)
        val vars = syncDao.getAllEnvironmentsWithVariablesForSync().single().variables
        assertEquals("api.prod.io", vars.first { it.key == "host" }.value)
        assertEquals("keep-my-local-secret", vars.first { it.key == "api_key" }.value)
    }

    private class InMemoryCloudSyncRemote : CloudSyncRemote {
        val collections = linkedMapOf<String, RemoteCollectionDoc>()
        val environments = linkedMapOf<String, RemoteEnvironmentDoc>()
        val deeplinks = linkedMapOf<String, RemoteDeeplinkDoc>()

        override suspend fun fetchCollections(uid: String) = collections.values.toList()
        override suspend fun upsertCollection(uid: String, doc: RemoteCollectionDoc) {
            collections[doc.remoteId] = doc
        }

        override suspend fun fetchEnvironments(uid: String) = environments.values.toList()
        override suspend fun upsertEnvironment(uid: String, doc: RemoteEnvironmentDoc) {
            environments[doc.remoteId] = doc
        }

        override suspend fun fetchDeeplinks(uid: String) = deeplinks.values.toList()
        override suspend fun upsertDeeplink(uid: String, doc: RemoteDeeplinkDoc) {
            deeplinks[doc.remoteId] = doc
        }
    }

    private class InMemorySyncDao : SyncDao {
        private var nextDlId = 1
        private var nextColId = 1
        private var nextEnvId = 1
        private var nextVarId = 1

        private val deeplinks = mutableListOf<Deeplink>()
        private val collections = mutableListOf<Collection>()
        private val crossRefs = mutableListOf<DeeplinkCollectionCrossRef>()
        private val environments = mutableListOf<EnvironmentEntity>()
        private val variables = mutableListOf<EnvironmentVariableEntity>()

        override suspend fun getAllDeeplinksWithCollectionsForSync(): List<DeeplinkWithCollections> =
            deeplinks.map { dl ->
                val cols = crossRefs.filter { it.deeplinkId == dl.id }
                    .mapNotNull { ref -> collections.firstOrNull { it.collectionId == ref.collectionId } }
                DeeplinkWithCollections(dl, cols)
            }

        override suspend fun getAllCollectionsForSync(): List<Collection> = collections.toList()

        override suspend fun getAllEnvironmentsWithVariablesForSync(): List<EnvironmentWithVariables> =
            environments.map { env ->
                EnvironmentWithVariables(env, variables.filter { it.environmentId == env.id })
            }

        override suspend fun getDeeplinkByRemoteId(remoteId: String): Deeplink? =
            deeplinks.firstOrNull { it.remoteId == remoteId }

        override suspend fun getCollectionByRemoteId(remoteId: String): Collection? =
            collections.firstOrNull { it.remoteId == remoteId }

        override suspend fun getActiveCollectionByName(name: String): Collection? =
            collections.firstOrNull { it.name == name && it.deletedAt == null }

        override suspend fun getEnvironmentByRemoteId(remoteId: String): EnvironmentEntity? =
            environments.firstOrNull { it.remoteId == remoteId }

        override suspend fun getActiveEnvironmentByName(name: String): EnvironmentEntity? =
            environments.firstOrNull { it.name == name && it.deletedAt == null }

        override suspend fun insertDeeplink(deeplink: Deeplink): Long {
            val id = if (deeplink.id == 0) nextDlId++ else deeplink.id
            deeplinks.removeAll { it.id == id }
            deeplinks.add(deeplink.copy(id = id))
            return id.toLong()
        }

        override suspend fun updateDeeplink(deeplink: Deeplink) {
            val idx = deeplinks.indexOfFirst { it.id == deeplink.id }
            if (idx >= 0) deeplinks[idx] = deeplink
        }

        override suspend fun deleteDeeplink(deeplink: Deeplink) {
            deeplinks.removeAll { it.id == deeplink.id }
        }

        override suspend fun insertCollection(collection: Collection): Long {
            val id = if (collection.collectionId == 0) nextColId++ else collection.collectionId
            collections.removeAll { it.collectionId == id }
            collections.add(collection.copy(collectionId = id))
            return id.toLong()
        }

        override suspend fun updateCollection(collection: Collection) {
            val idx = collections.indexOfFirst { it.collectionId == collection.collectionId }
            if (idx >= 0) collections[idx] = collection
        }

        override suspend fun deleteCollection(collection: Collection) {
            collections.removeAll { it.collectionId == collection.collectionId }
        }

        override suspend fun deleteCrossRefsForDeeplink(deeplinkId: Int) {
            crossRefs.removeAll { it.deeplinkId == deeplinkId }
        }

        override suspend fun insertCrossRefs(crossRefs: List<DeeplinkCollectionCrossRef>) {
            this.crossRefs.addAll(crossRefs)
        }

        override suspend fun insertEnvironment(environment: EnvironmentEntity): Long {
            val id = if (environment.id == 0) nextEnvId++ else environment.id
            environments.removeAll { it.id == id }
            environments.add(environment.copy(id = id))
            return id.toLong()
        }

        override suspend fun updateEnvironment(environment: EnvironmentEntity) {
            val idx = environments.indexOfFirst { it.id == environment.id }
            if (idx >= 0) environments[idx] = environment
        }

        override suspend fun deleteEnvironment(environment: EnvironmentEntity) {
            environments.removeAll { it.id == environment.id }
        }

        override suspend fun deleteVariablesForEnvironment(environmentId: Int) {
            variables.removeAll { it.environmentId == environmentId }
        }

        override suspend fun insertVariables(variables: List<EnvironmentVariableEntity>) {
            variables.forEach { v ->
                val id = if (v.id == 0) nextVarId++ else v.id
                this.variables.add(v.copy(id = id))
            }
        }
    }
}
