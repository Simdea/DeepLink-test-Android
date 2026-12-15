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
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material.icons.sharp.Download
import androidx.compose.material.icons.sharp.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.simdea.deeplinktester.ai.AiPreferences
import com.simdea.deeplinktester.ai.ByokProviderType
import com.simdea.deeplinktester.ai.NanoAvailability
import com.simdea.deeplinktester.core.billing.EntitlementState
import com.simdea.deeplinktester.core.billing.EntitlementTier
import com.simdea.deeplinktester.core.model.DeepLinkBundleV2
import com.simdea.deeplinktester.data.Collection
import com.simdea.deeplinktester.data.preferences.ThemeOption
import com.simdea.deeplinktester.monitors.LinkMonitor
import com.simdea.deeplinktester.pairing.LanPairingState
import com.simdea.deeplinktester.sync.AuthUser
import com.simdea.deeplinktester.ui.ai.AiSettingsSection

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
    onThemeOptionSelected: (ThemeOption) -> Unit,
    entitlementState: EntitlementState = EntitlementState.FREE,
    authUser: AuthUser? = null,
    cloudSyncEnabled: Boolean = false,
    syncEnvironmentSecrets: Boolean = false,
    monitors: List<LinkMonitor> = emptyList(),
    onOpenUpgrade: () -> Unit = {},
    onRestorePurchases: () -> Unit = {},
    onManageSubscription: () -> Unit = {},
    onSignInWithGoogle: () -> Unit = {},
    onSignInWithGitHub: () -> Unit = {},
    onSignOut: () -> Unit = {},
    onToggleCloudSync: (Boolean) -> Unit = {},
    onToggleSyncSecrets: (Boolean) -> Unit = {},
    onSyncNow: () -> Unit = {},
    onDeleteMonitor: (String) -> Unit = {},
    aiPreferences: AiPreferences = AiPreferences(),
    maskedByokKeyPreview: String? = null,
    nanoAvailability: NanoAvailability = NanoAvailability.UNAVAILABLE,
    onSaveByokConfig: (ByokProviderType, String, String, String?) -> Unit = { _, _, _, _ -> },
    onClearByokKey: () -> Unit = {},
    onTogglePreferOnDeviceOffline: (Boolean) -> Unit = {},
    onDownloadGeminiNano: () -> Unit = {},
    onToggleCloudDisclosure: (Boolean) -> Unit = {},
    lanPairingState: LanPairingState = LanPairingState(),
    onToggleLanPairing: (Boolean) -> Unit = {},
    onRegenerateLanPin: () -> Unit = {},
    onClearLanDispatchLog: () -> Unit = {},
    onShowMessage: (String) -> Unit = {}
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
                text = "CLI & AGENT PAIRING",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            LanPairingSection(
                state = lanPairingState,
                onTogglePairing = onToggleLanPairing,
                onRegeneratePin = onRegenerateLanPin,
                onClearLog = onClearLanDispatchLog,
                onShowMessage = onShowMessage
            )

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

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = "PLANS & BILLING",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Card {
                Column {
                    val tierSummary = when (entitlementState.tier) {
                        EntitlementTier.FREE -> "Free (OSS + Ads) — Tap to remove ads or unlock Pro"
                        EntitlementTier.SUPPORTER -> "Supporter (Ad-Free) — Tap to view Pro features"
                        EntitlementTier.PRO -> {
                            val quota = "${entitlementState.aiMonthlyQuotaUsed}/${entitlementState.aiMonthlyQuotaLimit} AI calls used"
                            "Pro Active • $quota"
                        }
                        EntitlementTier.TEAM -> "Team Plan Active"
                    }
                    SettingsActionRow(
                        title = if (entitlementState.tier == EntitlementTier.FREE) {
                            "Upgrade to Supporter / Pro"
                        } else {
                            "Current Plan: ${entitlementState.tier.name.lowercase().replaceFirstChar(Char::titlecase)}"
                        },
                        subtitle = tierSummary,
                        icon = Icons.Default.WorkspacePremium,
                        onClick = onOpenUpgrade
                    )
                    HorizontalDivider()
                    SettingsActionRow(
                        title = "Restore Purchases",
                        subtitle = "Re-check Google Play receipts & entitlements",
                        icon = Icons.Default.Restore,
                        onClick = onRestorePurchases
                    )
                    HorizontalDivider()
                    SettingsActionRow(
                        title = "Manage Subscription",
                        subtitle = "Open Google Play Subscriptions",
                        icon = Icons.Default.Subscriptions,
                        onClick = onManageSubscription
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = "AI COPILOT",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            AiSettingsSection(
                preferences = aiPreferences,
                isProEntitled = entitlementState.hasManagedAi,
                maskedByokKeyPreview = maskedByokKeyPreview,
                nanoAvailability = nanoAvailability,
                onSaveByokConfig = onSaveByokConfig,
                onClearByokKey = onClearByokKey,
                onTogglePreferOnDeviceOffline = onTogglePreferOnDeviceOffline,
                onDownloadGeminiNano = onDownloadGeminiNano,
                onToggleCloudDisclosure = onToggleCloudDisclosure,
                onUpgradeProClick = onOpenUpgrade
            )

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = "ACCOUNT & CLOUD SYNC",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            Card {
                Column {
                    if (authUser == null) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Default.AccountCircle, contentDescription = null)
                                Column {
                                    Text(
                                        text = "Not signed in",
                                        style = MaterialTheme.typography.bodyLarge
                                    )
                                    Text(
                                        text = "Free tier works 100% offline. Sign in to sync Pro collections & monitors across devices.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = onSignInWithGoogle,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Google")
                                }
                                OutlinedButton(
                                    onClick = onSignInWithGitHub,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("GitHub")
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(Icons.Default.AccountCircle, contentDescription = null)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = authUser.displayName?.takeIf { it.isNotBlank() }
                                        ?: authUser.email
                                        ?: "Signed-in User",
                                    style = MaterialTheme.typography.bodyLarge
                                )
                                authUser.email?.let { email ->
                                    Text(
                                        text = email,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                }
                            }
                            TextButton(onClick = onSignOut) {
                                Text("Sign Out")
                            }
                        }
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (entitlementState.hasCloudSync) {
                                    onToggleCloudSync(!cloudSyncEnabled)
                                } else {
                                    onOpenUpgrade()
                                }
                            }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(Icons.Default.CloudSync, contentDescription = null)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Firestore Cloud Sync", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                text = if (entitlementState.hasCloudSync) {
                                    "Sync collections, links & environments across devices"
                                } else {
                                    "Pro feature — tap to upgrade"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                        Switch(
                            checked = cloudSyncEnabled && entitlementState.hasCloudSync,
                            onCheckedChange = { checked ->
                                if (entitlementState.hasCloudSync) {
                                    onToggleCloudSync(checked)
                                } else {
                                    onOpenUpgrade()
                                }
                            }
                        )
                    }

                    if (entitlementState.hasCloudSync) {
                        HorizontalDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleSyncSecrets(!syncEnvironmentSecrets) }
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Include Secret Variable Values",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = "When off (recommended), isSecret environment values stay local-only.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.secondary
                                )
                            }
                            Switch(
                                checked = syncEnvironmentSecrets,
                                onCheckedChange = onToggleSyncSecrets
                            )
                        }

                        if (authUser != null && cloudSyncEnabled) {
                            HorizontalDivider()
                            SettingsActionRow(
                                title = "Sync Now",
                                subtitle = "Push local changes and pull latest cloud updates",
                                icon = Icons.Default.Sync,
                                onClick = onSyncNow
                            )
                        }
                    }
                }
            }

            if (monitors.isNotEmpty()) {
                Spacer(modifier = Modifier.height(24.dp))
                Text(
                    text = "SCHEDULED LINK MONITORS",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                Card {
                    Column {
                        monitors.forEachIndexed { index, monitor ->
                            if (index > 0) HorizontalDivider()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = monitor.domain,
                                        style = MaterialTheme.typography.bodyLarge
                                    )
                                    Text(
                                        text = "${monitor.frequency.name} • Status: ${monitor.lastStatus.name}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.secondary
                                    )
                                }
                                IconButton(onClick = { onDeleteMonitor(monitor.id) }) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = "Remove Monitor"
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsActionRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(imageVector = icon, contentDescription = null)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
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
