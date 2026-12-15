package com.simdea.deeplinktester.ui.tester

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import com.simdea.deeplinktester.R
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.data.Deeplink
import com.simdea.deeplinktester.platform.HandlerPreviewResult
import com.simdea.deeplinktester.ui.composables.ImportAdbCommandDialog
import com.simdea.deeplinktester.ui.composables.IntentLabSection
import com.simdea.deeplinktester.ui.composables.UriEditor
import com.simdea.deeplinktester.ui.composables.copyAdbCommandToClipboard
import com.simdea.deeplinktester.ui.composables.readClipboardText
import java.net.URI

data class Parameter(var key: String, var value: String)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun TesterScreen(
    initialDeeplink: String?,
    onLaunch: (Deeplink) -> Unit,
    onScanQrCode: () -> Unit,
    onPreviewHandlers: ((String, IntentConfig) -> HandlerPreviewResult)? = null,
    onShowMessage: (String) -> Unit = {}
) {
    var fullUri by remember { mutableStateOf(initialDeeplink ?: "") }
    var intentConfig by remember { mutableStateOf(IntentConfig()) }
    var intentLabExpanded by remember { mutableStateOf(false) }
    var showImportAdbDialog by remember { mutableStateOf(false) }
    var importDialogInitialText by remember { mutableStateOf("") }
    var adbImportVersion by remember { mutableIntStateOf(0) }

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

    val submit = {
        keyboardController?.hide()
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
            val cleanUri = fullUri.trim()
            val title = if (cleanUri.isNotEmpty()) {
                Uri.parse(cleanUri).host ?: "Untitled"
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
                title = { Text(stringResource(id = R.string.app_name)) },
                actions = {
                    IconButton(
                        onClick = {
                            copyAdbCommandToClipboard(context, fullUri, intentConfig, onShowMessage)
                        }
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Copy ADB Command")
                    }
                    IconButton(onClick = openImportDialog) {
                        Icon(Icons.Default.ContentPaste, contentDescription = "Paste ADB Command")
                    }
                    IconButton(onClick = onScanQrCode) {
                        Icon(Icons.Default.QrCodeScanner, contentDescription = "Scan QR Code")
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
                            .heightIn(max = 220.dp)
                    } else {
                        Modifier.weight(1f)
                    },
                    onClick = submit,
                    showButton = true
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            IntentLabSection(
                uri = fullUri,
                config = intentConfig,
                onConfigChanged = { intentConfig = it },
                onCopyAdb = {
                    copyAdbCommandToClipboard(context, fullUri, intentConfig, onShowMessage)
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
        }
    }
}
