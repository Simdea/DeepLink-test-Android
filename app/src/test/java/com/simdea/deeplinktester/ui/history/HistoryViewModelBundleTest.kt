package com.simdea.deeplinktester.ui.history

import com.simdea.deeplinktester.core.serialization.CollectionBundleCodec
import com.simdea.deeplinktester.data.Collection
import com.simdea.deeplinktester.data.CollectionWithDeeplinkCount
import com.simdea.deeplinktester.data.Deeplink
import com.simdea.deeplinktester.data.DeeplinkCollectionCrossRef
import com.simdea.deeplinktester.data.DeeplinkDao
import com.simdea.deeplinktester.data.DeeplinkWithCollections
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
}
