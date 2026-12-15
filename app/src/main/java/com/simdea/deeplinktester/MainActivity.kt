package com.simdea.deeplinktester

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ManageSearch
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.google.android.gms.ads.MobileAds
import com.simdea.deeplinktester.ai.AiPreferences
import com.simdea.deeplinktester.core.model.DeepLinkBundleV2
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.data.Deeplink
import com.simdea.deeplinktester.data.preferences.ThemeOption
import com.simdea.deeplinktester.platform.LaunchResult
import com.simdea.deeplinktester.sync.CloudSyncScheduler
import com.simdea.deeplinktester.ui.ads.BannerAd
import com.simdea.deeplinktester.ui.collectiondetails.CollectionDetailsScreen
import com.simdea.deeplinktester.ui.collections.CollectionsScreen
import com.simdea.deeplinktester.ui.details.DetailsScreen
import com.simdea.deeplinktester.ui.diagnostics.DiagnosticsScreen
import com.simdea.deeplinktester.ui.diagnostics.DiagnosticsViewModel
import com.simdea.deeplinktester.ui.environments.EnvironmentsScreen
import com.simdea.deeplinktester.ui.environments.EnvironmentsViewModel
import com.simdea.deeplinktester.ui.history.HistoryScreen
import com.simdea.deeplinktester.ui.history.HistoryViewModel
import com.simdea.deeplinktester.ui.main.MainViewModel
import com.simdea.deeplinktester.ui.onboarding.OnboardingScreen
import com.simdea.deeplinktester.ui.onboarding.OnboardingViewModel
import com.simdea.deeplinktester.ui.qa.QaRunnerScreen
import com.simdea.deeplinktester.ui.qa.QaRunnerViewModel
import com.simdea.deeplinktester.ui.scanner.QrCodeScannerScreen
import com.simdea.deeplinktester.ui.settings.ExportBundleOptions
import com.simdea.deeplinktester.ui.settings.SettingsScreen
import com.simdea.deeplinktester.ui.settings.SettingsViewModel
import com.simdea.deeplinktester.ui.tester.TesterScreen
import com.simdea.deeplinktester.ui.theme.DeepLinkTestAndroidTheme
import com.simdea.deeplinktester.ui.upgrade.UpgradeScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed class Screen(val route: String, val resourceId: Int, val icon: @Composable () -> Unit) {
    object Splash : Screen("splash", 0, { /* No icon */ })
    object Main : Screen("main", R.string.main_screen_title, { Icon(Icons.Outlined.Science, contentDescription = null) })
    object History : Screen("history", R.string.history_screen_title, { Icon(Icons.Outlined.History, contentDescription = null) })
    object Collections : Screen("collections", R.string.collections_screen_title, { Icon(Icons.Outlined.CollectionsBookmark, contentDescription = null) })
    object Settings : Screen("settings", R.string.settings_screen_title, { Icon(Icons.Outlined.Settings, contentDescription = null) })
    object QrScanner : Screen("qrScanner", R.string.qr_scanner_title, { Icon(Icons.Filled.QrCodeScanner, contentDescription = null) })
    object Onboarding : Screen("onboarding", R.string.onboarding_screen_title, { Icon(Icons.Filled.Info, contentDescription = null) })
    object Environments : Screen("environments", R.string.environments_screen_title, { Icon(Icons.Filled.Layers, contentDescription = null) })
    object Diagnostics : Screen("diagnostics?url={url}&launchError={launchError}", R.string.diagnostics_screen_title, { Icon(Icons.AutoMirrored.Filled.ManageSearch, contentDescription = null) }) {
        fun createRoute(url: String? = null, launchError: String? = null): String {
            val params = buildList {
                if (!url.isNullOrBlank()) add("url=${Uri.encode(url)}")
                if (!launchError.isNullOrBlank()) add("launchError=${Uri.encode(launchError)}")
            }
            return if (params.isEmpty()) "diagnostics" else "diagnostics?${params.joinToString("&")}"
        }
    }
    object Details : Screen("details/{deeplinkId}", R.string.details_screen_title, { Icon(Icons.Filled.Info, contentDescription = null) }) {
        fun createRoute(deeplinkId: Int) = "details/$deeplinkId"
    }
    object CollectionDetails : Screen("collection-details/{collectionId}", R.string.collection_details_screen_title, { Icon(Icons.Filled.Info, contentDescription = null) }) {
        fun createRoute(collectionId: Int) = "collection-details/$collectionId"
    }
    object QaRunner : Screen("qa-runner/{collectionId}", R.string.qa_runner_screen_title, { Icon(Icons.Filled.PlayArrow, contentDescription = null) }) {
        fun createRoute(collectionId: Int) = "qa-runner/$collectionId"
    }
    object Upgrade : Screen("upgrade", R.string.upgrade_screen_title, { Icon(Icons.Filled.WorkspacePremium, contentDescription = null) })
}

