package com.simdea.deeplinktester.ui.details

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ManageSearch
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.core.template.EnvironmentVariableValue
import com.simdea.deeplinktester.core.validation.UriValidator
import com.simdea.deeplinktester.data.Collection
import com.simdea.deeplinktester.data.Deeplink
import com.simdea.deeplinktester.data.DeeplinkWithCollections
import com.simdea.deeplinktester.data.EnvironmentWithVariables
import com.simdea.deeplinktester.platform.HandlerPreviewResult
import com.simdea.deeplinktester.ui.ai.AiAuditSheet
import com.simdea.deeplinktester.ui.ai.AiCloudDisclosureDialog
import com.simdea.deeplinktester.ui.composables.AddToCollectionDialog
import com.simdea.deeplinktester.ui.composables.EnvironmentSelectorChip
import com.simdea.deeplinktester.ui.composables.ImportAdbCommandDialog
import com.simdea.deeplinktester.ui.composables.IntentLabSection
import com.simdea.deeplinktester.ui.composables.PrimaryButton
import com.simdea.deeplinktester.ui.composables.SecondaryButton
import com.simdea.deeplinktester.ui.composables.UriEditor
import com.simdea.deeplinktester.ui.composables.copyAdbCommandToClipboard
import com.simdea.deeplinktester.ui.composables.readClipboardText
import com.simdea.deeplinktester.ui.environments.EnvironmentsViewModel
import com.simdea.deeplinktester.ui.main.AiAuditUiState
import kotlinx.coroutines.launch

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
    onPreviewHandlers: ((String, IntentConfig) -> HandlerPreviewResult)? = null,
    environments: List<EnvironmentWithVariables> = emptyList(),
    activeEnvironment: EnvironmentWithVariables? = null,
    activeVariables: Map<String, EnvironmentVariableValue> = emptyMap(),
    onSelectEnvironment: (Int?) -> Unit = {},
    onManageEnvironments: () -> Unit = {},
    onDefineVariable: ((key: String, value: String, isSecret: Boolean) -> Unit)? = null,
    onInspect: ((String) -> Unit)? = null,
    onAuditLink: ((String, IntentConfig) -> Unit)? = null,
    auditState: AiAuditUiState = AiAuditUiState(),
    onDismissAudit: () -> Unit = {},
    onRetryAudit: () -> Unit = {},
    onAcceptAuditCloudConsent: () -> Unit = {},
    onDismissAuditCloudConsent: () -> Unit = {},
    onConfigureByok: () -> Unit = {},
    onUpgradePro: () -> Unit = {}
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
    var showOverflowMenu by remember { mutableStateOf(false) }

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

    if (auditState.showCloudDisclosureDialog) {
        AiCloudDisclosureDialog(
            onConfirm = onAcceptAuditCloudConsent,
            onDismiss = onDismissAuditCloudConsent
        )
    }

    if (auditState.isVisible) {
        AiAuditSheet(
            auditedUrl = auditState.auditedUrl,
            report = auditState.report,
            isLoading = auditState.isLoading,
            error = auditState.error,
            onDismiss = onDismissAudit,
            onRetry = onRetryAudit,
            onConfigureByok = {
                onDismissAudit()
                onConfigureByok()
            },
            onUpgradePro = {
                onDismissAudit()
                onUpgradePro()
            },
            onAcceptCloudConsent = onAcceptAuditCloudConsent,
            onCopiedSummary = { showMessage("Audit summary copied") }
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
        val cleanUri = fullUri.trim()
        val isUriValid = cleanUri.isBlank() || UriValidator.isValid(cleanUri, allowTemplates = true)
        val hasComponent = !intentConfig.targetComponent.isNullOrBlank()
        if ((cleanUri.isNotBlank() && isUriValid) || (cleanUri.isBlank() && hasComponent)) {
            val configJson = if (intentConfig.isDefault()) null else intentConfig.toJson()
            val updatedDeeplink = deeplink.copy(
                title = title,
                deeplink = cleanUri,
                intentConfigJson = configJson
            )
            onSaveAndLaunch(updatedDeeplink, shouldLaunch)
            onDataChanged()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Details",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateUp) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    EnvironmentSelectorChip(
                        environments = environments,
                        activeEnvironment = activeEnvironment,
                        onSelectEnvironment = onSelectEnvironment,
                        onManageEnvironments = onManageEnvironments
                    )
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
                    Box {
                        IconButton(onClick = { showOverflowMenu = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More Actions")
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Copy ADB Command") },
                                leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    val resolved = EnvironmentsViewModel.resolveForLaunch(
                                        fullUri,
                                        intentConfig,
                                        activeVariables
                                    )
                                    copyAdbCommandToClipboard(
                                        context,
                                        resolved.uri,
                                        resolved.intentConfig,
                                        showMessage
                                    )
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Paste ADB Command") },
                                leadingIcon = { Icon(Icons.Default.ContentPaste, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    openImportDialog()
                                }
                            )
                            if (onAuditLink != null) {
                                DropdownMenuItem(
                                    text = { Text("Audit Link (AI)") },
                                    leadingIcon = { Icon(Icons.Default.AutoAwesome, contentDescription = null) },
                                    enabled = fullUri.isNotBlank(),
                                    onClick = {
                                        showOverflowMenu = false
                                        onAuditLink(fullUri.trim(), intentConfig)
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("Delete") },
                                leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
                                onClick = {
                                    showOverflowMenu = false
                                    onDelete(deeplink)
                                    showMessage("Deeplink deleted")
                                }
                            )
                        }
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
                    },
                    activeVariables = activeVariables,
                    activeEnvironmentName = activeEnvironment?.environment?.name,
                    onManageEnvironments = onManageEnvironments,
                    onDefineVariable = onDefineVariable
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            IntentLabSection(
                uri = fullUri,
                config = intentConfig,
                onConfigChanged = { intentConfig = it },
                onCopyAdb = {
                    val resolved = EnvironmentsViewModel.resolveForLaunch(
                        fullUri,
                        intentConfig,
                        activeVariables
                    )
                    copyAdbCommandToClipboard(context, resolved.uri, resolved.intentConfig, showMessage)
                },
                onOpenImportAdb = openImportDialog,
                onPreviewHandlers = onPreviewHandlers?.let { previewFn ->
                    { uri, config ->
                        val resolved = EnvironmentsViewModel.resolveForLaunch(uri, config, activeVariables)
                        previewFn(resolved.uri, resolved.intentConfig)
                    }
                },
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

            if (onAuditLink != null && fullUri.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    AssistChip(
                        onClick = { onAuditLink(fullUri.trim(), intentConfig) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        label = { Text("Audit Link") }
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (onInspect != null && fullUri.isNotBlank()) {
                    OutlinedButton(
                        onClick = {
                            val resolved = EnvironmentsViewModel.resolveForLaunch(
                                fullUri.trim(),
                                intentConfig,
                                activeVariables
                            )
                            onInspect(resolved.uri)
                        },
                        modifier = Modifier.height(56.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ManageSearch,
                            contentDescription = "Inspect",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Inspect")
                    }
                } else {
                    SecondaryButton(
                        text = "Delete",
                        onClick = {
                            onDelete(deeplink)
                            showMessage("Deeplink deleted")
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
                PrimaryButton(
                    text = "Save & Launch",
                    onClick = { submit(true) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
