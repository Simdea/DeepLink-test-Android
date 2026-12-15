package com.simdea.deeplinktester.ui.collections

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simdea.deeplinktester.core.ai.GeneratedTestCase
import com.simdea.deeplinktester.core.ai.TestSuiteGenerationInput
import com.simdea.deeplinktester.data.Collection
import com.simdea.deeplinktester.data.CollectionWithDeeplinkCount
import com.simdea.deeplinktester.data.EnvironmentWithVariables
import com.simdea.deeplinktester.ui.ai.AiCloudDisclosureDialog
import com.simdea.deeplinktester.ui.ai.AiSuiteGeneratorSheet
import com.simdea.deeplinktester.ui.composables.DeleteCollectionDialog
import com.simdea.deeplinktester.ui.composables.EditCollectionDialog
import com.simdea.deeplinktester.ui.composables.EnvironmentSelectorChip
import com.simdea.deeplinktester.ui.composables.NewCollectionDialog
import com.simdea.deeplinktester.ui.composables.PrimaryButton
import com.simdea.deeplinktester.ui.history.AiSuiteGeneratorUiState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CollectionsScreen(
    collections: List<CollectionWithDeeplinkCount>,
    searchQuery: String,
    onSearchQueryChanged: (String) -> Unit,
    onAddCollection: (String) -> Unit,
    onCollectionClick: (Int) -> Unit,
    onUpdateCollection: (Collection) -> Unit,
    onDeleteCollection: (Collection) -> Unit,
    snackbarHostState: SnackbarHostState,
    environments: List<EnvironmentWithVariables> = emptyList(),
    activeEnvironment: EnvironmentWithVariables? = null,
    onSelectEnvironment: (Int?) -> Unit = {},
    onManageEnvironments: () -> Unit = {},
    aiSuiteState: AiSuiteGeneratorUiState = AiSuiteGeneratorUiState(),
    onOpenAiSuiteGenerator: () -> Unit = {},
    onDismissAiSuiteGenerator: () -> Unit = {},
    onGenerateTestSuite: (TestSuiteGenerationInput) -> Unit = {},
    onSaveGeneratedSuite: (collectionName: String, selectedCases: List<GeneratedTestCase>) -> Unit = { _, _ -> },
    onConfigureByok: () -> Unit = {},
    onUpgradePro: () -> Unit = {},
    onAcceptSuiteCloudConsent: () -> Unit = {},
    onDismissSuiteCloudConsent: () -> Unit = {}
) {
    var showNewCollectionDialog by remember { mutableStateOf(false) }
    var collectionToEdit by remember { mutableStateOf<Collection?>(null) }
    var collectionToDelete by remember { mutableStateOf<Collection?>(null) }
    val scope = rememberCoroutineScope()

    if (showNewCollectionDialog) {
        NewCollectionDialog(
            onDismiss = { showNewCollectionDialog = false },
            onConfirm = {
                onAddCollection(it)
                showNewCollectionDialog = false
                scope.launch {
                    snackbarHostState.showSnackbar("Collection '$it' created")
                }
            }
        )
    }

    collectionToEdit?.let { collection ->
        EditCollectionDialog(
            collection = collection,
            onDismiss = { collectionToEdit = null },
            onConfirm = { newName ->
                onUpdateCollection(collection.copy(name = newName))
                collectionToEdit = null
                scope.launch {
                    snackbarHostState.showSnackbar("Collection renamed to '$newName'")
                }
            }
        )
    }

    collectionToDelete?.let { collection ->
        DeleteCollectionDialog(
            collection = collection,
            onDismiss = { collectionToDelete = null },
            onConfirm = {
                onDeleteCollection(collection)
                collectionToDelete = null
                scope.launch {
                    snackbarHostState.showSnackbar("Collection '${collection.name}' deleted")
                }
            }
        )
    }

    if (aiSuiteState.showCloudDisclosureDialog) {
        AiCloudDisclosureDialog(
            onConfirm = onAcceptSuiteCloudConsent,
            onDismiss = onDismissSuiteCloudConsent
        )
    }

    if (aiSuiteState.isSheetOpen) {
        AiSuiteGeneratorSheet(
            generatedSuite = aiSuiteState.generatedSuite,
            isGenerating = aiSuiteState.isGenerating,
            error = aiSuiteState.error,
            onDismiss = onDismissAiSuiteGenerator,
            onGenerate = onGenerateTestSuite,
            onSaveToCollection = onSaveGeneratedSuite,
            onConfigureByok = {
                onDismissAiSuiteGenerator()
                onConfigureByok()
            },
            onUpgradePro = {
                onDismissAiSuiteGenerator()
                onUpgradePro()
            },
            onAcceptCloudConsent = onAcceptSuiteCloudConsent,
            existingCollections = collections.map { it.collection }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Collections",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                actions = {
                    EnvironmentSelectorChip(
                        environments = environments,
                        activeEnvironment = activeEnvironment,
                        onSelectEnvironment = onSelectEnvironment,
                        onManageEnvironments = onManageEnvironments
                    )
                    IconButton(onClick = onOpenAiSuiteGenerator) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = "Generate Suite with AI"
                        )
                    }
                }
            )
        },
        floatingActionButton = {
            PrimaryButton(
                text = "+ New Collection",
                onClick = { showNewCollectionDialog = true }
            )
        },
        floatingActionButtonPosition = FabPosition.Center
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .consumeWindowInsets(paddingValues)
                .imePadding()
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChanged,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                placeholder = { Text("Search collections") },
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = "Search")
                },
                singleLine = true
            )

            FilledTonalButton(
                onClick = onOpenAiSuiteGenerator,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Generate Suite with AI")
            }

            if (collections.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.Folder,
                            contentDescription = "No Collections",
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "Create your first collection to get started!",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    items(
                        items = collections,
                        key = { it.collection.collectionId }
                    ) { collection ->
                        CollectionItem(
                            collection = collection,
                            onClick = { onCollectionClick(collection.collection.collectionId) },
                            onEditClick = { collectionToEdit = collection.collection },
                            onDeleteClick = { collectionToDelete = collection.collection }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CollectionItem(
    collection: CollectionWithDeeplinkCount,
    onClick: () -> Unit,
    onEditClick: () -> Unit,
    onDeleteClick: () -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.Folder,
                contentDescription = "Collection",
                modifier = Modifier.size(40.dp)
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = collection.collection.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${collection.deeplinkCount} links",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
            Box {
                IconButton(onClick = { showMenu = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "More options")
                }
                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Edit") },
                        onClick = {
                            onEditClick()
                            showMenu = false
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete") },
                        onClick = {
                            onDeleteClick()
                            showMenu = false
                        }
                    )
                }
            }
        }
    }
}
