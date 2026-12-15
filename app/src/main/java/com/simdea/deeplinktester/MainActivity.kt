package com.simdea.deeplinktester

import android.content.ActivityNotFoundException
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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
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
import com.simdea.deeplinktester.ui.ads.BannerAd
import com.simdea.deeplinktester.ui.history.HistoryScreen
import com.simdea.deeplinktester.data.preferences.ThemeOption
import com.simdea.deeplinktester.ui.history.HistoryViewModel
import com.simdea.deeplinktester.ui.scanner.QrCodeScannerScreen
import androidx.compose.foundation.isSystemInDarkTheme
import com.simdea.deeplinktester.ui.collections.CollectionsScreen
import com.simdea.deeplinktester.ui.main.MainViewModel
import com.simdea.deeplinktester.ui.tester.TesterScreen
import com.simdea.deeplinktester.ui.onboarding.OnboardingScreen
import com.simdea.deeplinktester.ui.onboarding.OnboardingViewModel
import com.simdea.deeplinktester.ui.settings.SettingsScreen
import com.simdea.deeplinktester.ui.details.DetailsScreen
import com.simdea.deeplinktester.ui.collectiondetails.CollectionDetailsScreen
import com.simdea.deeplinktester.ui.settings.SettingsViewModel
import com.simdea.deeplinktester.ui.theme.DeepLinkTestAndroidTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URLEncoder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.Science
import androidx.core.graphics.toColorInt

