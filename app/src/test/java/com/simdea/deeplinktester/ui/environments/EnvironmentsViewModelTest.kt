package com.simdea.deeplinktester.ui.environments

import com.simdea.deeplinktester.core.model.EnvironmentSpec
import com.simdea.deeplinktester.core.model.EnvironmentVariableSpec
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.core.model.IntentConfigSpec
import com.simdea.deeplinktester.core.model.IntentExtra
import com.simdea.deeplinktester.core.model.IntentExtraSpec
import com.simdea.deeplinktester.data.EnvironmentDao
import com.simdea.deeplinktester.data.EnvironmentEntity
import com.simdea.deeplinktester.data.EnvironmentVariableEntity
import com.simdea.deeplinktester.data.EnvironmentWithVariables
import com.simdea.deeplinktester.data.preferences.ActiveEnvironmentPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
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
class EnvironmentsViewModelTest {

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
    fun `switching active environment updates resolved templates, deeplink configs, and secret redaction`() = runTest(testDispatcher) {
        val dao = FakeEnvironmentDao()
        val prefs = FakeActiveEnvironmentPreferences()
        val vm = EnvironmentsViewModel(dao, prefs)

        val collectJobs = listOf(
            backgroundScope.launch { vm.environments.collect() },
            backgroundScope.launch { vm.activeEnvironmentId.collect() },
            backgroundScope.launch { vm.activeEnvironment.collect() },
            backgroundScope.launch { vm.activeVariablesMap.collect() }
        )

        val devId = vm.createEnvironmentAndGetId("Dev", activate = true)!!
        vm.upsertVariable(devId, "host", "dev.example.com", isSecret = false)
        vm.upsertVariable(devId, "pkg", "com.example.dev", isSecret = false)
        vm.upsertVariable(devId, "token", "dev-secret-123", isSecret = true)

        val stagingId = vm.createEnvironmentAndGetId("Staging", activate = false)!!
        vm.upsertVariable(stagingId, "host", "staging.example.com", isSecret = false)
        vm.upsertVariable(stagingId, "pkg", "com.example.staging", isSecret = false)
        vm.upsertVariable(stagingId, "token", "stg-secret-456", isSecret = true)

        assertEquals("Dev", vm.activeEnvironment.value?.environment?.name)
        val devResolved = vm.resolveDeeplink(
            uri = "https://{{host}}/cart?token={{token}}",
            intentConfig = IntentConfigSpec(
                targetPackage = "{{pkg}}",
                extras = listOf(IntentExtraSpec(key = "auth", value = "{{token}}"))
            )
        )
        assertEquals("https://dev.example.com/cart?token=dev-secret-123", devResolved.uri.resolved)
        assertEquals("com.example.dev", devResolved.intentConfig?.targetPackage)
        assertEquals("dev-secret-123", devResolved.intentConfig?.extras?.single()?.value)
        assertTrue(devResolved.containsSecrets)
        assertEquals(
            "Launch https://dev.example.com/cart?token=***",
            vm.redactSecrets("Launch ${devResolved.uri.resolved}")
        )

        // Switch active environment from Dev to Staging
        vm.selectEnvironment(stagingId)
        assertEquals("Staging", vm.activeEnvironment.value?.environment?.name)
        val stagingMasked = vm.resolveTemplate("https://{{host}}/cart?token={{token}}", maskSecrets = true)
        assertEquals("https://staging.example.com/cart?token=***", stagingMasked.resolved)

        val stagingUnmasked = vm.resolveDeeplink(
            uri = "https://{{host}}/cart",
            intentConfig = IntentConfigSpec(targetPackage = "{{pkg}}")
        )
        assertEquals("https://staging.example.com/cart", stagingUnmasked.uri.resolved)
        assertEquals("com.example.staging", stagingUnmasked.intentConfig?.targetPackage)

        collectJobs.forEach { it.cancel() }
    }

