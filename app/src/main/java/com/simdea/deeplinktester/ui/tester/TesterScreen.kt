package com.simdea.deeplinktester.ui.tester

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simdea.deeplinktester.R
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.core.template.EnvironmentVariableValue
import com.simdea.deeplinktester.core.validation.UriValidator
import com.simdea.deeplinktester.data.Deeplink
import com.simdea.deeplinktester.data.EnvironmentWithVariables
import com.simdea.deeplinktester.platform.HandlerPreviewResult
import com.simdea.deeplinktester.ui.ai.AiAuditSheet
import com.simdea.deeplinktester.ui.ai.AiCloudDisclosureDialog
import com.simdea.deeplinktester.ui.composables.EnvironmentSelectorChip
import com.simdea.deeplinktester.ui.composables.ImportAdbCommandDialog
import com.simdea.deeplinktester.ui.composables.IntentLabSection
import com.simdea.deeplinktester.ui.composables.UriEditor
import com.simdea.deeplinktester.ui.composables.copyAdbCommandToClipboard
import com.simdea.deeplinktester.ui.composables.readClipboardText
import com.simdea.deeplinktester.ui.environments.EnvironmentsViewModel
import com.simdea.deeplinktester.ui.main.AiAuditUiState

data class Parameter(var key: String, var value: String)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun TesterScreen(
    initialDeeplink: String?,
    onLaunch: (Deeplink) -> Unit,
    onScanQrCode: () -> Unit,
    onPreviewHandlers: ((String, IntentConfig) -> HandlerPreviewResult)? = null,
    onShowMessage: (String) -> Unit = {},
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
    var fullUri by remember { mutableStateOf(initialDeeplink ?: "") }
    var intentConfig by remember { mutableStateOf(IntentConfig()) }
    var intentLabExpanded by remember { mutableStateOf(false) }
    var showImportAdbDialog by remember { mutableStateOf(false) }
    var importDialogInitialText by remember { mutableStateOf("") }
    var adbImportVersion by remember { mutableIntStateOf(0) }
    var showOverflowMenu by remember { mutableStateOf(false) }

    LaunchedEffect(initialDeeplink) {
        if (!initialDeeplink.isNullOrBlank()) {
            fullUri = initialDeeplink
            adbImportVersion++
        }
    }

    val context = LocalContext.current
    val keyboardController = LocalSoftwareKeyboardController.current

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
                intentLabExpanded = !importedConfig.isDefault()
                onShowMessage("Imported ADB command")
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
            onCopiedSummary = { onShowMessage("Audit summary copied") }
        )
    }

    val submit = {
        keyboardController?.hide()
        val cleanUri = fullUri.trim()
        val isUriValid = cleanUri.isBlank() || UriValidator.isValid(cleanUri, allowTemplates = true)
        val hasComponent = !intentConfig.targetComponent.isNullOrBlank()
        if ((cleanUri.isNotBlank() && isUriValid) || (cleanUri.isBlank() && hasComponent)) {
            val title = if (cleanUri.isNotEmpty()) {
                UriValidator.extractHostOrFallback(cleanUri, "Untitled")
            } else {
                intentConfig.targetComponent ?: "Intent"
            }
            val configJson = if (intentConfig.isDefault()) null else intentConfig.toJson()
            onLaunch(
                Deeplink(
                    title = title,
                    deeplink = cleanUri,
                    intentConfigJson = configJson
                )
            )
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(id = R.string.app_name),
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
                    IconButton(onClick = onScanQrCode) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = "Scan QR Code")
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
                                        onShowMessage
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
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            key(adbImportVersion) {
                UriEditor(
                    initialUri = fullUri,
                    onUriChanged = { fullUri = it },
                    modifier = if (intentLabExpanded) {
                        Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                    } else {
                        Modifier.weight(1f)
                    },
                    onClick = submit,
                    showButton = true,
                    onInspect = if (onInspect != null && fullUri.isNotBlank()) {
                        {
                            val resolved = EnvironmentsViewModel.resolveForLaunch(
                                fullUri.trim(),
                                intentConfig,
                                activeVariables
                            )
                            onInspect(resolved.uri)
                        }
                    } else {
                        null
                    },
                    activeVariables = activeVariables,
                    activeEnvironmentName = activeEnvironment?.environment?.name,
                    onManageEnvironments = onManageEnvironments,
                    onDefineVariable = onDefineVariable
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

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
                Spacer(modifier = Modifier.height(6.dp))
            }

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
                    copyAdbCommandToClipboard(context, resolved.uri, resolved.intentConfig, onShowMessage)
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
        }
    }
}