sealed class Screen(val route: String, val resourceId: Int, val icon: @Composable () -> Unit) {
    object Splash : Screen("splash", 0, { /* No icon */ })
    object Main : Screen("main", R.string.main_screen_title, { Icon(Icons.Outlined.Science, contentDescription = null) })
    object History : Screen("history", R.string.history_screen_title, { Icon(Icons.Outlined.History, contentDescription = null) })
    object Collections : Screen("collections", R.string.collections_screen_title, { Icon(Icons.Outlined.CollectionsBookmark, contentDescription = null) })
    object Settings : Screen("settings", R.string.settings_screen_title, { Icon(Icons.Outlined.Settings, contentDescription = null) })
    object QrScanner : Screen("qrScanner", R.string.qr_scanner_title, { Icon(Icons.Filled.QrCodeScanner, contentDescription = null) })
    object Onboarding : Screen("onboarding", R.string.onboarding_screen_title, { Icon(Icons.Filled.Info, contentDescription = null) })
    object Details : Screen("details/{deeplinkId}", R.string.details_screen_title, { Icon(Icons.Filled.Info, contentDescription = null) }) {
        fun createRoute(deeplinkId: Int) = "details/$deeplinkId"
    }
    object CollectionDetails : Screen("collection-details/{collectionId}", R.string.collection_details_screen_title, { Icon(Icons.Filled.Info, contentDescription = null) }) {
        fun createRoute(collectionId: Int) = "collection-details/$collectionId"
    }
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
        MobileAds.initialize(this)
        setContent {
            AppNavigation()
        }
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
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val bundleCodec = appContainer.collectionBundleCodec

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        uri?.let {
            scope.launch {
                runCatching {
                    val bundle = historyViewModel.buildExportBundle()
                    val json = bundleCodec.encode(bundle)
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(it)?.use { outputStream ->
                            outputStream.write(json.toByteArray(Charsets.UTF_8))
                        } ?: error("Unable to open output stream")
                    }
                    bundle
                }.onSuccess { bundle ->
                    val linkCount = bundle.collections.sumOf { col -> col.items.size } + bundle.deeplinks.size
                    snackbarHostState.showSnackbar(
                        message = "Exported ${bundle.collections.size} collections and $linkCount links",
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
                    val bundle = bundleCodec.decode(json)
                    historyViewModel.importBundle(bundle)
                }.onSuccess { result ->
                    snackbarHostState.showSnackbar(
                        message = "Imported ${result.addedDeeplinks} links (${result.linkedCollections} collection links)",
                        duration = SnackbarDuration.Short
                    )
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
                        BannerAd()
                        NavigationBar {
                            items.forEach { screen ->
                                val isSelected = currentDestination?.hierarchy?.any { dest -> dest.route?.startsWith(screen.route) == true } == true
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
                                try {
                                    val launchBrowser = Intent(Intent.ACTION_VIEW).apply {
                                        data = Uri.parse(deeplink.deeplink)
                                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                    }
                                    context.startActivity(launchBrowser)
                                } catch (e: ActivityNotFoundException) {
                                    scope.launch {
                                        snackbarHostState.showSnackbar(
                                            message = context.getString(R.string.activity_not_found_error),
                                            duration = SnackbarDuration.Short
                                        )
                                    }
                                }
                            },
                            onScanQrCode = { navController.navigate(Screen.QrScanner.route) }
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
                                try {
                                    val launchBrowser = Intent(Intent.ACTION_VIEW).apply {
                                        data = Uri.parse(deeplink.deeplink)
                                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                    }
                                    context.startActivity(launchBrowser)
                                } catch (e: ActivityNotFoundException) {
                                    scope.launch {
                                        snackbarHostState.showSnackbar(
                                            message = context.getString(R.string.activity_not_found_error),
                                            duration = SnackbarDuration.Short
                                        )
                                    }
                                }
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
                            snackbarHostState = snackbarHostState
                        )
                    }
                    composable(Screen.Collections.route) {
                        val collections by historyViewModel.collectionsWithDeeplinkCount.collectAsState()
                        val searchQuery by historyViewModel.collectionSearchQuery.collectAsState()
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
                            snackbarHostState = snackbarHostState
                        )
                    }
                    composable(
                        route = Screen.CollectionDetails.route,
                        arguments = listOf(navArgument("collectionId") { type = NavType.IntType })
                    ) {
                        val collectionId by historyViewModel.selectedCollectionId.collectAsState()
                        val collection = historyViewModel.collections.collectAsState().value.find { it.collectionId == collectionId }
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
                                    try {
                                        val launchBrowser = Intent(Intent.ACTION_VIEW).apply {
                                            data = Uri.parse(deeplink.deeplink)
                                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                        }
                                        context.startActivity(launchBrowser)
                                    } catch (e: ActivityNotFoundException) {
                                        scope.launch {
                                            snackbarHostState.showSnackbar(
                                                message = context.getString(R.string.activity_not_found_error),
                                                duration = SnackbarDuration.Short
                                            )
                                        }
                                    }
                                },
                                onRemove = { historyViewModel.removeDeeplink(it) },
                                onToggleFavorite = { historyViewModel.toggleFavorite(it) }
                            )
                        }
                    }
                    composable(Screen.Settings.route) {
                        val settingsViewModel: SettingsViewModel = viewModel(
                            factory = SettingsViewModel.provideFactory(appContainer)
                        )
                        val themeOption by settingsViewModel.themeOptionFlow.collectAsState(initial = ThemeOption.SYSTEM)
                        SettingsScreen(
                            onExport = { exportLauncher.launch("deeplink-collection.json") },
                            onImport = { importLauncher.launch(arrayOf("*/*")) },
                            themeOption = themeOption,
                            onThemeOptionSelected = { settingsViewModel.updateThemeOption(it) }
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
                                        try {
                                            val launchBrowser = Intent(Intent.ACTION_VIEW).apply {
                                                data = Uri.parse(updatedDeeplink.deeplink)
                                                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                            }
                                            context.startActivity(launchBrowser)
                                        } catch (e: ActivityNotFoundException) {
                                            scope.launch {
                                                snackbarHostState.showSnackbar(
                                                    message = context.getString(R.string.activity_not_found_error),
                                                    duration = SnackbarDuration.Short
                                                )
                                            }
                                        }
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
                                onDataChanged = { historyViewModel.triggerRefresh() }
                            )
                        }
                    }
                    composable(Screen.QrScanner.route) {
                        QrCodeScannerScreen(
                            onQrCodeScanned = { deeplink ->
                                val encodedDeeplink = URLEncoder.encode(deeplink, "UTF-8")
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