    @Test
    fun `duplicating environment clones all variables and deleting active environment clears preference`() = runTest(testDispatcher) {
        val dao = FakeEnvironmentDao()
        val prefs = FakeActiveEnvironmentPreferences()
        val vm = EnvironmentsViewModel(dao, prefs)

        val collectJobs = listOf(
            backgroundScope.launch { vm.environments.collect() },
            backgroundScope.launch { vm.activeEnvironmentId.collect() },
            backgroundScope.launch { vm.activeEnvironment.collect() }
        )

        val devId = vm.createEnvironmentAndGetId("Dev", activate = true)!!
        vm.upsertVariable(devId, "host", "dev.app.io", isSecret = false)
        vm.upsertVariable(devId, "api_key", "secret-key", isSecret = true)

        val devEnv = vm.environments.value.first { it.environment.id == devId }
        vm.duplicateEnvironment(devEnv, newName = "Staging", activate = false)

        val allEnvs = dao.getAllWithVariables().first()
        assertEquals(2, allEnvs.size)
        val staging = allEnvs.first { it.environment.name == "Staging" }
        assertEquals(2, staging.variables.size)
        assertEquals("dev.app.io", staging.variables.first { it.key == "host" }.value)
        assertTrue(staging.variables.first { it.key == "api_key" }.isSecret)

        // Deleting active environment resets activeEnvironmentId to null
        vm.deleteEnvironment(devEnv.environment)
        assertNull(vm.activeEnvironmentId.value)
        assertNull(vm.activeEnvironment.value)
        assertEquals(1, dao.getAllWithVariables().first().size)

        collectJobs.forEach { it.cancel() }
    }

    @Test
    fun `upsertVariable updates matching key without duplicates and toggleVariableSecret flips flag`() = runTest {
        val dao = FakeEnvironmentDao()
        val prefs = FakeActiveEnvironmentPreferences()
        val vm = EnvironmentsViewModel(dao, prefs)

        val envId = vm.createEnvironmentAndGetId("Prod", activate = true)!!
        vm.upsertVariable(envId, "host", "old.example.com", isSecret = false)
        vm.upsertVariable(envId, "host", "api.example.com", isSecret = false)

        val vars = dao.getVariablesForEnvironment(envId).first()
        assertEquals(1, vars.size)
        assertEquals("api.example.com", vars.single().value)
        assertFalse(vars.single().isSecret)

        vm.toggleVariableSecret(vars.single())
        assertTrue(dao.getVariablesForEnvironment(envId).first().single().isSecret)
    }

    @Test
    fun `importEnvironments merges by name without duplicating and preserves local secrets when imported is stripped`() = runTest {
        val dao = FakeEnvironmentDao()
        val prefs = FakeActiveEnvironmentPreferences()
        val vm = EnvironmentsViewModel(dao, prefs)

        val stagingId = vm.createEnvironmentAndGetId("Staging", activate = true)!!
        vm.upsertVariable(stagingId, "host", "old.staging.com", isSecret = false)
        vm.upsertVariable(stagingId, "auth_token", "local-real-secret", isSecret = true)

        val summary = vm.importEnvironments(
            listOf(
                EnvironmentSpec(
                    name = "Staging",
                    variables = listOf(
                        EnvironmentVariableSpec(key = "host", value = "new.staging.com", isSecret = false),
                        EnvironmentVariableSpec(key = "auth_token", value = "", isSecret = true),
                        EnvironmentVariableSpec(key = "region", value = "us-east", isSecret = false)
                    )
                ),
                EnvironmentSpec(
                    name = "Production",
                    variables = listOf(
                        EnvironmentVariableSpec(key = "host", value = "example.com", isSecret = false)
                    )
                )
            )
        )

        assertEquals(1, summary.createdEnvironments)
        assertEquals(1, summary.updatedEnvironments)
        assertEquals(2, summary.addedVariables)
        assertEquals(1, summary.updatedVariables)

        val all = dao.getAllWithVariables().first()
        assertEquals(2, all.size)

        val stagingVars = all.first { it.environment.name == "Staging" }.variables.associateBy { it.key }
        assertEquals("new.staging.com", stagingVars["host"]?.value)
        assertEquals("local-real-secret", stagingVars["auth_token"]?.value)
        assertEquals("us-east", stagingVars["region"]?.value)

        val exported = vm.exportEnvironments()
        assertEquals(2, exported.size)
        assertNotNull(exported.firstOrNull { it.name == "Production" })
    }

