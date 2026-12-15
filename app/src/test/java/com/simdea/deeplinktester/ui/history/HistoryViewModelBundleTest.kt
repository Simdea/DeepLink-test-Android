package com.simdea.deeplinktester.ui.history

import com.simdea.deeplinktester.core.serialization.CollectionBundleCodec
import com.simdea.deeplinktester.data.Collection
import com.simdea.deeplinktester.data.CollectionWithDeeplinkCount
import com.simdea.deeplinktester.data.Deeplink
import com.simdea.deeplinktester.data.DeeplinkCollectionCrossRef
import com.simdea.deeplinktester.data.DeeplinkDao
import com.simdea.deeplinktester.data.DeeplinkWithCollections
import com.simdea.deeplinktester.data.EnvironmentDao
import com.simdea.deeplinktester.data.EnvironmentEntity
import com.simdea.deeplinktester.data.EnvironmentVariableEntity
import com.simdea.deeplinktester.data.EnvironmentWithVariables
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModelBundleTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `export and import round-trip preserves deeplinks and collection memberships`() = runTest {
        val sourceDao = FakeDeeplinkDao()
        val colCheckoutId = sourceDao.insertCollection(Collection(name = "Checkout")).toInt()
        sourceDao.insert(Deeplink(title = "Cart", deeplink = "myapp://cart", isFavorite = true))
        sourceDao.insert(Deeplink(title = "Home", deeplink = "myapp://home", isFavorite = false))
        val cartId = sourceDao.getAll().first().first { it.deeplink.deeplink == "myapp://cart" }.deeplink.id
        sourceDao.insertDeeplinkCollectionCrossRef(DeeplinkCollectionCrossRef(cartId, colCheckoutId))

        val sourceVm = HistoryViewModel(sourceDao)
        val codec = CollectionBundleCodec()
        val exportedJson = codec.encode(sourceVm.buildExportBundle())

        val targetDao = FakeDeeplinkDao()
        val targetVm = HistoryViewModel(targetDao)
        val summary = targetVm.importBundle(codec.decode(exportedJson))

        assertEquals(2, summary.addedDeeplinks)
        assertEquals(1, summary.createdCollections)
        assertEquals(1, summary.linkedCollections)

        val restored = targetDao.getAll().first()
        assertEquals(2, restored.size)
        val restoredCart = restored.first { it.deeplink.deeplink == "myapp://cart" }
        assertTrue(restoredCart.deeplink.isFavorite)
        assertEquals(listOf("Checkout"), restoredCart.collections.map { it.name })

        val restoredHome = restored.first { it.deeplink.deeplink == "myapp://home" }
        assertTrue(restoredHome.collections.isEmpty())
    }

    @Test
    fun `importBundle handles legacy v1 List of DeeplinkWithCollections without duplicating existing entries`() = runTest {
        val dao = FakeDeeplinkDao()
        dao.insert(Deeplink(title = "Existing", deeplink = "myapp://cart", isFavorite = false))
        val vm = HistoryViewModel(dao)
        val codec = CollectionBundleCodec()

        val legacyJson = """
            [
              {
                "deeplink": {
                  "id": 99,
                  "title": "Cart",
                  "deeplink": "myapp://cart",
                  "timestamp": 1700000000000,
                  "isFavorite": true
                },
                "collections": [
                  { "collectionId": 5, "name": "Checkout" }
                ]
              },
              {
                "deeplink": {
                  "id": 100,
                  "title": "Profile",
                  "deeplink": "myapp://profile",
                  "timestamp": 1700000001000,
                  "isFavorite": false
                },
                "collections": []
              }
            ]
        """.trimIndent()

        val summary = vm.importBundle(codec.decode(legacyJson))
        assertEquals(1, summary.addedDeeplinks)
        assertEquals(1, summary.createdCollections)
        assertEquals(1, summary.linkedCollections)

        val all = dao.getAll().first()
        assertEquals(2, all.size)
        val cart = all.first { it.deeplink.deeplink == "myapp://cart" }
        assertEquals(listOf("Checkout"), cart.collections.map { it.name })
    }

    @Test
    fun `export with stripSecrets and import merges environments while preserving local secrets`() = runTest {
        val sourceDeeplinkDao = FakeDeeplinkDao()
        val sourceEnvDao = FakeEnvironmentDao()
        val colId = sourceDeeplinkDao.insertCollection(Collection(name = "Checkout")).toInt()
        sourceDeeplinkDao.insert(Deeplink(title = "Cart", deeplink = "https://{{host}}/cart?t={{token}}"))
        val cartId = sourceDeeplinkDao.getAll().first().single().deeplink.id
        sourceDeeplinkDao.insertDeeplinkCollectionCrossRef(DeeplinkCollectionCrossRef(cartId, colId))

        val stagingId = sourceEnvDao.insertEnvironment(EnvironmentEntity(name = "Staging")).toInt()
        sourceEnvDao.insertVariables(
            listOf(
                EnvironmentVariableEntity(environmentId = stagingId, key = "host", value = "stg.example.com", isSecret = false),
                EnvironmentVariableEntity(environmentId = stagingId, key = "token", value = "top-secret-value", isSecret = true)
            )
        )

        val sourceVm = HistoryViewModel(sourceDeeplinkDao, sourceEnvDao)
        val codec = CollectionBundleCodec()
        val bundle = sourceVm.buildExportBundle(selectedCollectionIds = setOf(colId), includeEnvironments = true)
        val jsonStripped = codec.encode(bundle, includeSecrets = false)

        val targetDeeplinkDao = FakeDeeplinkDao()
        val targetEnvDao = FakeEnvironmentDao()
        val existingEnvId = targetEnvDao.insertEnvironment(EnvironmentEntity(name = "Staging")).toInt()
        targetEnvDao.insertVariable(
            EnvironmentVariableEntity(
                environmentId = existingEnvId,
                key = "token",
                value = "existing-local-secret",
                isSecret = true
            )
        )

        val targetVm = HistoryViewModel(targetDeeplinkDao, targetEnvDao)
        val summary = targetVm.importBundle(codec.decode(jsonStripped))

        assertEquals(1, summary.addedDeeplinks)
        assertEquals(1, summary.createdCollections)
        assertEquals(0, summary.createdEnvironments)
        assertEquals(1, summary.updatedEnvironments)

        val targetEnvs = targetEnvDao.getAllWithVariables().first()
        assertEquals(1, targetEnvs.size)
        val vars = targetEnvs.single().variables.associateBy { it.key }
        assertEquals("stg.example.com", vars["host"]?.value)
        assertEquals("existing-local-secret", vars["token"]?.value)
    }

    private class FakeDeeplinkDao : DeeplinkDao {
        private var nextDeeplinkId = 1
        private var nextCollectionId = 1
        private val deeplinks = mutableListOf<Deeplink>()
        private val collections = mutableListOf<Collection>()
        private val crossRefs = mutableSetOf<DeeplinkCollectionCrossRef>()
        private val tick = MutableStateFlow(0)

        private fun notifyChanged() {
            tick.value++
        }

        override fun getAll(): Flow<List<DeeplinkWithCollections>> = tick.map {
            deeplinks.sortedByDescending { it.timestamp }.map { dl ->
                val colIds = crossRefs.filter { it.deeplinkId == dl.id }.map { it.collectionId }.toSet()
                DeeplinkWithCollections(
                    deeplink = dl,
                    collections = collections.filter { it.collectionId in colIds }
                )
            }
        }

        override suspend fun insert(deeplink: Deeplink) {
            val assignedId = if (deeplink.id == 0) nextDeeplinkId++ else deeplink.id
            deeplinks.removeAll { it.id == assignedId }
            deeplinks.add(deeplink.copy(id = assignedId))
            notifyChanged()
        }

        override suspend fun insertCollection(collection: Collection): Long {
            val assignedId = if (collection.collectionId == 0) nextCollectionId++ else collection.collectionId
            collections.removeAll { it.collectionId == assignedId }
            collections.add(collection.copy(collectionId = assignedId))
            notifyChanged()
            return assignedId.toLong()
        }

        override suspend fun insertDeeplinkCollectionCrossRef(crossRef: DeeplinkCollectionCrossRef) {
            crossRefs.add(crossRef)
            notifyChanged()
        }

        override suspend fun deleteDeeplinkCollectionCrossRef(crossRef: DeeplinkCollectionCrossRef) {
            crossRefs.remove(crossRef)
            notifyChanged()
        }

        override fun getAllCollections(): Flow<List<Collection>> = tick.map {
            collections.sortedBy { it.name.lowercase() }
        }

        override fun getCollectionsWithDeeplinkCount(): Flow<List<CollectionWithDeeplinkCount>> = tick.map {
            collections.sortedBy { it.name.lowercase() }.map { col ->
                CollectionWithDeeplinkCount(
                    collection = col,
                    deeplinkCount = crossRefs.count { it.collectionId == col.collectionId }
                )
            }
        }

        override suspend fun update(deeplink: Deeplink) {
            deeplinks.replaceAll { if (it.id == deeplink.id) deeplink else it }
            notifyChanged()
        }

        override suspend fun delete(deeplink: Deeplink) {
            deeplinks.removeAll { it.id == deeplink.id }
            crossRefs.removeAll { it.deeplinkId == deeplink.id }
            notifyChanged()
        }

        override suspend fun updateCollection(collection: Collection) {
            collections.replaceAll { if (it.collectionId == collection.collectionId) collection else it }
            notifyChanged()
        }

        override suspend fun deleteCollection(collection: Collection) {
            collections.removeAll { it.collectionId == collection.collectionId }
            crossRefs.removeAll { it.collectionId == collection.collectionId }
            notifyChanged()
        }
    }

    private class FakeEnvironmentDao : EnvironmentDao {
        private var nextEnvId = 1
        private var nextVarId = 1
        private val environments = mutableListOf<EnvironmentEntity>()
        private val variables = mutableListOf<EnvironmentVariableEntity>()
        private val tick = MutableStateFlow(0)

        private fun notifyChanged() {
            tick.value++
        }

        override fun getAllWithVariables(): Flow<List<EnvironmentWithVariables>> = tick.map {
            environments.map { env ->
                EnvironmentWithVariables(env, variables.filter { it.environmentId == env.id })
            }
        }

        override fun getWithVariables(environmentId: Int): Flow<EnvironmentWithVariables?> = tick.map {
            environments.firstOrNull { it.id == environmentId }?.let { env ->
                EnvironmentWithVariables(env, variables.filter { it.environmentId == env.id })
            }
        }

        override fun getAllEnvironments(): Flow<List<EnvironmentEntity>> = tick.map { environments.toList() }

        override suspend fun getEnvironmentById(environmentId: Int): EnvironmentEntity? =
            environments.firstOrNull { it.id == environmentId }

        override suspend fun getEnvironmentByName(name: String): EnvironmentEntity? =
            environments.firstOrNull { it.name == name }

        override fun getVariablesForEnvironment(environmentId: Int): Flow<List<EnvironmentVariableEntity>> = tick.map {
            variables.filter { it.environmentId == environmentId }
        }

        override suspend fun insertEnvironment(environment: EnvironmentEntity): Long {
            val id = if (environment.id == 0) nextEnvId++ else environment.id
            environments.add(environment.copy(id = id))
            notifyChanged()
            return id.toLong()
        }

        override suspend fun updateEnvironment(environment: EnvironmentEntity) {
            environments.replaceAll { if (it.id == environment.id) environment else it }
            notifyChanged()
        }

        override suspend fun deleteEnvironment(environment: EnvironmentEntity) {
            environments.removeAll { it.id == environment.id }
            variables.removeAll { it.environmentId == environment.id }
            notifyChanged()
        }

        override suspend fun insertVariable(variable: EnvironmentVariableEntity): Long {
            val id = if (variable.id == 0) nextVarId++ else variable.id
            variables.add(variable.copy(id = id))
            notifyChanged()
            return id.toLong()
        }

        override suspend fun insertVariables(variables: List<EnvironmentVariableEntity>) {
            for (v in variables) {
                insertVariable(v)
            }
        }

        override suspend fun updateVariable(variable: EnvironmentVariableEntity) {
            variables.replaceAll { if (it.id == variable.id) variable else it }
            notifyChanged()
        }

        override suspend fun deleteVariable(variable: EnvironmentVariableEntity) {
            variables.removeAll { it.id == variable.id }
            notifyChanged()
        }

        override suspend fun deleteVariablesForEnvironment(environmentId: Int) {
            variables.removeAll { it.environmentId == environmentId }
            notifyChanged()
        }
    }
}
