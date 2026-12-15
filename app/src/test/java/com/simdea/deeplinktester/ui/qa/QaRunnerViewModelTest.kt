package com.simdea.deeplinktester.ui.qa

import com.simdea.deeplinktester.core.model.IntentConfig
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
import com.simdea.deeplinktester.data.QaDao
import com.simdea.deeplinktester.data.QaItemResultEntity
import com.simdea.deeplinktester.data.QaRunEntity
import com.simdea.deeplinktester.data.QaRunWithItems
import com.simdea.deeplinktester.platform.LaunchResult
import com.simdea.deeplinktester.qa.QaDeviceInfo
import com.simdea.deeplinktester.qa.QaResultStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class QaRunnerViewModelTest {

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
    fun `sequential run resolves environment variables, masks secrets in reports, and completes summary`() = runTest {
        val collection = Collection(collectionId = 1, name = "Checkout QA")
        val link1 = Deeplink(id = 10, title = "Home", deeplink = "https://{{host}}/home?token={{api_key}}")
        val link2 = Deeplink(id = 11, title = "Cart", deeplink = "myapp://cart/{{missing_var}}")

        val deeplinkDao = FakeDeeplinkDao(
            collections = listOf(collection),
            items = listOf(
                DeeplinkWithCollections(link1, listOf(collection)),
                DeeplinkWithCollections(link2, listOf(collection))
            )
        )
        val env = EnvironmentWithVariables(
            environment = EnvironmentEntity(id = 5, name = "Staging"),
            variables = listOf(
                EnvironmentVariableEntity(id = 1, environmentId = 5, key = "host", value = "staging.app.dev", isSecret = false),
                EnvironmentVariableEntity(id = 2, environmentId = 5, key = "api_key", value = "super-secret-999", isSecret = true)
            )
        )
        val envDao = FakeEnvironmentDao(listOf(env))
        val qaDao = FakeQaDao()

        val launchedUris = mutableListOf<String>()
        var currentTime = 1_000_000L

        val vm = QaRunnerViewModel(
            collectionId = 1,
            deeplinkDao = deeplinkDao,
            environmentDao = envDao,
            activeEnvironmentIdFlow = flowOf(5),
            qaDao = qaDao,
            launchLink = { uri, _ ->
                launchedUris += uri
                LaunchResult.Success(
                    resolvedPackage = "com.example.shop",
                    resolvedActivity = "com.example.shop/.HomeActivity"
                )
            },
            deviceInfo = QaDeviceInfo("Pixel 9", "Android 15 (API 35)", "2.0 (2)"),
            clock = { currentTime += 1000L; currentTime }
        )

        val initial = vm.uiState.value
        assertFalse(initial.isLoading)
        assertEquals("Checkout QA", initial.collectionName)
        assertEquals("Staging", initial.environmentName)
        assertEquals(2, initial.activeRun?.items?.size)
        // Secret variable must be masked in stored resolvedUri
        assertEquals("https://staging.app.dev/home?token=***", initial.activeRun?.items?.get(0)?.resolvedUri)

        // Step 1: Launch resolves real secret for IntentLauncher only
        vm.launchCurrentItem()
        assertEquals(listOf("https://staging.app.dev/home?token=super-secret-999"), launchedUris)
        assertTrue(vm.uiState.value.lastLaunchFeedback?.isSuccess == true)
        assertEquals("com.example.shop/.HomeActivity", vm.uiState.value.currentItem?.resolvedComponent)

        vm.updateCurrentNotes("Opened home feed")
        vm.attachScreenshot("content://media/shot1.png")
        vm.markCurrentItem(QaResultStatus.PASS)

        // Automatically advanced to step 2
        assertEquals(1, vm.uiState.value.currentIndex)
        assertFalse(vm.uiState.value.isShowingSummary)

        // Step 2: Missing variable blocks launch and records error
        vm.launchCurrentItem()
        assertEquals(1, launchedUris.size)
        assertEquals(setOf("missing_var"), vm.uiState.value.missingVariables)
        assertTrue(vm.uiState.value.lastLaunchFeedback?.isSuccess == false)

        vm.markCurrentItem(QaResultStatus.FAIL)

        // Last item completes run and shows summary
        val finalState = vm.uiState.value
        assertTrue(finalState.isShowingSummary)
        assertNotNull(finalState.activeRun?.completedAt)
        assertEquals(1, finalState.activeRun?.passCount)
        assertEquals(1, finalState.activeRun?.failCount)
        assertEquals(50.0, finalState.activeRun?.passRatePercent ?: 0.0, 0.01)

        val markdown = vm.formatReport(QaExportFormat.MARKDOWN)!!
        assertTrue(markdown.contains("https://staging.app.dev/home?token=***"))
        assertFalse(markdown.contains("super-secret-999"))
        assertTrue(markdown.contains("Opened home feed"))
    }

    @Test
    fun `empty collection shows empty state without crashing`() = runTest {
        val collection = Collection(collectionId = 2, name = "Empty")
        val vm = QaRunnerViewModel(
            collectionId = 2,
            deeplinkDao = FakeDeeplinkDao(collections = listOf(collection), items = emptyList()),
            environmentDao = FakeEnvironmentDao(emptyList()),
            activeEnvironmentIdFlow = flowOf(null),
            qaDao = FakeQaDao(),
            launchLink = { _, _ -> LaunchResult.NoMatchingHandler("") },
            deviceInfo = QaDeviceInfo("Pixel", "Android 14", "2.0 (2)")
        )

        val state = vm.uiState.value
        assertFalse(state.isLoading)
        assertNull(state.activeRun)
        assertNull(vm.formatReport(QaExportFormat.JSON))
    }

    @Test
    fun `restartRun creates a new persisted run and retains past runs`() = runTest {
        val collection = Collection(collectionId = 1, name = "Smoke")
        val link = Deeplink(id = 10, title = "Home", deeplink = "myapp://home")
        val qaDao = FakeQaDao()

        val vm = QaRunnerViewModel(
            collectionId = 1,
            deeplinkDao = FakeDeeplinkDao(
                collections = listOf(collection),
                items = listOf(DeeplinkWithCollections(link, listOf(collection)))
            ),
            environmentDao = FakeEnvironmentDao(emptyList()),
            activeEnvironmentIdFlow = flowOf(null),
            qaDao = qaDao,
            launchLink = { _, _ -> LaunchResult.Success("pkg", "pkg/.Main") },
            deviceInfo = QaDeviceInfo("Pixel", "Android 14", "2.0 (2)")
        )

        val firstRunId = vm.uiState.value.activeRun!!.id
        vm.markCurrentItem(QaResultStatus.PASS)
        assertTrue(vm.uiState.value.isShowingSummary)

        vm.restartRun()
        val secondRunId = vm.uiState.value.activeRun!!.id
        assertTrue(secondRunId > firstRunId)
        assertFalse(vm.uiState.value.isShowingSummary)
        assertEquals(2, vm.uiState.value.pastRuns.size)
    }

    private class FakeDeeplinkDao(
        collections: List<Collection>,
        items: List<DeeplinkWithCollections>
    ) : DeeplinkDao {
        private val collectionsFlow = MutableStateFlow(collections)
        private val itemsFlow = MutableStateFlow(items)
        override fun getAll(): Flow<List<DeeplinkWithCollections>> = itemsFlow
        override suspend fun insert(deeplink: Deeplink) {}
        override suspend fun insertCollection(collection: Collection): Long = 0L
        override suspend fun insertDeeplinkCollectionCrossRef(crossRef: DeeplinkCollectionCrossRef) {}
        override suspend fun deleteDeeplinkCollectionCrossRef(crossRef: DeeplinkCollectionCrossRef) {}
        override fun getAllCollections(): Flow<List<Collection>> = collectionsFlow
        override fun getCollectionsWithDeeplinkCount(): Flow<List<CollectionWithDeeplinkCount>> = flowOf(emptyList())
        override suspend fun update(deeplink: Deeplink) {}
        override suspend fun delete(deeplink: Deeplink) {}
        override suspend fun updateCollection(collection: Collection) {}
        override suspend fun deleteCollection(collection: Collection) {}
    }

    private class FakeEnvironmentDao(
        envs: List<EnvironmentWithVariables>
    ) : EnvironmentDao {
        private val flow = MutableStateFlow(envs)
        override fun getAllWithVariables(): Flow<List<EnvironmentWithVariables>> = flow
        override fun getWithVariables(environmentId: Int): Flow<EnvironmentWithVariables?> =
            flow.map { list -> list.firstOrNull { it.environment.id == environmentId } }
        override fun getAllEnvironments(): Flow<List<EnvironmentEntity>> =
            flow.map { list -> list.map { it.environment } }
        override suspend fun getEnvironmentById(environmentId: Int): EnvironmentEntity? =
            flow.value.firstOrNull { it.environment.id == environmentId }?.environment
        override suspend fun getEnvironmentByName(name: String): EnvironmentEntity? =
            flow.value.firstOrNull { it.environment.name == name }?.environment
        override fun getVariablesForEnvironment(environmentId: Int): Flow<List<EnvironmentVariableEntity>> =
            flow.map { list -> list.firstOrNull { it.environment.id == environmentId }?.variables.orEmpty() }
        override suspend fun insertEnvironment(environment: EnvironmentEntity): Long = 0L
        override suspend fun updateEnvironment(environment: EnvironmentEntity) {}
        override suspend fun deleteEnvironment(environment: EnvironmentEntity) {}
        override suspend fun insertVariable(variable: EnvironmentVariableEntity): Long = 0L
        override suspend fun insertVariables(variables: List<EnvironmentVariableEntity>) {}
        override suspend fun updateVariable(variable: EnvironmentVariableEntity) {}
        override suspend fun deleteVariable(variable: EnvironmentVariableEntity) {}
        override suspend fun deleteVariablesForEnvironment(environmentId: Int) {}
    }

    private class FakeQaDao : QaDao {
        private var nextRunId = 1L
        private var nextItemId = 1L
        private val runsFlow = MutableStateFlow<List<QaRunWithItems>>(emptyList())

        override suspend fun insertRun(run: QaRunEntity): Long {
            val id = nextRunId++
            val saved = run.copy(id = id)
            runsFlow.value = listOf(QaRunWithItems(saved, emptyList())) + runsFlow.value
            return id
        }

        override suspend fun updateRun(run: QaRunEntity) {
            runsFlow.value = runsFlow.value.map {
                if (it.run.id == run.id) it.copy(run = run) else it
            }
        }

        override suspend fun insertItemResults(items: List<QaItemResultEntity>): List<Long> {
            val ids = items.map { nextItemId++ }
            val savedItems = items.mapIndexed { idx, item -> item.copy(id = ids[idx]) }
            val runId = items.firstOrNull()?.runId ?: return ids
            runsFlow.value = runsFlow.value.map {
                if (it.run.id == runId) it.copy(items = savedItems) else it
            }
            return ids
        }

        override suspend fun updateItemResult(item: QaItemResultEntity) {
            runsFlow.value = runsFlow.value.map { runWithItems ->
                if (runWithItems.run.id == item.runId) {
                    runWithItems.copy(
                        items = runWithItems.items.map { existing ->
                            if (existing.id == item.id) item else existing
                        }
                    )
                } else {
                    runWithItems
                }
            }
        }

        override fun observeRunWithItems(runId: Long): Flow<QaRunWithItems?> =
            runsFlow.map { list -> list.firstOrNull { it.run.id == runId } }

        override fun observeRunsForCollection(collectionId: Int): Flow<List<QaRunWithItems>> =
            runsFlow.map { list -> list.filter { it.run.collectionId == collectionId } }

        override fun observeRecentRuns(limit: Int): Flow<List<QaRunWithItems>> =
            runsFlow.map { list -> list.take(limit) }

        override suspend fun deleteRun(runId: Long) {
            runsFlow.value = runsFlow.value.filterNot { it.run.id == runId }
        }
    }
}
