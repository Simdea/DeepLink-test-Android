package com.simdea.deeplinktester.ui.details

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.data.Collection
import com.simdea.deeplinktester.data.Deeplink
import com.simdea.deeplinktester.data.DeeplinkWithCollections
import com.simdea.deeplinktester.platform.HandlerPreviewResult
import com.simdea.deeplinktester.ui.composables.AddToCollectionDialog
import com.simdea.deeplinktester.ui.composables.ImportAdbCommandDialog
import com.simdea.deeplinktester.ui.composables.IntentLabSection
import com.simdea.deeplinktester.ui.composables.PrimaryButton
import com.simdea.deeplinktester.ui.composables.SecondaryButton
import com.simdea.deeplinktester.ui.composables.UriEditor
import com.simdea.deeplinktester.ui.composables.copyAdbCommandToClipboard
import com.simdea.deeplinktester.ui.composables.readClipboardText
import kotlinx.coroutines.launch
import java.net.URI

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DetailsScreen(
    deeplinkWithCollections: DeeplinkWithCollections,
    allCollections: List<Collection>,
    onNavigateUp: () -> Unit,
    onSaveAndLaunch: (Deeplink, Boolean) -> Unit,
    onDelete: (Deeplink) -> Unit,
    onToggleFavorite: (Deeplink) -> Unit,
    onAddCollectionAndGetId: suspend (String) -> Long,
    onAddDeeplinkToCollection: (Int, Int) -> Unit,
    onRemoveDeeplinkFromCollection: (Int, Int) -> Unit,
    snackbarHostState: SnackbarHostState,
    onDataChanged: () -> Unit,
    onPreviewHandlers: ((String, IntentConfig) -> HandlerPreviewResult)? = null
) {
    val deeplink = deeplinkWithCollections.deeplink
    var title by remember { mutableStateOf(deeplink.title) }
    var fullUri by remember { mutableStateOf(deeplink.deeplink) }
    var intentConfig by remember(deeplink.id) {
        mutableStateOf(IntentConfig.fromJsonOrNull(deeplink.intentConfigJson) ?: IntentConfig())
    }
    var intentLabExpanded by remember(deeplink.id) {
        mutableStateOf(deeplink.intentConfigJson != null)
    }
    var showAddToCollectionDialog by remember { mutableStateOf(false) }
    var showImportAdbDialog by remember { mutableStateOf(false) }
    var importDialogInitialText by remember { mutableStateOf("") }
    var adbImportVersion by remember { mutableIntStateOf(0) }

    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val showMessage: (String) -> Unit = { message ->
        scope.launch {
            snackbarHostState.showSnackbar(message)
        }
    }

    val openImportDialog = {
        importDialogInitialText = readClipboardText(context)
        showImportAdbDialog = true
    }

    if (showImportAdbDialog) {
        ImportAdbCommandDialog(
            initialCommand = importDialogInitialText,
            onDismiss = { showImportAdbDialog = false },
            onImport = { importedUri, importedConfig ->
                fullUri = importedUri
                intentConfig = importedConfig
                adbImportVersion++
                intentLabExpanded = true
                showMessage("Imported ADB command")
            },
            context = context
        )
    }

    if (showAddToCollectionDialog) {
        AddToCollectionDialog(
            allCollections = allCollections,
            onDismiss = { showAddToCollectionDialog = false },
            onConfirm = { selectedCollectionId, newCollectionName ->
                showAddToCollectionDialog = false
                scope.launch {
                    if (newCollectionName != null && newCollectionName.isNotBlank()) {
                        val newCollectionId = onAddCollectionAndGetId(newCollectionName)
                        onAddDeeplinkToCollection(deeplink.id, newCollectionId.toInt())
                        snackbarHostState.showSnackbar("Added to new collection '$newCollectionName'")
                    } else if (selectedCollectionId != null) {
                        onAddDeeplinkToCollection(deeplink.id, selectedCollectionId)
                        val collectionName = allCollections.find { it.collectionId == selectedCollectionId }?.name
                        snackbarHostState.showSnackbar("Added to collection '$collectionName'")
                    }
                    onDataChanged()
                }
            }
        )
    }

    LaunchedEffect(deeplink) {
        title = deeplink.title
        fullUri = deeplink.deeplink
        intentConfig = IntentConfig.fromJsonOrNull(deeplink.intentConfigJson) ?: IntentConfig()
    }

    val submit = { shouldLaunch: Boolean ->
        var isError = false
        try {
            if (fullUri.isNotBlank()) {
                URI(fullUri)
            }
        } catch (_: Exception) {
            isError = true
        }

        val hasComponent = !intentConfig.targetComponent.isNullOrBlank()
        if ((fullUri.isNotBlank() && !isError) || (fullUri.isBlank() && hasComponent)) {
            val configJson = if (intentConfig.isDefault()) null else intentConfig.toJson()
            val updatedDeeplink = deeplink.copy(
                title = title,
                deeplink = fullUri.trim(),
                intentConfigJson = configJson
            )
            onSaveAndLaunch(updatedDeeplink, shouldLaunch)
            onDataChanged()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Deeplink Details") },
                navigationIcon = {
                    IconButton(onClick = onNavigateUp) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            copyAdbCommandToClipboard(context, fullUri, intentConfig, showMessage)
                        }
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy ADB Command")
                    }
                    IconButton(onClick = openImportDialog) {
                        Icon(Icons.Default.ContentPaste, contentDescription = "Paste ADB Command")
                    }
                    IconButton(onClick = {
                        submit(false)
                        showMessage("Deeplink saved")
                    }) {
                        Icon(Icons.Default.Save, contentDescription = "Save")
                    }
                    IconButton(onClick = {
                        onToggleFavorite(deeplink)
                        onDataChanged()
                        showMessage(
                            if (deeplink.isFavorite) "Removed from favorites" else "Added to favorites"
                        )
                    }) {
                        Icon(
                            if (deeplink.isFavorite) Icons.Filled.Star else Icons.Outlined.StarOutline,
                            contentDescription = "Favorite"
                        )
                    }
                }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .consumeWindowInsets(paddingValues)
                .imePadding()
                .padding(16.dp)
        ) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Title (Optional)") },
                singleLine = true
            )
            Spacer(modifier = Modifier.height(8.dp))

            key(adbImportVersion) {
                UriEditor(
                    initialUri = fullUri,
                    onUriChanged = { fullUri = it },
                    modifier = if (intentLabExpanded) {
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 200.dp)
                    } else {
                        Modifier.weight(1f)
                    }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            IntentLabSection(
                uri = fullUri,
                config = intentConfig,
                onConfigChanged = { intentConfig = it },
                onCopyAdb = {
                    copyAdbCommandToClipboard(context, fullUri, intentConfig, showMessage)
                },
                onOpenImportAdb = openImportDialog,
                onPreviewHandlers = onPreviewHandlers,
                expanded = intentLabExpanded,
                onExpandedChange = { intentLabExpanded = it },
                modifier = if (intentLabExpanded) {
                    Modifier.weight(1f)
                } else {
                    Modifier.fillMaxWidth()
                }
            )

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Collections",
                    style = MaterialTheme.typography.titleLarge
                )
                TextButton(onClick = { showAddToCollectionDialog = true }) {
                    Text("+ Add to Collection")
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                deeplinkWithCollections.collections.forEach { collection ->
                    InputChip(
                        selected = false,
                        onClick = { /* Non-interactive, for display only */ },
                        label = { Text(collection.name) },
                        trailingIcon = {
                            IconButton(
                                onClick = {
                                    onRemoveDeeplinkFromCollection(deeplink.id, collection.collectionId)
                                    onDataChanged()
                                    showMessage("Removed from '${collection.name}'")
                                },
                                modifier = Modifier.size(18.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Remove from collection")
                            }
                        }
                    )
                }
            }

            if (!intentLabExpanded) {
                Spacer(modifier = Modifier.weight(1f))
            } else {
                Spacer(modifier = Modifier.height(8.dp))
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                SecondaryButton(
                    text = "Delete",
                    onClick = {
                        onDelete(deeplink)
                        showMessage("Deeplink deleted")
                    },
                    modifier = Modifier.weight(1f)
                )
                PrimaryButton(
                    text = "Save & Launch",
                    onClick = { submit(true) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