val items = listOf(
    Screen.Main,
    Screen.History,
    Screen.Collections,
    Screen.Settings
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        setContent {
            AppNavigation()
        }
    }

    override fun onResume() {
        super.onResume()
        (application as? DeepLinkApplication)?.container?.entitlementRepository?.onAppForegrounded()
    }

    override fun onDestroy() {
        if (isFinishing) {
            (application as? DeepLinkApplication)?.container?.lanPairingServer?.stop()
        }
        super.onDestroy()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppNavigation() {
    val context = LocalContext.current
    val appContainer = remember(context) {
        (context.applicationContext as DeepLinkApplication).container
    }
    val mainViewModel: MainViewModel = viewModel(
        factory = MainViewModel.provideFactory(appContainer)
    )
    val themeOption by mainViewModel.themeOption.collectAsState()
    val onboardingCompleted by mainViewModel.onboardingCompleted.collectAsState()

    val useDarkTheme = when (themeOption) {
        ThemeOption.LIGHT -> false
        ThemeOption.DARK -> true
        ThemeOption.SYSTEM -> isSystemInDarkTheme()
    }

    val activity = context as? ComponentActivity
    DisposableEffect(useDarkTheme) {
        activity?.enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                Color.TRANSPARENT,
                Color.TRANSPARENT
            ) { useDarkTheme },
            navigationBarStyle = SystemBarStyle.auto(
                Color.TRANSPARENT,
                Color.TRANSPARENT
            ) { useDarkTheme }
        )
        onDispose {}
    }

    val navController = rememberNavController()
    val historyViewModel: HistoryViewModel = viewModel(
        factory = HistoryViewModel.HistoryViewModelFactory(appContainer)
    )
    val environmentsViewModel: EnvironmentsViewModel = viewModel(
        factory = appContainer.environmentsViewModelFactory()
    )
    val environments by environmentsViewModel.environments.collectAsState()
    val activeEnvironmentId by environmentsViewModel.activeEnvironmentId.collectAsState()
    val activeEnvironment by environmentsViewModel.activeEnvironment.collectAsState()
    val activeVariables by environmentsViewModel.activeVariablesMap.collectAsState()
    val aiAuditState by mainViewModel.aiAuditState.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val bundleCodec = appContainer.collectionBundleCodec
    val intentLauncher = appContainer.intentLauncher

    val entitlementState by appContainer.entitlementRepository.entitlementState.collectAsState()
    val isEntitlementHydrated by appContainer.entitlementRepository.isHydrated.collectAsState()
    val billingOffers by appContainer.entitlementRepository.productOffers.collectAsState()
    val billingMessage by appContainer.entitlementRepository.billingMessage.collectAsState()
    val authUser by appContainer.authRepository.currentUser.collectAsState()
    val monitors by appContainer.linkMonitorRepository.observeMonitors().collectAsState(initial = emptyList())
    val cloudSyncEnabled by appContainer.userPreferencesRepository.cloudSyncEnabledFlow.collectAsState(initial = false)
    val syncEnvironmentSecrets by appContainer.userPreferencesRepository.syncEnvironmentSecretsFlow.collectAsState(initial = false)

    var adsInitialized by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(isEntitlementHydrated, entitlementState.isAdFree) {
        if (isEntitlementHydrated && !entitlementState.isAdFree && !adsInitialized) {
            adsInitialized = true
            MobileAds.initialize(context.applicationContext)
        }
    }

    LaunchedEffect(billingMessage) {
        val msg = billingMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message = msg, duration = SnackbarDuration.Short)
        appContainer.entitlementRepository.clearBillingMessage()
    }

    LaunchedEffect(entitlementState.hasCloudSync, authUser?.uid, cloudSyncEnabled) {
        if (entitlementState.hasCloudSync && authUser != null && cloudSyncEnabled) {
            CloudSyncScheduler.schedulePeriodicSync(context)
            CloudSyncScheduler.enqueueImmediateSync(context)
        } else {
            CloudSyncScheduler.cancelSync(context)
        }
    }

    var pendingExportOptions by remember { mutableStateOf(ExportBundleOptions()) }
    var pendingImportBundle by remember { mutableStateOf<DeepLinkBundleV2?>(null) }

    val navigateToUpgrade: () -> Unit = {
        navController.navigate(Screen.Upgrade.route) {
            launchSingleTop = true
        }
    }

    val navigateToSettings: () -> Unit = {
        navController.navigate(Screen.Settings.route) {
            launchSingleTop = true
        }
    }

    val openPlaySubscriptions: () -> Unit = {
        val intent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://play.google.com/store/account/subscriptions?package=${context.packageName}")
        )
        runCatching { context.startActivity(intent) }
    }

    val navigateToEnvironments: () -> Unit = {
        navController.navigate(Screen.Environments.route) {
            launchSingleTop = true
        }
    }

    val navigateToDiagnostics: (String) -> Unit = { rawUrl ->
        val resolvedUrl = environmentsViewModel.resolveTemplate(rawUrl, maskSecrets = false).resolved
        navController.navigate(Screen.Diagnostics.createRoute(resolvedUrl)) {
            launchSingleTop = true
        }
    }

    val navigateToDiagnosticsWithError: (String, String?) -> Unit = { rawUrl, launchError ->
        val resolvedUrl = environmentsViewModel.resolveTemplate(rawUrl, maskSecrets = false).resolved
        navController.navigate(Screen.Diagnostics.createRoute(resolvedUrl, launchError)) {
            launchSingleTop = true
        }
    }

    val defineVariableInActiveEnv: ((String, String, Boolean) -> Unit)? =
        activeEnvironment?.environment?.id?.let { envId ->
            { key, value, isSecret ->
                environmentsViewModel.upsertVariable(
                    environmentId = envId,
                    key = key,
                    value = value,
                    isSecret = isSecret
                )
            }
        }

    val launchDeeplink: (Deeplink) -> Unit = { deeplink ->
        val rawConfig = IntentConfig.fromJsonOrNull(deeplink.intentConfigJson) ?: IntentConfig()
        val resolved = environmentsViewModel.resolveForLaunch(deeplink.deeplink, rawConfig)
        if (resolved.missingKeys.isNotEmpty()) {
            scope.launch {
                snackbarHostState.showSnackbar(
                    message = "Missing variable(s): ${resolved.missingKeys.joinToString(", ")}",
                    duration = SnackbarDuration.Long
                )
            }
        } else {
            val result = intentLauncher.launch(resolved.uri, resolved.intentConfig)
            val (message, duration, isFailure) = when (result) {
                is LaunchResult.Success -> {
                    val target = result.resolvedActivity ?: result.resolvedPackage
                    val text = if (target != null) "Launched → $target" else "Intent launched"
                    Triple(text, SnackbarDuration.Short, false)
                }
                is LaunchResult.NoMatchingHandler -> {
                    val safeUri = environmentsViewModel.redactSecrets(result.uri)
                    val text = if (safeUri.isNotBlank()) {
                        "No app found to handle $safeUri"
                    } else {
                        context.getString(R.string.activity_not_found_error)
                    }
                    Triple(text, SnackbarDuration.Long, true)
                }
                is LaunchResult.SecurityBlocked -> {
                    Triple("SecurityException: ${result.message}", SnackbarDuration.Long, true)
                }
                is LaunchResult.InvalidInput -> {
                    Triple("Invalid intent: ${result.reason}", SnackbarDuration.Long, true)
                }
            }
            scope.launch {
                val actionLabel = if (isFailure && deeplink.deeplink.isNotBlank()) "Diagnose" else null
                val snackbarResult = snackbarHostState.showSnackbar(
                    message = message,
                    actionLabel = actionLabel,
                    duration = duration
                )
                if (snackbarResult == SnackbarResult.ActionPerformed) {
                    navigateToDiagnosticsWithError(deeplink.deeplink, message)
                }
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        uri?.let {
            val options = pendingExportOptions
            scope.launch {
                runCatching {
                    val bundle = historyViewModel.buildExportBundle(
                        selectedCollectionIds = options.selectedCollectionIds,
                        includeEnvironments = options.includeEnvironments
                    )
                    val json = bundleCodec.encode(
                        bundle = bundle,
                        includeSecrets = !options.stripSecrets
                    )
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(it)?.use { outputStream ->
                            outputStream.write(json.toByteArray(Charsets.UTF_8))
                        } ?: error("Unable to open output stream")
                    }
                    bundle
                }.onSuccess { bundle ->
                    val linkCount = bundle.collections.sumOf { col -> col.items.size } + bundle.deeplinks.size
                    val envCount = bundle.environments.size
                    snackbarHostState.showSnackbar(
                        message = "Exported ${bundle.collections.size} collections, $linkCount links, $envCount environments",
                        duration = SnackbarDuration.Short
                    )
                }.onFailure { error ->
                    snackbarHostState.showSnackbar(
                        message = "Export failed: ${error.localizedMessage ?: "Unknown error"}",
                        duration = SnackbarDuration.Long
                    )
                }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            scope.launch {
                runCatching {
                    val json = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(it)?.use { inputStream ->
                            inputStream.bufferedReader(Charsets.UTF_8).readText()
                        } ?: error("Unable to open input stream")
                    }
                    bundleCodec.decode(json)
                }.onSuccess { bundle ->
                    pendingImportBundle = bundle
                }.onFailure { error ->
                    snackbarHostState.showSnackbar(
                        message = "Import failed: ${error.localizedMessage ?: "Invalid JSON format"}",
                        duration = SnackbarDuration.Long
                    )
                }
            }
        }
    }

    DeepLinkTestAndroidTheme(darkTheme = useDarkTheme) {
        val navBackStackEntry by navController.currentBackStackEntryAsState()
        val currentDestination = navBackStackEntry?.destination
        val showBottomBar = currentDestination?.hierarchy?.any { dest ->
            items.any { screen -> dest.route?.startsWith(screen.route) == true }
        } == true

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (showBottomBar) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (isEntitlementHydrated && !entitlementState.isAdFree) {
                            BannerAd(
                                visible = true,
                                onRemoveAdsClick = navigateToUpgrade
                            )
                        }
                        NavigationBar {
                            items.forEach { screen ->
                                val isSelected = currentDestination?.hierarchy?.any { dest ->
                                    dest.route?.startsWith(screen.route) == true
                                } == true
                                NavigationBarItem(
                                    icon = { screen.icon() },
                                    label = { Text(stringResource(screen.resourceId)) },
                                    selected = isSelected,
                                    onClick = {
                                        navController.navigate(screen.route) {
                                            popUpTo(navController.graph.findStartDestination().id) {
                                                saveState = true
                                            }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = Screen.Splash.route,
                modifier = Modifier
                    .padding(bottom = innerPadding.calculateBottomPadding())
                    .consumeWindowInsets(PaddingValues(bottom = innerPadding.calculateBottomPadding()))
            ) {
                composable(Screen.Splash.route) {
                    when (onboardingCompleted) {
                        null -> {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        }
                        else -> {
                            val route = if (onboardingCompleted == true) Screen.Main.route else Screen.Onboarding.route
                            LaunchedEffect(Unit) {
                                navController.navigate(route) {
                                    popUpTo(Screen.Splash.route) { inclusive = true }
                                }
                            }
                        }
                    }
                }
                composable(
                    route = "${Screen.Main.route}?deeplink={deeplink}",
                    arguments = listOf(navArgument("deeplink") {
                        type = NavType.StringType
                        nullable = true
                    })
                ) { backStackEntry ->
                    TesterScreen(
                        initialDeeplink = backStackEntry.arguments?.getString("deeplink"),
                        onLaunch = { deeplink ->
                            historyViewModel.addDeeplink(deeplink)
                            launchDeeplink(deeplink)
                        },
                        onScanQrCode = { navController.navigate(Screen.QrScanner.route) },
                        onPreviewHandlers = { uri, config ->
                            intentLauncher.previewHandlers(uri, config)
                        },
                        onShowMessage = { message ->
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    message = message,
                                    duration = SnackbarDuration.Short
                                )
                            }
                        },
                        environments = environments,
                        activeEnvironment = activeEnvironment,
                        activeVariables = activeVariables,
                        onSelectEnvironment = environmentsViewModel::selectEnvironment,
                        onManageEnvironments = navigateToEnvironments,
                        onDefineVariable = defineVariableInActiveEnv,
                        onInspect = navigateToDiagnostics,
                        onAuditLink = { uri, config ->
                            mainViewModel.auditLink(uri, config, activeVariables)
                        },
                        auditState = aiAuditState,
                        onDismissAudit = mainViewModel::dismissAuditSheet,
                        onRetryAudit = mainViewModel::retryAuditLink,
                        onAcceptAuditCloudConsent = mainViewModel::acceptCloudDisclosureAndRetryAudit,
                        onDismissAuditCloudConsent = mainViewModel::dismissAuditCloudDisclosure,
                        onConfigureByok = navigateToSettings,
                        onUpgradePro = navigateToUpgrade
                    )
                }
                composable(Screen.Onboarding.route) {
                    val onboardingViewModel: OnboardingViewModel = viewModel(
                        factory = OnboardingViewModel.provideFactory(appContainer)
                    )
                    OnboardingScreen(
                        onOnboardingCompleted = {
                            onboardingViewModel.completeOnboarding()
                            navController.navigate(Screen.Main.route) {
                                popUpTo(Screen.Onboarding.route) { inclusive = true }
                            }
                        }
                    )
                }
                composable(Screen.History.route) {
                    val history by historyViewModel.history.collectAsState()
                    val collections by historyViewModel.collections.collectAsState()
                    val showOnlyFavorites by historyViewModel.showOnlyFavorites.collectAsState()
                    val searchQuery by historyViewModel.searchQuery.collectAsState()
                    val selectedCollectionId by historyViewModel.selectedCollectionId.collectAsState()
                    HistoryScreen(
                        history = history,
                        collections = collections,
                        showOnlyFavorites = showOnlyFavorites,
                        searchQuery = searchQuery,
                        selectedCollectionId = selectedCollectionId,
                        onItemClick = { deeplinkId ->
                            historyViewModel.selectDeeplink(deeplinkId)
                            navController.navigate(Screen.Details.createRoute(deeplinkId))
                        },
                        onToggleShowOnlyFavorites = { historyViewModel.toggleShowOnlyFavorites() },
                        onSearchQueryChanged = { historyViewModel.onSearchQueryChanged(it) },
                        onCollectionSelected = { historyViewModel.onCollectionSelected(it) },
                        onRetry = { deeplink ->
                            launchDeeplink(deeplink)
                        },
                        onRemove = { historyViewModel.removeDeeplink(it) },
                        onToggleFavorite = { historyViewModel.toggleFavorite(it) },
                        onAddCollection = { historyViewModel.addCollection(it) },
                        onAddDeeplinkToCollection = { deeplinkId, collectionId ->
                            historyViewModel.addDeeplinkToCollection(deeplinkId, collectionId)
                        },
                        onRemoveDeeplinkFromCollection = { deeplinkId, collectionId ->
                            historyViewModel.removeDeeplinkFromCollection(deeplinkId, collectionId)
                        },
                        snackbarHostState = snackbarHostState,
                        environments = environments,
                        activeEnvironment = activeEnvironment,
                        onSelectEnvironment = environmentsViewModel::selectEnvironment,
                        onManageEnvironments = navigateToEnvironments,
                        onInspect = { deeplink -> navigateToDiagnostics(deeplink.deeplink) }
                    )
                }
                composable(Screen.Collections.route) {
                    val collections by historyViewModel.collectionsWithDeeplinkCount.collectAsState()
                    val searchQuery by historyViewModel.collectionSearchQuery.collectAsState()
                    val aiSuiteState by historyViewModel.aiSuiteState.collectAsState()
                    CollectionsScreen(
                        collections = collections,
                        searchQuery = searchQuery,
                        onSearchQueryChanged = { historyViewModel.onCollectionSearchQueryChanged(it) },
                        onAddCollection = { historyViewModel.addCollection(it) },
                        onCollectionClick = { collectionId ->
                            historyViewModel.onCollectionSelected(collectionId)
                            navController.navigate(Screen.CollectionDetails.createRoute(collectionId))
                        },
                        onUpdateCollection = { historyViewModel.updateCollection(it) },
                        onDeleteCollection = { historyViewModel.deleteCollection(it) },
                        snackbarHostState = snackbarHostState,
                        environments = environments,
                        activeEnvironment = activeEnvironment,
                        onSelectEnvironment = environmentsViewModel::selectEnvironment,
                        onManageEnvironments = navigateToEnvironments,
                        aiSuiteState = aiSuiteState,
                        onOpenAiSuiteGenerator = historyViewModel::openAiSuiteGenerator,
                        onDismissAiSuiteGenerator = historyViewModel::dismissAiSuiteGenerator,
                        onGenerateTestSuite = { input ->
                            historyViewModel.generateTestSuite(input, activeVariables)
                        },
                        onSaveGeneratedSuite = { collectionName, selectedCases ->
                            scope.launch {
                                val summary = historyViewModel.saveGeneratedTestSuite(
                                    collectionName = collectionName,
                                    selectedCases = selectedCases
                                )
                                val suffix = if (summary.skippedInvalidCount > 0) {
                                    " (${summary.skippedInvalidCount} invalid skipped)"
                                } else {
                                    ""
                                }
                                snackbarHostState.showSnackbar(
                                    message = "Saved ${summary.savedCount} link(s) to '${summary.collectionName}'$suffix",
                                    duration = SnackbarDuration.Short
                                )
                            }
                        },
                        onConfigureByok = navigateToSettings,
                        onUpgradePro = navigateToUpgrade,
                        onAcceptSuiteCloudConsent = historyViewModel::acceptCloudDisclosureAndRetrySuite,
                        onDismissSuiteCloudConsent = historyViewModel::dismissSuiteCloudDisclosure
                    )
                }
                composable(
                    route = Screen.CollectionDetails.route,
                    arguments = listOf(navArgument("collectionId") { type = NavType.IntType })
                ) {
                    val collectionId by historyViewModel.selectedCollectionId.collectAsState()
                    val collection = historyViewModel.collections.collectAsState().value.find {
                        it.collectionId == collectionId
                    }
                    val deeplinks by historyViewModel.deeplinksInSelectedCollection.collectAsState()

                    if (collection != null) {
                        CollectionDetailsScreen(
                            collectionName = collection.name,
                            deeplinks = deeplinks,
                            onNavigateUp = { navController.navigateUp() },
                            onItemClick = { deeplinkId ->
                                historyViewModel.selectDeeplink(deeplinkId)
                                navController.navigate(Screen.Details.createRoute(deeplinkId))
                            },
                            onRetry = { deeplink ->
                                launchDeeplink(deeplink)
                            },
                            onRemove = { historyViewModel.removeDeeplink(it) },
                            onToggleFavorite = { historyViewModel.toggleFavorite(it) },
                            environments = environments,
                            activeEnvironment = activeEnvironment,
                            onSelectEnvironment = environmentsViewModel::selectEnvironment,
                            onManageEnvironments = navigateToEnvironments,
                            onInspect = { deeplink -> navigateToDiagnostics(deeplink.deeplink) },
                            onRunQaSuite = {
                                navController.navigate(Screen.QaRunner.createRoute(collection.collectionId)) {
                                    launchSingleTop = true
                                }
                            }
                        )
                    }
                }
                composable(
                    route = Screen.QaRunner.route,
                    arguments = listOf(navArgument("collectionId") { type = NavType.IntType })
                ) { backStackEntry ->
                    val targetCollectionId = backStackEntry.arguments?.getInt("collectionId") ?: return@composable
                    val qaViewModel: QaRunnerViewModel = viewModel(
                        factory = appContainer.qaRunnerViewModelFactory(targetCollectionId)
                    )
                    QaRunnerScreen(
                        viewModel = qaViewModel,
                        onNavigateUp = { navController.navigateUp() },
                        onShowMessage = { message ->
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    message = message,
                                    duration = SnackbarDuration.Short
                                )
                            }
                        }
                    )
                }
                composable(Screen.Settings.route) {
                    val settingsViewModel: SettingsViewModel = viewModel(
                        factory = SettingsViewModel.provideFactory(appContainer)
                    )
                    val themeOptionState by settingsViewModel.themeOptionFlow.collectAsState(initial = ThemeOption.SYSTEM)
                    val collections by historyViewModel.collections.collectAsState()
                    val aiPreferences by settingsViewModel.aiPreferencesFlow.collectAsState(initial = AiPreferences())
                    val maskedByokKeyPreview by settingsViewModel.maskedByokKeyPreview.collectAsState()
                    val nanoAvailability by settingsViewModel.nanoAvailability.collectAsState()
                    val aiSettingsMessage by settingsViewModel.aiSettingsMessage.collectAsState()
                    val lanPairingState by settingsViewModel.lanPairingState.collectAsState()

                    LaunchedEffect(aiSettingsMessage) {
                        val msg = aiSettingsMessage ?: return@LaunchedEffect
                        snackbarHostState.showSnackbar(message = msg, duration = SnackbarDuration.Short)
                        settingsViewModel.clearAiSettingsMessage()
                    }

                    SettingsScreen(
                        onExport = { options ->
                            pendingExportOptions = options
                            exportLauncher.launch("deeplink-collection.json")
                        },
                        onImport = { importLauncher.launch(arrayOf("*/*")) },
                        onManageEnvironments = navigateToEnvironments,
                        collections = collections,
                        environmentCount = environments.size,
                        activeEnvironmentName = activeEnvironment?.environment?.name,
                        pendingImportBundle = pendingImportBundle,
                        onConfirmImport = { bundle ->
                            pendingImportBundle = null
                            scope.launch {
                                runCatching {
                                    historyViewModel.importBundle(bundle)
                                }.onSuccess { result ->
                                    val envParts = result.createdEnvironments + result.updatedEnvironments
                                    snackbarHostState.showSnackbar(
                                        message = "Imported ${result.addedDeeplinks} links (${result.linkedCollections} collection links, $envParts envs)",
                                        duration = SnackbarDuration.Short
                                    )
                                }.onFailure { error ->
                                    snackbarHostState.showSnackbar(
                                        message = "Import failed: ${error.localizedMessage ?: "Unknown error"}",
                                        duration = SnackbarDuration.Long
                                    )
                                }
                            }
                        },
                        onDismissImport = { pendingImportBundle = null },
                        themeOption = themeOptionState,
                        onThemeOptionSelected = { settingsViewModel.updateThemeOption(it) },
                        entitlementState = entitlementState,
                        authUser = authUser,
                        cloudSyncEnabled = cloudSyncEnabled,
                        syncEnvironmentSecrets = syncEnvironmentSecrets,
                        monitors = monitors,
                        onOpenUpgrade = navigateToUpgrade,
                        onRestorePurchases = { appContainer.entitlementRepository.restorePurchases() },
                        onManageSubscription = openPlaySubscriptions,
                        onSignInWithGoogle = {
                            val hostActivity = activity ?: return@SettingsScreen
                            scope.launch {
                                appContainer.authRepository.signInWithGoogle(hostActivity)
                                    .onSuccess { user ->
                                        snackbarHostState.showSnackbar("Signed in as ${user.email ?: user.uid}")
                                    }
                                    .onFailure { err ->
                                        snackbarHostState.showSnackbar(
                                            err.localizedMessage ?: "Google sign-in failed",
                                            duration = SnackbarDuration.Long
                                        )
                                    }
                            }
                        },
                        onSignInWithGitHub = {
                            val hostActivity = activity ?: return@SettingsScreen
                            scope.launch {
                                appContainer.authRepository.signInWithGitHub(hostActivity)
                                    .onSuccess { user ->
                                        snackbarHostState.showSnackbar("Signed in with GitHub (${user.email ?: user.uid})")
                                    }
                                    .onFailure { err ->
                                        snackbarHostState.showSnackbar(
                                            err.localizedMessage ?: "GitHub sign-in failed",
                                            duration = SnackbarDuration.Long
                                        )
                                    }
                            }
                        },
                        onSignOut = {
                            appContainer.authRepository.signOut()
                            scope.launch { snackbarHostState.showSnackbar("Signed out") }
                        },
                        onToggleCloudSync = { enabled ->
                            settingsViewModel.updateCloudSyncEnabled(enabled)
                            if (enabled && authUser == null) {
                                scope.launch {
                                    snackbarHostState.showSnackbar("Sign in above to start syncing across devices.")
                                }
                            } else if (enabled) {
                                CloudSyncScheduler.enqueueImmediateSync(context)
                            }
                        },
                        onToggleSyncSecrets = { includeSecrets ->
                            settingsViewModel.updateSyncEnvironmentSecrets(includeSecrets)
                        },
                        onSyncNow = {
                            CloudSyncScheduler.enqueueImmediateSync(context)
                            scope.launch {
                                snackbarHostState.showSnackbar("Cloud sync scheduled")
                            }
                        },
                        onDeleteMonitor = { monitorId ->
                            scope.launch {
                                appContainer.linkMonitorRepository.deleteMonitor(monitorId)
                            }
                        },
                        aiPreferences = aiPreferences,
                        maskedByokKeyPreview = maskedByokKeyPreview,
                        nanoAvailability = nanoAvailability,
                        onSaveByokConfig = settingsViewModel::saveByokConfig,
                        onClearByokKey = settingsViewModel::clearByokKey,
                        onTogglePreferOnDeviceOffline = settingsViewModel::setPreferOnDeviceOffline,
                        onDownloadGeminiNano = settingsViewModel::downloadGeminiNano,
                        onToggleCloudDisclosure = settingsViewModel::setCloudDisclosureAccepted,
                        lanPairingState = lanPairingState,
                        onToggleLanPairing = settingsViewModel::toggleLanPairing,
                        onRegenerateLanPin = settingsViewModel::regenerateLanPin,
                        onClearLanDispatchLog = settingsViewModel::clearLanDispatchLog,
                        onShowMessage = { message ->
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    message = message,
                                    duration = SnackbarDuration.Short
                                )
                            }
                        }
                    )
                }
                composable(Screen.Environments.route) {
                    EnvironmentsScreen(
                        environments = environments,
                        activeEnvironmentId = activeEnvironmentId,
                        onSelectEnvironment = environmentsViewModel::selectEnvironment,
                        onCreateEnvironment = { name -> environmentsViewModel.createEnvironment(name) },
                        onRenameEnvironment = environmentsViewModel::renameEnvironment,
                        onDuplicateEnvironment = { env, name ->
                            environmentsViewModel.duplicateEnvironment(env, newName = name)
                        },
                        onDeleteEnvironment = environmentsViewModel::deleteEnvironment,
                        onUpsertVariable = environmentsViewModel::upsertVariable,
                        onDeleteVariable = environmentsViewModel::deleteVariable,
                        snackbarHostState = snackbarHostState,
                        onNavigateBack = { navController.navigateUp() }
                    )
                }
                composable(
                    route = Screen.Diagnostics.route,
                    arguments = listOf(
                        navArgument("url") {
                            type = NavType.StringType
                            nullable = true
                        },
                        navArgument("launchError") {
                            type = NavType.StringType
                            nullable = true
                        }
                    )
                ) { backStackEntry ->
                    val initialUrl = backStackEntry.arguments?.getString("url")
                    val initialLaunchError = backStackEntry.arguments?.getString("launchError")
                    val diagnosticsViewModel: DiagnosticsViewModel = viewModel(
                        factory = appContainer.diagnosticsViewModelFactory(
                            initialUrl = initialUrl,
                            initialLaunchError = initialLaunchError,
                            secretVariablesProvider = { activeVariables }
                        )
                    )
                    LaunchedEffect(initialUrl) {
                        if (!initialUrl.isNullOrBlank()) {
                            diagnosticsViewModel.inspectAll()
                        }
                    }
                    DiagnosticsScreen(
                        viewModel = diagnosticsViewModel,
                        onNavigateUp = { navController.navigateUp() },
                        onOpenInTester = { targetUrl ->
                            val encoded = Uri.encode(targetUrl)
                            navController.navigate("${Screen.Main.route}?deeplink=$encoded") {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    inclusive = true
                                }
                                launchSingleTop = true
                            }
                        },
                        onConfigureByok = navigateToSettings,
                        onUpgradePro = navigateToUpgrade,
                        onSnippetCopied = {
                            scope.launch {
                                snackbarHostState.showSnackbar("Fix snippet copied")
                            }
                        },
                        onMonitorDaily = { domain, testUrl, expectedPackage, expectedSha256 ->
                            if (!entitlementState.hasScheduledMonitors) {
                                navigateToUpgrade()
                            } else if (authUser == null) {
                                scope.launch {
                                    snackbarHostState.showSnackbar(
                                        message = "Sign in from Settings to enable scheduled link monitors.",
                                        duration = SnackbarDuration.Long
                                    )
                                }
                            } else {
                                scope.launch {
                                    appContainer.linkMonitorRepository.upsertMonitor(
                                        domain = domain,
                                        testUrl = testUrl,
                                        expectedPackage = expectedPackage,
                                        expectedSha256 = expectedSha256
                                    ).onSuccess { monitor ->
                                        snackbarHostState.showSnackbar("Daily monitor enabled for ${monitor.domain}")
                                    }.onFailure { err ->
                                        snackbarHostState.showSnackbar(
                                            err.localizedMessage ?: "Failed to create monitor",
                                            duration = SnackbarDuration.Long
                                        )
                                    }
                                }
                            }
                        }
                    )
                }
                composable(Screen.Upgrade.route) {
                    UpgradeScreen(
                        entitlementState = entitlementState,
                        offers = billingOffers,
                        onPurchaseProduct = { productId ->
                            val hostActivity = activity ?: return@UpgradeScreen
                            appContainer.entitlementRepository.launchPurchase(hostActivity, productId)
                        },
                        onRestorePurchases = {
                            appContainer.entitlementRepository.restorePurchases()
                        },
                        onManageSubscription = openPlaySubscriptions,
                        onNavigateBack = { navController.navigateUp() }
                    )
                }
                composable(
                    route = Screen.Details.route,
                    arguments = listOf(navArgument("deeplinkId") { type = NavType.IntType })
                ) {
                    val deeplinkWithCollections by historyViewModel.selectedDeeplink.collectAsState()
                    val allCollections by historyViewModel.collections.collectAsState()

                    val currentDeeplinkWithCollections = deeplinkWithCollections
                    if (currentDeeplinkWithCollections != null) {
                        DetailsScreen(
                            deeplinkWithCollections = currentDeeplinkWithCollections,
                            allCollections = allCollections,
                            onNavigateUp = { navController.navigateUp() },
                            onSaveAndLaunch = { updatedDeeplink, shouldLaunch ->
                                historyViewModel.updateDeeplink(updatedDeeplink)
                                if (shouldLaunch) {
                                    launchDeeplink(updatedDeeplink)
                                }
                            },
                            onDelete = {
                                historyViewModel.removeDeeplink(currentDeeplinkWithCollections.deeplink)
                                navController.navigateUp()
                            },
                            onToggleFavorite = { historyViewModel.toggleFavorite(currentDeeplinkWithCollections.deeplink) },
                            onAddCollectionAndGetId = historyViewModel::addCollectionAndGetId,
                            onAddDeeplinkToCollection = { dId, cId -> historyViewModel.addDeeplinkToCollection(dId, cId) },
                            onRemoveDeeplinkFromCollection = { dId, cId -> historyViewModel.removeDeeplinkFromCollection(dId, cId) },
                            snackbarHostState = snackbarHostState,
                            onDataChanged = { historyViewModel.triggerRefresh() },
                            onPreviewHandlers = { uri, config ->
                                intentLauncher.previewHandlers(uri, config)
                            },
                            environments = environments,
                            activeEnvironment = activeEnvironment,
                            activeVariables = activeVariables,
                            onSelectEnvironment = environmentsViewModel::selectEnvironment,
                            onManageEnvironments = navigateToEnvironments,
                            onDefineVariable = defineVariableInActiveEnv,
                            onInspect = navigateToDiagnostics,
                            onAuditLink = { uri, config ->
                                mainViewModel.auditLink(uri, config, activeVariables)
                            },
                            auditState = aiAuditState,
                            onDismissAudit = mainViewModel::dismissAuditSheet,
                            onRetryAudit = mainViewModel::retryAuditLink,
                            onAcceptAuditCloudConsent = mainViewModel::acceptCloudDisclosureAndRetryAudit,
                            onDismissAuditCloudConsent = mainViewModel::dismissAuditCloudDisclosure,
                            onConfigureByok = navigateToSettings,
                            onUpgradePro = navigateToUpgrade
                        )
                    }
                }
                composable(Screen.QrScanner.route) {
                    QrCodeScannerScreen(
                        onQrCodeScanned = { deeplink ->
                            val encodedDeeplink = Uri.encode(deeplink)
                            navController.navigate("${Screen.Main.route}?deeplink=$encodedDeeplink") {
                                popUpTo(Screen.Main.route) { inclusive = true }
                            }
                        },
                        onBack = { navController.popBackStack() }
                    )
                }
            }
        }
    }
}
