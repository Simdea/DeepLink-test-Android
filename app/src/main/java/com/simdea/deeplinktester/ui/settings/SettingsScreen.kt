package com.simdea.deeplinktester.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.sharp.Download
import androidx.compose.material.icons.sharp.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.simdea.deeplinktester.core.model.DeepLinkBundleV2
import com.simdea.deeplinktester.data.Collection
import com.simdea.deeplinktester.data.preferences.ThemeOption

data class ExportBundleOptions(
    val selectedCollectionIds: Set<Int>? = null,
    val includeEnvironments: Boolean = true,
    val stripSecrets: Boolean = true
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onExport: (ExportBundleOptions) -> Unit,
    onImport: () -> Unit,
    onManageEnvironments: () -> Unit = {},
    collections: List<Collection> = emptyList(),
    environmentCount: Int = 0,
    activeEnvironmentName: String? = null,
    pendingImportBundle: DeepLinkBundleV2? = null,
    onConfirmImport: (DeepLinkBundleV2) -> Unit = {},
    onDismissImport: () -> Unit = {},
    themeOption: ThemeOption,
    onThemeOptionSelected: (ThemeOption) -> Unit
) {
    var showExportDialog by remember { mutableStateOf(false) }

    if (showExportDialog) {
        ExportOptionsDialog(
            collections = collections,
            environmentCount = environmentCount,
            onDismiss = { showExportDialog = false },
            onConfirm = { options ->
                showExportDialog = false
                onExport(options)
            }
        )
    }

    pendingImportBundle?.let { bundle ->
        ImportBundlePreviewDialog(
            bundle = bundle,
            onDismiss = onDismissImport,
            onConfirm = { onConfirmImport(bundle) }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Text(
                text = "APPEARANCE",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Card {
                Column {
                    ThemeOption.entries.forEach { option ->
                        ThemeSettingItem(
                            text = option.name.lowercase().replaceFirstChar(Char::titlecase),
                            selected = themeOption == option,
                            onClick = { onThemeOptionSelected(option) }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = "ENVIRONMENTS",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Card {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onManageEnvironments)
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Layers,
                        contentDescription = null
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Manage Environments", style = MaterialTheme.typography.bodyLarge)
                        val subtitle = if (activeEnvironmentName != null) {
                            "Active: $activeEnvironmentName ($environmentCount configured)"
                        } else {
                            "$environmentCount environment(s) configured"
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = "DATA",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Card {
                Column {
                    DataSettingItem(
                        text = "Export Collections & Environments",
                        icon = Icons.Sharp.Download,
                        onClick = { showExportDialog = true }
                    )
                    HorizontalDivider()
                    DataSettingItem(
                        text = "Import JSON Bundle",
                        icon = Icons.Sharp.Upload,
                        onClick = onImport
                    )
                }
            }
        }
    }
}

@Composable
private fun ExportOptionsDialog(
    collections: List<Collection>,
    environmentCount: Int,
    onDismiss: () -> Unit,
    onConfirm: (ExportBundleOptions) -> Unit
) {
    var exportAll by remember { mutableStateOf(true) }
    var includeEnvironments by remember { mutableStateOf(true) }
    var stripSecrets by remember { mutableStateOf(true) }
    val selectedIds = remember(collections) {
        mutableStateListOf<Int>().apply {
            addAll(collections.map { it.collectionId })
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export Bundle (v2)") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Scope",
                    style = MaterialTheme.typography.labelLarge
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { exportAll = true },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = exportAll, onClick = { exportAll = true })
                    Text("All Collections & Environments", style = MaterialTheme.typography.bodyMedium)
                }
                if (collections.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { exportAll = false },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = !exportAll, onClick = { exportAll = false })
                        Text("Selected Collections", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (!exportAll) {
                        Column(modifier = Modifier.padding(start = 16.dp)) {
                            collections.forEach { col ->
                                val checked = col.collectionId in selectedIds
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            if (checked) selectedIds.remove(col.collectionId)
                                            else selectedIds.add(col.collectionId)
                                        },
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { isChecked ->
                                            if (isChecked && !checked) selectedIds.add(col.collectionId)
                                            else if (!isChecked) selectedIds.remove(col.collectionId)
                                        }
                                    )
                                    Text(col.name, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { includeEnvironments = !includeEnvironments },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = includeEnvironments,
                                    onCheckedChange = { includeEnvironments = it }
                                )
                                Text(
                                    "Include Environments ($environmentCount)",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Strip secret variable values",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = "Exports isSecret values as empty strings for safe sharing",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    Switch(
                        checked = stripSecrets,
                        onCheckedChange = { stripSecrets = it }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val options = if (exportAll) {
                        ExportBundleOptions(
                            selectedCollectionIds = null,
                            includeEnvironments = true,
                            stripSecrets = stripSecrets
                        )
                    } else {
                        ExportBundleOptions(
                            selectedCollectionIds = selectedIds.toSet(),
                            includeEnvironments = includeEnvironments,
                            stripSecrets = stripSecrets
                        )
                    }
                    onConfirm(options)
                },
                enabled = exportAll || selectedIds.isNotEmpty() || includeEnvironments
            ) {
                Text("Export")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun ImportBundlePreviewDialog(
    bundle: DeepLinkBundleV2,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val collectionCount = bundle.collections.size
    val linkCount = bundle.collections.sumOf { it.items.size } + bundle.deeplinks.size
    val envCount = bundle.environments.size
    val strippedSecretCount = bundle.environments.sumOf { env ->
        env.variables.count { it.isSecret && it.value.isEmpty() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import Preview") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "$collectionCount collection(s), $linkCount link(s), $envCount environment(s)",
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = "Matching collection and environment names will be merged without creating duplicates.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary
                )
                if (strippedSecretCount > 0) {
                    Text(
                        text = "$strippedSecretCount stripped secret variable(s) will preserve any existing local values.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm) {
                Text("Import & Merge")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@Composable
private fun ThemeSettingItem(
    text: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge)
        RadioButton(
            selected = selected,
            onClick = onClick
        )
    }
}

@Composable
private fun DataSettingItem(
    text: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text, style = MaterialTheme.typography.bodyLarge)
        Icon(
            imageVector = icon,
            contentDescription = null
        )
    }
}
