package com.simdea.deeplinktester.ui.qa

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simdea.deeplinktester.qa.QaResultStatus
import com.simdea.deeplinktester.qa.QaTestItemResult
import com.simdea.deeplinktester.qa.QaTestRun
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QaRunnerScreen(
    viewModel: QaRunnerViewModel,
    onNavigateUp: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var pendingSaveFormat by remember { mutableStateOf<QaExportFormat?>(null) }

    val screenshotPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            viewModel.attachScreenshot(uri.toString())
        }
    }

    val saveFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val format = pendingSaveFormat ?: return@rememberLauncherForActivityResult
        pendingSaveFormat = null
        if (uri == null) return@rememberLauncherForActivityResult
        val content = viewModel.formatReport(format) ?: return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { stream ->
                        stream.write(content.toByteArray(Charsets.UTF_8))
                    } ?: error("Unable to open output stream")
                }
            }.onSuccess {
                onShowMessage("Saved ${format.label} QA report")
            }.onFailure { err ->
                onShowMessage("Failed to save report: ${err.localizedMessage ?: "Unknown error"}")
            }
        }
    }

    val shareReport: (QaExportFormat) -> Unit = { format ->
        val text = viewModel.formatReport(format)
        if (text != null) {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = if (format == QaExportFormat.MARKDOWN) "text/plain" else format.mimeType
                putExtra(Intent.EXTRA_SUBJECT, "QA Report: ${uiState.collectionName}")
                putExtra(Intent.EXTRA_TEXT, text)
            }
            context.startActivity(Intent.createChooser(sendIntent, "Share ${format.label} QA Report"))
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = uiState.collectionName.ifBlank { "QA Suite Runner" },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val envText = uiState.environmentName ?: "No Environment"
                        Text(
                            text = "Env: $envText",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateUp) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    val run = uiState.activeRun
                    if (run != null) {
                        if (uiState.isShowingSummary) {
                            TextButton(onClick = viewModel::showStepsView) {
                                Text("Steps")
                            }
                        } else {
                            TextButton(onClick = viewModel::finishRun) {
                                Text("Report")
                            }
                        }
                    }
                }
            )
        }
    ) { paddingValues ->
        when {
            uiState.isLoading -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }

            uiState.activeRun == null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "This collection has no deep links to test.",
                            style = MaterialTheme.typography.titleMedium
                        )
                        OutlinedButton(onClick = onNavigateUp) {
                            Text("Back to Collection")
                        }
                    }
                }
            }

            uiState.isShowingSummary -> {
                QaRunSummaryView(
                    run = uiState.activeRun!!,
                    pastRuns = uiState.pastRuns,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    onShareFormat = shareReport,
                    onCopyMarkdown = {
                        val md = viewModel.formatReport(QaExportFormat.MARKDOWN) ?: return@QaRunSummaryView
                        clipboard.setText(AnnotatedString(md))
                        onShowMessage("Markdown report copied to clipboard")
                    },
                    onSaveFormat = { format ->
                        pendingSaveFormat = format
                        val safeName = uiState.collectionName
                            .lowercase(Locale.US)
                            .replace(Regex("[^a-z0-9]+"), "-")
                            .trim('-')
                            .ifBlank { "qa-report" }
                        saveFileLauncher.launch("$safeName-qa-report.${format.extension}")
                    },
                    onSelectItemToEdit = { index -> viewModel.selectStep(index) },
                    onRestartRun = viewModel::restartRun,
                    onOpenPastRun = viewModel::openPastRun
                )
            }

            else -> {
                val run = uiState.activeRun!!
                val item = uiState.currentItem ?: return@Scaffold
                QaRunnerStepView(
                    run = run,
                    currentIndex = uiState.currentIndex,
                    item = item,
                    lastFeedback = uiState.lastLaunchFeedback,
                    missingVariables = uiState.missingVariables,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(paddingValues),
                    onSelectStep = viewModel::selectStep,
                    onLaunch = viewModel::launchCurrentItem,
                    onMarkStatus = { status -> viewModel.markCurrentItem(status, autoAdvance = true) },
                    onNotesChange = viewModel::updateCurrentNotes,
                    onAttachScreenshot = { screenshotPicker.launch(arrayOf("image/*")) },
                    onClearScreenshot = { viewModel.attachScreenshot(null) },
                    onPrevious = viewModel::previousStep,
                    onNext = viewModel::nextStep
                )
            }
        }
    }
}

