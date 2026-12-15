package com.simdea.deeplinktester.ui.composables

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simdea.deeplinktester.core.adb.AdbCommandCodec
import com.simdea.deeplinktester.core.model.ExtraType
import com.simdea.deeplinktester.core.model.IntentConfig
import com.simdea.deeplinktester.core.model.IntentExtra
import com.simdea.deeplinktester.core.model.IntentFlag
import com.simdea.deeplinktester.platform.HandlerPreviewResult

private val CORE_FLAG_CHIPS = listOf(
    IntentFlag.FLAG_ACTIVITY_NEW_TASK,
    IntentFlag.FLAG_ACTIVITY_CLEAR_TOP,
    IntentFlag.FLAG_ACTIVITY_SINGLE_TOP,
    IntentFlag.FLAG_ACTIVITY_NO_HISTORY
)

fun copyAdbCommandToClipboard(
    context: Context,
    uri: String,
    config: IntentConfig,
    onFeedback: (String) -> Unit
) {
    val command = AdbCommandCodec.toAdbCommand(uri, config)
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    if (clipboard != null) {
        clipboard.setPrimaryClip(ClipData.newPlainText("ADB Command", command))
        onFeedback("Copied ADB command to clipboard")
    } else {
        onFeedback("Clipboard unavailable")
    }
}

fun readClipboardText(context: Context): String {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return ""
    val item = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)
    return item?.coerceToText(context)?.toString().orEmpty()
}

