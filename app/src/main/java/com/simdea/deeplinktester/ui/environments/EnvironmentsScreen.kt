package com.simdea.deeplinktester.ui.environments

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FabPosition
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.simdea.deeplinktester.data.EnvironmentEntity
import com.simdea.deeplinktester.data.EnvironmentVariableEntity
import com.simdea.deeplinktester.data.EnvironmentWithVariables
import com.simdea.deeplinktester.ui.composables.PrimaryButton
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EnvironmentsScreen(
    environments: List<EnvironmentWithVariables>,
    activeEnvironmentId: Int?,
    onSelectEnvironment: (Int?) -> Unit,
    onCreateEnvironment: (String) -> Unit,
    onRenameEnvironment: (EnvironmentEntity, String) -> Unit,
    onDuplicateEnvironment: (EnvironmentWithVariables, String) -> Unit,
    onDeleteEnvironment: (EnvironmentEntity) -> Unit,
    onUpsertVariable: (environmentId: Int, key: String, value: String, isSecret: Boolean, existingId: Int) -> Unit,
    onDeleteVariable: (EnvironmentVariableEntity) -> Unit,
    snackbarHostState: SnackbarHostState,
    onNavigateBack: (() -> Unit)? = null
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var environmentToRename by remember { mutableStateOf<EnvironmentEntity?>(null) }
    var environmentToDuplicate by remember { mutableStateOf<EnvironmentWithVariables?>(null) }
    var environmentToDelete by remember { mutableStateOf<EnvironmentEntity?>(null) }
    var variableEditorTarget by remember { mutableStateOf<Pair<Int, EnvironmentVariableEntity?>?>(null) }
    val expandedState = remember { mutableStateMapOf<Int, Boolean>() }
    val revealedSecrets = remember { mutableStateMapOf<Int, Boolean>() }
    val scope = rememberCoroutineScope()

    if (showCreateDialog) {
        EnvironmentNameDialog(
            title = "New Environment",
            confirmLabel = "Create",
            initialName = "",
            onDismiss = { showCreateDialog = false },
            onConfirm = { name ->
                onCreateEnvironment(name)
                showCreateDialog = false
                scope.launch {
                    snackbarHostState.showSnackbar("Environment '$name' created")
                }
            }
        )
    }

    environmentToRename?.let { env ->
        EnvironmentNameDialog(
            title = "Rename Environment",
            confirmLabel = "Save",
            initialName = env.name,
            onDismiss = { environmentToRename = null },
            onConfirm = { newName ->
                onRenameEnvironment(env, newName)
                environmentToRename = null
                scope.launch {
                    snackbarHostState.showSnackbar("Renamed to '$newName'")
                }
            }
        )
    }

    environmentToDuplicate?.let { source ->
        EnvironmentNameDialog(
            title = "Duplicate Environment",
            confirmLabel = "Duplicate",
            initialName = "${source.environment.name} (Copy)",
            onDismiss = { environmentToDuplicate = null },
            onConfirm = { copyName ->
                onDuplicateEnvironment(source, copyName)
                environmentToDuplicate = null
                scope.launch {
                    snackbarHostState.showSnackbar("Duplicated as '$copyName'")
                }
            }
        )
    }

    environmentToDelete?.let { env ->
        AlertDialog(
            onDismissRequest = { environmentToDelete = null },
            title = { Text("Delete Environment") },
            text = {
                Text(
                    "Delete \"${env.name}\" and all of its variables? This cannot be undone."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteEnvironment(env)
                        environmentToDelete = null
                        scope.launch {
                            snackbarHostState.showSnackbar("Environment '${env.name}' deleted")
                        }
                    }
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { environmentToDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    variableEditorTarget?.let { (envId, existingVar) ->
        VariableEditorDialog(
            existing = existingVar,
            onDismiss = { variableEditorTarget = null },
            onConfirm = { key, value, isSecret ->
                onUpsertVariable(envId, key, value, isSecret, existingVar?.id ?: 0)
                variableEditorTarget = null
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Environments") },
                navigationIcon = {
                    if (onNavigateBack != null) {
                        IconButton(onClick = onNavigateBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back"
                            )
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            PrimaryButton(
                text = "+ New Environment",
                onClick = { showCreateDialog = true }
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
            if (environments.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Layers,
                            contentDescription = "No Environments",
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                        )
                        Text(
                            text = "No environments yet",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Create Dev, Staging, or Production variables for {{host}} and {{token}} substitution.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 12.dp,
                        bottom = 88.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(
                        items = environments,
                        key = { it.environment.id }
                    ) { envWithVars ->
                        val env = envWithVars.environment
                        val isActive = env.id == activeEnvironmentId
                        val isExpanded = expandedState[env.id] ?: isActive

                        EnvironmentCard(
                            envWithVars = envWithVars,
                            isActive = isActive,
                            isExpanded = isExpanded,
                            revealedSecrets = revealedSecrets,
                            onToggleExpand = {
                                expandedState[env.id] = !isExpanded
                            },
                            onToggleActive = {
                                onSelectEnvironment(if (isActive) null else env.id)
                            },
                            onRename = { environmentToRename = env },
                            onDuplicate = { environmentToDuplicate = envWithVars },
                            onDelete = { environmentToDelete = env },
                            onAddVariable = {
                                expandedState[env.id] = true
                                variableEditorTarget = env.id to null
                            },
                            onEditVariable = { variable ->
                                variableEditorTarget = env.id to variable
                            },
                            onDeleteVariable = onDeleteVariable,
                            onToggleRevealSecret = { varId ->
                                revealedSecrets[varId] = !(revealedSecrets[varId] ?: false)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EnvironmentCard(
    envWithVars: EnvironmentWithVariables,
    isActive: Boolean,
    isExpanded: Boolean,
    revealedSecrets: Map<Int, Boolean>,
    onToggleExpand: () -> Unit,
    onToggleActive: () -> Unit,
    onRename: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    onAddVariable: () -> Unit,
    onEditVariable: (EnvironmentVariableEntity) -> Unit,
    onDeleteVariable: (EnvironmentVariableEntity) -> Unit,
    onToggleRevealSecret: (Int) -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }
    val env = envWithVars.environment

    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(
                    selected = isActive,
                    onClick = onToggleActive
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = env.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        if (isActive) {
                            AssistChip(
                                onClick = onToggleActive,
                                label = { Text("Active") },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            )
                        }
                    }
                    Text(
                        text = "${envWithVars.variables.size} variables",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }

                IconButton(onClick = onToggleExpand) {
                    Icon(
                        imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (isExpanded) "Collapse" else "Expand"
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
                            text = { Text(if (isActive) "Deactivate" else "Set Active") },
                            onClick = {
                                onToggleActive()
                                showMenu = false
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Rename") },
                            leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                            onClick = {
                                onRename()
                                showMenu = false
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Duplicate") },
                            leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                            onClick = {
                                onDuplicate()
                                showMenu = false
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete") },
                            leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null) },
                            onClick = {
                                onDelete()
                                showMenu = false
                            }
                        )
                    }
                }
            }

            AnimatedVisibility(visible = isExpanded) {
                Column(modifier = Modifier.padding(top = 12.dp)) {
                    HorizontalDivider()
                    Spacer(modifier = Modifier.height(12.dp))

                    if (envWithVars.variables.isEmpty()) {
                        Text(
                            text = "No variables defined. Add keys like host or auth_token.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            envWithVars.variables.forEach { variable ->
                                val isRevealed = revealedSecrets[variable.id] ?: false
                                VariableRow(
                                    variable = variable,
                                    isRevealed = isRevealed,
                                    onToggleReveal = { onToggleRevealSecret(variable.id) },
                                    onEdit = { onEditVariable(variable) },
                                    onDelete = { onDeleteVariable(variable) }
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    TextButton(onClick = onAddVariable) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Add Variable")
                    }
                }
            }
        }
    }
}

@Composable
private fun VariableRow(
    variable: EnvironmentVariableEntity,
    isRevealed: Boolean,
    onToggleReveal: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "{{${variable.key}}}",
                    style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                    fontWeight = FontWeight.SemiBold
                )
                if (variable.isSecret) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = "Secret variable",
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.secondary
                    )
                }
            }
            val displayValue = when {
                variable.value.isEmpty() -> "(empty)"
                variable.isSecret && !isRevealed -> "•".repeat(variable.value.length.coerceIn(6, 12))
                else -> variable.value
            }
            Text(
                text = displayValue,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.secondary
            )
        }

        if (variable.isSecret) {
            IconButton(onClick = onToggleReveal) {
                Icon(
                    imageVector = if (isRevealed) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                    contentDescription = if (isRevealed) "Hide secret" else "Reveal secret"
                )
            }
        }
        IconButton(onClick = onEdit) {
            Icon(Icons.Default.Edit, contentDescription = "Edit variable")
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Default.Delete, contentDescription = "Delete variable")
        }
    }
}

@Composable
private fun EnvironmentNameDialog(
    title: String,
    confirmLabel: String,
    initialName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Environment name") },
                placeholder = { Text("e.g. Staging") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name.trim()) },
                enabled = name.isNotBlank()
            ) {
                Text(confirmLabel)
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
fun VariableEditorDialog(
    existing: EnvironmentVariableEntity? = null,
    initialKey: String = existing?.key ?: "",
    onDismiss: () -> Unit,
    onConfirm: (key: String, value: String, isSecret: Boolean) -> Unit
) {
    var key by remember { mutableStateOf(initialKey) }
    var value by remember { mutableStateOf(existing?.value ?: "") }
    var isSecret by remember { mutableStateOf(existing?.isSecret ?: false) }
    var revealValue by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add Variable" else "Edit Variable") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = { Text("Variable key") },
                    placeholder = { Text("host") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text("Value") },
                    placeholder = { Text("staging.example.com") },
                    visualTransformation = if (isSecret && !revealValue) {
                        PasswordVisualTransformation()
                    } else {
                        VisualTransformation.None
                    },
                    trailingIcon = if (isSecret) {
                        {
                            IconButton(onClick = { revealValue = !revealValue }) {
                                Icon(
                                    imageVector = if (revealValue) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (revealValue) "Hide value" else "Show value"
                                )
                            }
                        }
                    } else {
                        null
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Mark as secret",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            text = "Masked in previews and stripped on export",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    Switch(
                        checked = isSecret,
                        onCheckedChange = { isSecret = it }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(key.trim(), value, isSecret) },
                enabled = key.isNotBlank()
            ) {
                Text(if (existing == null) "Add" else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