    @Test
    fun `resolveForLaunch substitutes URI, targetPackage, targetComponent, mimeType, and extras and reports missing keys`() {
        val variables = mapOf(
            "host" to com.simdea.deeplinktester.core.template.EnvironmentVariableValue("staging.example.com"),
            "pkg" to com.simdea.deeplinktester.core.template.EnvironmentVariableValue("com.example.staging"),
            "token" to com.simdea.deeplinktester.core.template.EnvironmentVariableValue("secret-123", isSecret = true)
        )
        val config = IntentConfig(
            targetPackage = "{{pkg}}",
            targetComponent = "{{pkg}}/.DeepLinkActivity",
            mimeType = "text/plain",
            extras = listOf(IntentExtra(key = "auth", value = "{{token}}"))
        )

        val ok = EnvironmentsViewModel.resolveForLaunch(
            uri = "https://{{host}}/cart",
            intentConfig = config,
            variables = variables
        )
        assertEquals("https://staging.example.com/cart", ok.uri)
        assertEquals("com.example.staging", ok.intentConfig.targetPackage)
        assertEquals("com.example.staging/.DeepLinkActivity", ok.intentConfig.targetComponent)
        assertEquals("secret-123", ok.intentConfig.extras.single().value)
        assertTrue(ok.missingKeys.isEmpty())

        val missing = EnvironmentsViewModel.resolveForLaunch(
            uri = "https://{{host}}/{{missing_path}}",
            intentConfig = config,
            variables = variables
        )
        assertEquals(setOf("missing_path"), missing.missingKeys)
    }

    private class FakeActiveEnvironmentPreferences : ActiveEnvironmentPreferences {
        private val state = MutableStateFlow<Int?>(null)
        override val activeEnvironmentIdFlow: Flow<Int?> = state
        override suspend fun setActiveEnvironmentId(environmentId: Int?) {
            state.value = environmentId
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
            environments.sortedWith(compareBy({ it.createdAt }, { it.id })).map { env ->
                EnvironmentWithVariables(
                    environment = env,
                    variables = variables.filter { it.environmentId == env.id }.sortedBy { it.id }
                )
            }
        }

        override fun getWithVariables(environmentId: Int): Flow<EnvironmentWithVariables?> = tick.map {
            environments.firstOrNull { it.id == environmentId }?.let { env ->
                EnvironmentWithVariables(
                    environment = env,
                    variables = variables.filter { it.environmentId == env.id }.sortedBy { it.id }
                )
            }
        }

        override fun getAllEnvironments(): Flow<List<EnvironmentEntity>> = tick.map {
            environments.sortedWith(compareBy({ it.createdAt }, { it.id }))
        }

        override suspend fun getEnvironmentById(environmentId: Int): EnvironmentEntity? =
            environments.firstOrNull { it.id == environmentId }

        override suspend fun getEnvironmentByName(name: String): EnvironmentEntity? =
            environments.firstOrNull { it.name == name }

        override fun getVariablesForEnvironment(environmentId: Int): Flow<List<EnvironmentVariableEntity>> = tick.map {
            variables.filter { it.environmentId == environmentId }.sortedBy { it.id }
        }

        override suspend fun insertEnvironment(environment: EnvironmentEntity): Long {
            val id = if (environment.id == 0) nextEnvId++ else environment.id
            environments.removeAll { it.id == id }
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
            variables.removeAll { it.id == id }
            variables.add(variable.copy(id = id))
            notifyChanged()
            return id.toLong()
        }

        override suspend fun insertVariables(variables: List<EnvironmentVariableEntity>) {
            for (v in variables) {
                val id = if (v.id == 0) nextVarId++ else v.id
                this.variables.removeAll { it.id == id }
                this.variables.add(v.copy(id = id))
            }
            notifyChanged()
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