@Composable
fun ImportAdbCommandDialog(
    initialCommand: String,
    onDismiss: () -> Unit,
    onImport: (uri: String, config: IntentConfig) -> Unit,
    context: Context
) {
    var commandText by remember(initialCommand) { mutableStateOf(initialCommand) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Import ADB Command") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Paste an `adb shell am start ...` command to populate URI, action, flags, target, and extras.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedTextField(
                    value = commandText,
                    onValueChange = {
                        commandText = it
                        errorMessage = null
                    },
                    label = { Text("ADB command") },
                    placeholder = { Text("adb shell am start -a android.intent.action.VIEW -d ...") },
                    minLines = 3,
                    maxLines = 6,
                    isError = errorMessage != null,
                    modifier = Modifier.fillMaxWidth()
                )
                if (errorMessage != null) {
                    Text(
                        text = errorMessage!!,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                TextButton(
                    onClick = {
                        val pasted = readClipboardText(context)
                        if (pasted.isNotBlank()) {
                            commandText = pasted
                            errorMessage = null
                        }
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.ContentPaste,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Paste from clipboard")
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val result = AdbCommandCodec.fromAdbCommand(commandText)
                    result.onSuccess { parsed ->
                        onImport(parsed.uri, parsed.config)
                        onDismiss()
                    }.onFailure { error ->
                        errorMessage = error.message ?: "Malformed ADB command"
                    }
                }
            ) {
                Text("Import")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun IntentLabSection(
    uri: String,
    config: IntentConfig,
    onConfigChanged: (IntentConfig) -> Unit,
    onCopyAdb: () -> Unit,
    onOpenImportAdb: () -> Unit,
    onPreviewHandlers: ((String, IntentConfig) -> HandlerPreviewResult)? = null,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var customActionMode by remember { mutableStateOf(false) }
    var categoriesText by remember { mutableStateOf(config.categories.joinToString(", ")) }
    var previewResult by remember { mutableStateOf<HandlerPreviewResult?>(null) }

    LaunchedEffect(config.categories) {
        val currentParsed = categoriesText.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (currentParsed != config.categories) {
            categoriesText = config.categories.joinToString(", ")
        }
    }

    LaunchedEffect(config.action) {
        if (config.action != IntentConfig.DEFAULT_ACTION && config.action != IntentConfig.ACTION_SEND) {
            customActionMode = true
        }
    }

    val summaryText = remember(config) {
        buildList {
            add(config.action.substringAfterLast('.'))
            if (!config.targetComponent.isNullOrBlank()) {
                add(config.targetComponent!!)
            } else if (!config.targetPackage.isNullOrBlank()) {
                add(config.targetPackage!!)
            }
            if (config.extras.isNotEmpty()) {
                add("${config.extras.size} extra${if (config.extras.size == 1) "" else "s"}")
            }
            if (config.flags != listOf(IntentFlag.FLAG_ACTIVITY_NEW_TASK)) {
                add("${config.flags.size} flag${if (config.flags.size == 1) "" else "s"}")
            }
        }.joinToString(" • ")
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
        )
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onExpandedChange(!expanded) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = "Intent Lab",
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = summaryText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Collapse Intent Lab" else "Expand Intent Lab"
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HorizontalDivider()

                    // Quick ADB Bridge Actions
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onCopyAdb,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Copy ADB")
                        }
                        OutlinedButton(
                            onClick = onOpenImportAdb,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentPaste,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Paste ADB")
                        }
                    }

                    // Action Preset Chips + Field
                    Text(
                        text = "Action",
                        style = MaterialTheme.typography.labelLarge
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val isView = !customActionMode && config.action == IntentConfig.DEFAULT_ACTION
                        val isSend = !customActionMode && config.action == IntentConfig.ACTION_SEND
                        FilterChip(
                            selected = isView,
                            onClick = {
                                customActionMode = false
                                onConfigChanged(config.copy(action = IntentConfig.DEFAULT_ACTION))
                            },
                            label = { Text("ACTION_VIEW") }
                        )
                        FilterChip(
                            selected = isSend,
                            onClick = {
                                customActionMode = false
                                onConfigChanged(config.copy(action = IntentConfig.ACTION_SEND))
                            },
                            label = { Text("ACTION_SEND") }
                        )
                        FilterChip(
                            selected = customActionMode || (!isView && !isSend),
                            onClick = { customActionMode = true },
                            label = { Text("Custom") }
                        )
                    }
                    OutlinedTextField(
                        value = config.action,
                        onValueChange = { newAction ->
                            customActionMode = newAction != IntentConfig.DEFAULT_ACTION &&
                                newAction != IntentConfig.ACTION_SEND
                            onConfigChanged(config.copy(action = newAction))
                        },
                        label = { Text("Intent Action") },
                        placeholder = { Text("android.intent.action.VIEW") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Target Package & Component
                    OutlinedTextField(
                        value = config.targetPackage.orEmpty(),
                        onValueChange = { pkg ->
                            onConfigChanged(config.copy(targetPackage = pkg.ifBlank { null }))
                        },
                        label = { Text("Target Package (optional)") },
                        placeholder = { Text("com.example.app") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = config.targetComponent.orEmpty(),
                        onValueChange = { comp ->
                            onConfigChanged(config.copy(targetComponent = comp.ifBlank { null }))
                        },
                        label = { Text("Target Component (optional)") },
                        placeholder = { Text("com.example.app/.DeepLinkActivity") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = config.mimeType.orEmpty(),
                            onValueChange = { mime ->
                                onConfigChanged(config.copy(mimeType = mime.ifBlank { null }))
                            },
                            label = { Text("MIME Type") },
                            placeholder = { Text("text/plain") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = categoriesText,
                            onValueChange = { raw ->
                                categoriesText = raw
                                val parsed = raw.split(",")
                                    .map { it.trim() }
                                    .filter { it.isNotEmpty() }
                                onConfigChanged(config.copy(categories = parsed))
                            },
                            label = { Text("Categories") },
                            placeholder = { Text("BROWSABLE, DEFAULT") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Flags Multi-Select Chips
                    Text(
                        text = "Intent Flags",
                        style = MaterialTheme.typography.labelLarge
                    )
                    val displayFlags = remember(config.flags) {
                        (CORE_FLAG_CHIPS + config.flags).distinct()
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        displayFlags.forEach { flag ->
                            val selected = flag in config.flags
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    val updated = if (selected) {
                                        config.flags - flag
                                    } else {
                                        config.flags + flag
                                    }
                                    onConfigChanged(config.copy(flags = updated))
                                },
                                label = { Text(flag.label) }
                            )
                        }
                    }

                    // Typed Extras Editor (matching UriEditor style)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Typed Extras",
                            style = MaterialTheme.typography.labelLarge
                        )
                        IconButton(
                            onClick = {
                                onConfigChanged(
                                    config.copy(extras = config.extras + IntentExtra(key = "", type = ExtraType.STRING, value = ""))
                                )
                            }
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "Add Extra")
                        }
                    }

                    config.extras.forEachIndexed { index, extra ->
                        IntentExtraRow(
                            extra = extra,
                            onUpdate = { updated ->
                                val next = config.extras.toMutableList()
                                next[index] = updated
                                onConfigChanged(config.copy(extras = next))
                            },
                            onDelete = {
                                val next = config.extras.toMutableList()
                                next.removeAt(index)
                                onConfigChanged(config.copy(extras = next))
                            }
                        )
                    }

                    // Handler Preview (Play-Policy-safe)
                    if (onPreviewHandlers != null) {
                        HorizontalDivider()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Target Handler Preview",
                                style = MaterialTheme.typography.labelLarge
                            )
                            TextButton(
                                onClick = { previewResult = onPreviewHandlers(uri, config) }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Inspect Handlers")
                            }
                        }
                        previewResult?.let { result ->
                            if (result.handlers.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    result.handlers.forEach { handler ->
                                        Text(
                                            text = "• ${handler.label} (${handler.packageName}/${handler.activityName})",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                }
                            }
                            result.visibilityNote?.let { note ->
                                Text(
                                    text = note,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IntentExtraRow(
    extra: IntentExtra,
    onUpdate: (IntentExtra) -> Unit,
    onDelete: () -> Unit
) {
    var typeMenuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = extra.key,
                onValueChange = { onUpdate(extra.copy(key = it)) },
                label = { Text("Key") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Box {
                OutlinedButton(
                    onClick = { typeMenuExpanded = true }
                ) {
                    Text(extra.type.displayLabel)
                }
                DropdownMenu(
                    expanded = typeMenuExpanded,
                    onDismissRequest = { typeMenuExpanded = false }
                ) {
                    ExtraType.entries.forEach { type ->
                        DropdownMenuItem(
                            text = { Text("${type.displayLabel} (${type.adbFlag})") },
                            onClick = {
                                onUpdate(extra.copy(type = type))
                                typeMenuExpanded = false
                            }
                        )
                    }
                }
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Delete Extra",
                    tint = Color.Red
                )
            }
        }
        OutlinedTextField(
            value = extra.value,
            onValueChange = { onUpdate(extra.copy(value = it)) },
            label = { Text("Value (${extra.type.adbFlag})") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(2.dp))
    }
}
