package com.simdea.deeplinktester.di

import android.content.Context
import androidx.lifecycle.ViewModelProvider
import com.simdea.deeplinktester.ai.AiPreferencesRepository
import com.simdea.deeplinktester.ai.AiRouter
import com.simdea.deeplinktester.ai.AndroidNetworkConnectivityChecker
import com.simdea.deeplinktester.ai.ByokAiProvider
import com.simdea.deeplinktester.ai.ByokKeyStore
import com.simdea.deeplinktester.ai.FirebaseAiProvider
import com.simdea.deeplinktester.ai.GeminiNanoProvider
import com.simdea.deeplinktester.billing.BillingManager
import com.simdea.deeplinktester.billing.EntitlementRepository
import com.simdea.deeplinktester.core.diagnostics.AasaValidator
import com.simdea.deeplinktester.core.diagnostics.AssetLinksValidator
import com.simdea.deeplinktester.core.diagnostics.AttributionDecoder
import com.simdea.deeplinktester.core.diagnostics.RedirectTracer
import com.simdea.deeplinktester.core.network.HttpInspectorClient
import com.simdea.deeplinktester.core.serialization.CollectionBundleCodec
import com.simdea.deeplinktester.core.template.EnvironmentVariableValue
import com.simdea.deeplinktester.data.AppDatabase
import com.simdea.deeplinktester.data.DeeplinkDao
import com.simdea.deeplinktester.data.EnvironmentDao
import com.simdea.deeplinktester.data.SyncDao
import com.simdea.deeplinktester.data.preferences.UserPreferencesRepository
import com.simdea.deeplinktester.monitors.LinkMonitorRepository
import com.simdea.deeplinktester.network.KtorHttpInspectorClient
import com.simdea.deeplinktester.platform.IntentLauncher
import com.simdea.deeplinktester.sync.AuthRepository
import com.simdea.deeplinktester.ui.diagnostics.DiagnosticsViewModel
import com.simdea.deeplinktester.ui.environments.EnvironmentsViewModel

interface AppContainer {
    val database: AppDatabase
    val deeplinkDao: DeeplinkDao
    val environmentDao: EnvironmentDao
    val syncDao: SyncDao
    val userPreferencesRepository: UserPreferencesRepository
    val collectionBundleCodec: CollectionBundleCodec
    val intentLauncher: IntentLauncher
    val httpInspectorClient: HttpInspectorClient
    val redirectTracer: RedirectTracer
    val attributionDecoder: AttributionDecoder
    val assetLinksValidator: AssetLinksValidator
    val aasaValidator: AasaValidator
    val authRepository: AuthRepository
    val billingManager: BillingManager
    val entitlementRepository: EntitlementRepository
    val linkMonitorRepository: LinkMonitorRepository
    val aiPreferencesRepository: AiPreferencesRepository
    val byokKeyStore: ByokKeyStore
    val byokAiProvider: ByokAiProvider
    val geminiNanoProvider: GeminiNanoProvider
    val firebaseAiProvider: FirebaseAiProvider
    val aiRouter: AiRouter

    fun environmentsViewModelFactory(): ViewModelProvider.Factory
    fun diagnosticsViewModelFactory(
        initialUrl: String? = null,
        initialLaunchError: String? = null,
        secretVariablesProvider: () -> Map<String, EnvironmentVariableValue> = { emptyMap() }
    ): ViewModelProvider.Factory
}

class DefaultAppContainer(context: Context) : AppContainer {
    private val appContext = context.applicationContext

    override val database: AppDatabase by lazy {
        AppDatabase.getDatabase(appContext)
    }

    override val deeplinkDao: DeeplinkDao by lazy {
        database.deeplinkDao()
    }

    override val environmentDao: EnvironmentDao by lazy {
        database.environmentDao()
    }

    override val syncDao: SyncDao by lazy {
        database.syncDao()
    }

    override val userPreferencesRepository: UserPreferencesRepository by lazy {
        UserPreferencesRepository(appContext)
    }

    override val collectionBundleCodec: CollectionBundleCodec by lazy {
        CollectionBundleCodec()
    }

    override val intentLauncher: IntentLauncher by lazy {
        IntentLauncher(appContext)
    }

    override val httpInspectorClient: HttpInspectorClient by lazy {
        KtorHttpInspectorClient()
    }

    override val redirectTracer: RedirectTracer by lazy {
        RedirectTracer(httpInspectorClient)
    }

    override val attributionDecoder: AttributionDecoder
        get() = AttributionDecoder

    override val assetLinksValidator: AssetLinksValidator by lazy {
        AssetLinksValidator(httpInspectorClient)
    }

    override val aasaValidator: AasaValidator by lazy {
        AasaValidator(httpInspectorClient)
    }

    override val authRepository: AuthRepository by lazy {
        AuthRepository(appContext)
    }

    override val billingManager: BillingManager by lazy {
        BillingManager(appContext)
    }

    override val entitlementRepository: EntitlementRepository by lazy {
        EntitlementRepository(
            context = appContext,
            billingManager = billingManager,
            authSessionProvider = authRepository
        )
    }

    override val linkMonitorRepository: LinkMonitorRepository by lazy {
        LinkMonitorRepository(authRepository)
    }

    override val aiPreferencesRepository: AiPreferencesRepository by lazy {
        AiPreferencesRepository(appContext)
    }

    override val byokKeyStore: ByokKeyStore by lazy {
        ByokKeyStore(appContext)
    }

    override val byokAiProvider: ByokAiProvider by lazy {
        ByokAiProvider(
            keyStore = byokKeyStore,
            preferencesStore = aiPreferencesRepository
        )
    }

    override val geminiNanoProvider: GeminiNanoProvider by lazy {
        GeminiNanoProvider()
    }

    override val firebaseAiProvider: FirebaseAiProvider by lazy {
        FirebaseAiProvider(
            context = appContext,
            entitlementChecker = entitlementRepository
        )
    }

    override val aiRouter: AiRouter by lazy {
        AiRouter(
            entitlementChecker = entitlementRepository,
            preferencesStore = aiPreferencesRepository,
            byokKeyStore = byokKeyStore,
            firebaseAiProvider = firebaseAiProvider,
            byokAiProvider = byokAiProvider,
            geminiNanoProvider = geminiNanoProvider,
            connectivityChecker = AndroidNetworkConnectivityChecker(appContext)
        )
    }

    override fun environmentsViewModelFactory(): ViewModelProvider.Factory =
        EnvironmentsViewModel.provideFactory(
            environmentDao = environmentDao,
            preferences = userPreferencesRepository
        )

    override fun diagnosticsViewModelFactory(
        initialUrl: String?,
        initialLaunchError: String?,
        secretVariablesProvider: () -> Map<String, EnvironmentVariableValue>
    ): ViewModelProvider.Factory =
        DiagnosticsViewModel.Factory(
            httpClient = httpInspectorClient,
            initialUrl = initialUrl,
            initialLaunchError = initialLaunchError,
            aiCopilotService = aiRouter,
            aiPreferencesStore = aiPreferencesRepository,
            secretVariablesProvider = secretVariablesProvider
        )
}