@Composable
private fun QaRunnerStepView(
    run: QaTestRun,
    currentIndex: Int,
    item: QaTestItemResult,
    lastFeedback: QaLaunchFeedback?,
    missingVariables: Set<String>,
    modifier: Modifier = Modifier,
    onSelectStep: (Int) -> Unit,
    onLaunch: () -> Unit,
    onMarkStatus: (QaResultStatus) -> Unit,
    onNotesChange: (String) -> Unit,
    onAttachScreenshot: () -> Unit,
    onClearScreenshot: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        val checked = run.checkedCount
        val total = run.totalCount.coerceAtLeast(1)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Step ${currentIndex + 1} of ${run.totalCount}",
                    style = MaterialTheme.typography.labelLarge
                )
                Text(
                    text = "$checked/${run.totalCount} evaluated • ${run.passCount} pass",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
            LinearProgressIndicator(
                progress = { (currentIndex + 1).toFloat() / total.toFloat() },
                modifier = Modifier.fillMaxWidth()
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            run.items.forEachIndexed { idx, entry ->
                val badge = when {
                    entry.checkedAt == null -> "${idx + 1}"
                    entry.status == QaResultStatus.PASS -> "${idx + 1} ✓"
                    entry.status == QaResultStatus.FAIL -> "${idx + 1} ✕"
                    entry.status == QaResultStatus.BLOCKED -> "${idx + 1} !"
                    else -> "${idx + 1} -"
                }
                FilterChip(
                    selected = idx == currentIndex,
                    onClick = { onSelectStep(idx) },
                    label = { Text(badge) }
                )
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = item.title.ifBlank { "Untitled Deep Link" },
                    style = MaterialTheme.typography.titleMedium
                )
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = item.resolvedUri,
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        modifier = Modifier.padding(12.dp)
                    )
                }

                if (missingVariables.isNotEmpty()) {
                    Text(
                        text = "Missing variables: ${missingVariables.joinToString(", ")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Button(
                    onClick = onLaunch,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Launch Deep Link")
                }

                val feedback = lastFeedback ?: item.launchError?.let {
                    QaLaunchFeedback(isSuccess = false, message = it)
                } ?: item.resolvedComponent?.let {
                    QaLaunchFeedback(isSuccess = true, message = "Last target: $it")
                }

                if (feedback != null) {
                    val containerColor = if (feedback.isSuccess) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.errorContainer
                    }
                    val contentColor = if (feedback.isSuccess) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onErrorContainer
                    }
                    Surface(
                        color = containerColor,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = feedback.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentColor,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        }

        OutlinedTextField(
            value = item.notes,
            onValueChange = onNotesChange,
            label = { Text("QA Notes (optional)") },
            placeholder = { Text("Observed screen, fallback behavior, error details...") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 2,
            maxLines = 5
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(onClick = onAttachScreenshot) {
                Icon(
                    imageVector = Icons.Default.AttachFile,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (item.screenshotUri == null) "Attach Screenshot" else "Replace Screenshot")
            }
            if (item.screenshotUri != null) {
                AssistChip(
                    onClick = onClearScreenshot,
                    label = {
                        Text(
                            text = "Screenshot attached",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    trailingIcon = {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Remove screenshot",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                )
            }
        }

        Text(
            text = "MARK RESULT",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = { onMarkStatus(QaResultStatus.PASS) },
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Pass")
            }
            Button(
                onClick = { onMarkStatus(QaResultStatus.FAIL) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                ),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Error, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Fail")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { onMarkStatus(QaResultStatus.BLOCKED) },
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Blocked")
            }
            OutlinedButton(
                onClick = { onMarkStatus(QaResultStatus.SKIPPED) },
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.SkipNext, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Skip")
            }
        }

        HorizontalDivider()

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(
                onClick = onPrevious,
                enabled = currentIndex > 0
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Previous")
            }
            TextButton(onClick = onNext) {
                Text(if (currentIndex >= run.items.lastIndex) "Finish Run" else "Next")
                Spacer(modifier = Modifier.width(4.dp))
                Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun QaRunSummaryView(
    run: QaTestRun,
    pastRuns: List<QaTestRun>,
    modifier: Modifier = Modifier,
    onShareFormat: (QaExportFormat) -> Unit,
    onCopyMarkdown: () -> Unit,
    onSaveFormat: (QaExportFormat) -> Unit,
    onSelectItemToEdit: (Int) -> Unit,
    onRestartRun: () -> Unit,
    onOpenPastRun: (QaTestRun) -> Unit
) {
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val passRate = String.format(Locale.US, "%.1f%%", run.passRatePercent)
                Text(
                    text = "Pass Rate: $passRate",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    text = "${run.passCount} Pass • ${run.failCount} Fail • ${run.blockedCount} Blocked • ${run.skippedCount} Skipped",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    text = "${run.deviceModel} • ${run.osVersion} • v${run.appVersion}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                )
            }
        }

        Text(
            text = "EXPORT & SHARE REPORT",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = onCopyMarkdown,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Copy MD")
            }
            Button(
                onClick = { onShareFormat(QaExportFormat.MARKDOWN) },
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Share MD")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { onShareFormat(QaExportFormat.JSON) },
                modifier = Modifier.weight(1f)
            ) {
                Text("Share JSON")
            }
            OutlinedButton(
                onClick = { onShareFormat(QaExportFormat.CSV) },
                modifier = Modifier.weight(1f)
            ) {
                Text("Share CSV")
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TextButton(
                onClick = { onSaveFormat(QaExportFormat.MARKDOWN) },
                modifier = Modifier.weight(1f)
            ) {
                Text("Save .md")
            }
            TextButton(
                onClick = { onSaveFormat(QaExportFormat.JSON) },
                modifier = Modifier.weight(1f)
            ) {
                Text("Save .json")
            }
            TextButton(
                onClick = { onSaveFormat(QaExportFormat.CSV) },
                modifier = Modifier.weight(1f)
            ) {
                Text("Save .csv")
            }
        }

        OutlinedButton(
            onClick = onRestartRun,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Start New QA Run")
        }

        Text(
            text = "ITEM RESULTS (${run.items.size})",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary
        )

        Card(modifier = Modifier.fillMaxWidth()) {
            Column {
                run.items.forEachIndexed { idx, entry ->
                    if (idx > 0) HorizontalDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${idx + 1}. ${entry.title}",
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = entry.resolvedUri,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (entry.notes.isNotBlank()) {
                                Text(
                                    text = entry.notes,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        TextButton(onClick = { onSelectItemToEdit(idx) }) {
                            Text(entry.status.label)
                        }
                    }
                }
            }
        }

        val otherRuns = pastRuns.filter { it.id != run.id }.take(5)
        if (otherRuns.isNotEmpty()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "RECENT RUNS",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
            Card(modifier = Modifier.fillMaxWidth()) {
                Column {
                    otherRuns.forEachIndexed { idx, past ->
                        if (idx > 0) HorizontalDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${past.environmentName ?: "No Env"} • ${past.passCount}/${past.totalCount} Pass",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                val rate = String.format(Locale.US, "%.1f%%", past.passRatePercent)
                                Text(
                                    text = "Pass rate $rate",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                            TextButton(onClick = { onOpenPastRun(past) }) {
                                Text("View")
                            }
                        }
                    }
                }
            }
        }
    }
}
