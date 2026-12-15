package com.simdea.deeplinktester.ui.history

import com.simdea.deeplinktester.ai.AiCopilotException
import com.simdea.deeplinktester.ai.AiPreferences
import com.simdea.deeplinktester.ai.AiPreferencesStore
import com.simdea.deeplinktester.ai.ByokProviderType
import com.simdea.deeplinktester.core.ai.AiCopilotService
import com.simdea.deeplinktester.core.ai.AiProviderTier
import com.simdea.deeplinktester.core.ai.AttributionAuditInput
import com.simdea.deeplinktester.core.ai.AttributionAuditReport
import com.simdea.deeplinktester.core.ai.DiagnosticContext
import com.simdea.deeplinktester.core.ai.DiagnosticExplanation
import com.simdea.deeplinktester.core.ai.GeneratedTestCase
import com.simdea.deeplinktester.core.ai.GeneratedTestSuite
import com.simdea.deeplinktester.core.ai.TestCaseCategory
import com.simdea.deeplinktester.core.ai.TestSuiteGenerationInput
import com.simdea.deeplinktester.core.ai.TestSuiteInputMode
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.core.template.EnvironmentVariableValue
import com.simdea.deeplinktester.core.template.TemplateResolver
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HistoryViewModelAiSuiteTest {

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
    fun `generateTestSuite redacts secrets handles cloud consent and saves valid cases to new and existing collections`() = runTest {
        val dao = InMemoryDeeplinkDao()
        val existingColId = dao.insertCollection(Collection(name = "Existing Checkout")).toInt()

        var capturedInput: TestSuiteGenerationInput? = null
        val prefs = MutableStateFlow(AiPreferences(hasAcceptedCloudDisclosure = false))
        val fakePrefs = object : AiPreferencesStore {
            override val preferencesFlow: Flow<AiPreferences> = prefs
            override suspend fun getPreferences(): AiPreferences = prefs.value
            override suspend fun setPreferOnDeviceWhenOffline(enabled: Boolean) {}
            override suspend fun setHasAcceptedCloudDisclosure(accepted: Boolean) {
                prefs.value = prefs.value.copy(hasAcceptedCloudDisclosure = accepted)
            }
            override suspend fun updateByokConfig(providerType: ByokProviderType, modelName: String, baseUrl: String) {}
        }

        val fakeAi = object : AiCopilotService {
            override suspend fun diagnoseFailure(context: DiagnosticContext): Result<DiagnosticExplanation> =
                error("unused")

            override suspend fun generateTestSuite(input: TestSuiteGenerationInput): Result<GeneratedTestSuite> {
                capturedInput = input
                if (!prefs.value.hasAcceptedCloudDisclosure) {
                    return Result.failure(AiCopilotException.CloudConsentRequiredException())
                }
                return Result.success(
                    GeneratedTestSuite(
                        suggestedCollectionName = "AI Checkout Suite",
                        providerTier = AiProviderTier.FIREBASE_AI,
                        cases = listOf(
                            GeneratedTestCase(
                                title = "Valid Checkout",
                                uri = "myapp://checkout?cartId=123",
                                intentConfig = IntentConfig(targetPackage = "com.example.shop"),
                                category = TestCaseCategory.HAPPY_PATH,
                                isValidUri = true
                            ),
                            GeneratedTestCase(
                                title = "Invalid URI",
                                uri = "not a valid uri",
                                category = TestCaseCategory.EDGE_CASE,
                                isValidUri = false
                            )
                        )
                    )
                )
            }

            override suspend fun auditAttributionLink(report: AttributionAuditInput): Result<AttributionAuditReport> =
                error("unused")
        }

        val vm = HistoryViewModel(
            deeplinkDao = dao,
            aiCopilotService = fakeAi,
            aiPreferencesStore = fakePrefs
        )

        vm.openAiSuiteGenerator()
        vm.generateTestSuite(
            input = TestSuiteGenerationInput(
                mode = TestSuiteInputMode.URL_PATTERN,
                content = "https://shop.example.com/checkout?secret=my-api-secret"
            ),
            secretVariables = mapOf(
                "secret" to EnvironmentVariableValue("my-api-secret", isSecret = true)
            )
        )

        assertTrue(vm.aiSuiteState.value.showCloudDisclosureDialog)
        assertFalse(capturedInput!!.content.contains("my-api-secret"))
        assertTrue(capturedInput!!.content.contains(TemplateResolver.REDACTED_PLACEHOLDER))

        vm.acceptCloudDisclosureAndRetrySuite()

        assertFalse(vm.aiSuiteState.value.showCloudDisclosureDialog)
        val generated = vm.aiSuiteState.value.generatedSuite
        assertNotNull(generated)
        assertEquals(2, generated!!.cases.size)

        // Save into existing collection (case-insensitive match)
        val existingSummary = vm.saveGeneratedTestSuite(
            collectionName = "existing checkout",
            selectedCases = generated.cases
        )
        assertEquals(existingColId, existingSummary.collectionId)
        assertEquals(1, existingSummary.savedCount)
        assertEquals(1, existingSummary.skippedInvalidCount)

        // Save into a brand new collection
        val newSummary = vm.saveGeneratedTestSuite(
            collectionName = "Brand New Suite",
            selectedCases = listOf(generated.cases.first())
        )
        assertEquals("Brand New Suite", newSummary.collectionName)
        assertEquals(1, newSummary.savedCount)

        val allCollections = dao.getAllCollections().first()
        assertEquals(2, allCollections.size)
        val allLinks = dao.getAll().first()
        assertEquals(2, allLinks.size)
        assertTrue(allLinks.all { it.deeplink.intentConfigJson?.contains("com.example.shop") == true })
        assertNull(vm.aiSuiteState.value.generatedSuite)
    }

    private class InMemoryDeeplinkDao : DeeplinkDao {
        private var nextDeeplinkId = 1
        private var nextCollectionId = 1
        private val deeplinks = mutableListOf<Deeplink>()
        private val collections = mutableListOf<Collection>()
        private val crossRefs = mutableSetOf<DeeplinkCollectionCrossRef>()
        private val tick = MutableStateFlow(0)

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
            val id = if (deeplink.id == 0) nextDeeplinkId++ else deeplink.id
            deeplinks.removeAll { it.id == id }
            deeplinks.add(deeplink.copy(id = id))
            tick.value++
        }

        override suspend fun insertCollection(collection: Collection): Long {
            val id = if (collection.collectionId == 0) nextCollectionId++ else collection.collectionId
            collections.removeAll { it.collectionId == id }
            collections.add(collection.copy(collectionId = id))
            tick.value++
            return id.toLong()
        }

        override suspend fun insertDeeplinkCollectionCrossRef(crossRef: DeeplinkCollectionCrossRef) {
            crossRefs.add(crossRef)
            tick.value++
        }

        override suspend fun deleteDeeplinkCollectionCrossRef(crossRef: DeeplinkCollectionCrossRef) {
            crossRefs.remove(crossRef)
            tick.value++
        }

        override fun getAllCollections(): Flow<List<Collection>> = tick.map { collections.toList() }

        override fun getCollectionsWithDeeplinkCount(): Flow<List<CollectionWithDeeplinkCount>> = tick.map {
            collections.map { col ->
                CollectionWithDeeplinkCount(col, crossRefs.count { it.collectionId == col.collectionId })
            }
        }

        override suspend fun update(deeplink: Deeplink) {}
        override suspend fun delete(deeplink: Deeplink) {}
        override suspend fun updateCollection(collection: Collection) {}
        override suspend fun deleteCollection(collection: Collection) {}
    }
}
