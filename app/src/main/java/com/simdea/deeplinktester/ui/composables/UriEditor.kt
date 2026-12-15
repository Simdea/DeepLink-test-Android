package com.simdea.deeplinktester.ui.composables

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ManageSearch
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DataObject
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.simdea.deeplinktester.core.template.EnvironmentVariableValue
import com.simdea.deeplinktester.core.template.TemplateResolver
import com.simdea.deeplinktester.core.validation.UriValidationResult
import com.simdea.deeplinktester.core.validation.UriValidator
import com.simdea.deeplinktester.ui.environments.VariableEditorDialog
import com.simdea.deeplinktester.ui.tester.Parameter
import com.simdea.deeplinktester.ui.theme.Green

private val AmberWarning = Color(0xFFFFA000)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UriEditor(
    initialUri: String,
    onUriChanged: (String) -> Unit,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
    showButton: Boolean = false,
    onInspect: (() -> Unit)? = null,
    activeVariables: Map<String, EnvironmentVariableValue> = emptyMap(),
    activeEnvironmentName: String? = null,
    onManageEnvironments: (() -> Unit)? = null,
    onDefineVariable: ((key: String, value: String, isSecret: Boolean) -> Unit)? = null
) {
    var uriField by remember { mutableStateOf(TextFieldValue(initialUri)) }
    val parameters = remember { mutableStateListOf<Parameter>() }
    var isError by remember { mutableStateOf(false) }
    var validationReason by remember { mutableStateOf<String?>(null) }
    var parametersVisible by remember { mutableStateOf(false) }
    var showVariableMenu by remember { mutableStateOf(false) }
    var revealPreviewSecrets by remember { mutableStateOf(false) }
    var defineMissingKeyTarget by remember { mutableStateOf<String?>(null) }

    fun syncValidation(uri: String) {
        if (uri.isBlank()) {
            isError = false
            validationReason = null
            return
        }
        when (val result = UriValidator.validate(uri, allowTemplates = true)) {
            is UriValidationResult.Valid -> {
                isError = false
                validationReason = null
            }
            is UriValidationResult.Invalid -> {
                isError = true
                validationReason = result.reason
            }
        }
    }

    fun syncParametersFromUri(rawUri: String) {
        parameters.clear()
        parameters.addAll(parseRawQueryParameters(rawUri))
    }

    fun rebuildUriFromParameters() {
        val updated = replaceRawQueryParameters(uriField.text, parameters)
        uriField = TextFieldValue(
            text = updated,
            selection = TextRange(updated.length)
        )
        syncValidation(updated)
        onUriChanged(updated)
    }

    fun insertVariableToken(key: String) {
        val token = "{{$key}}"
        val currentText = uriField.text
        val selStart = uriField.selection.start.coerceIn(0, currentText.length)
        val selEnd = uriField.selection.end.coerceIn(0, currentText.length)
        val startIdx = minOf(selStart, selEnd)
        val endIdx = maxOf(selStart, selEnd)
        val before = currentText.substring(0, startIdx)
        val after = currentText.substring(endIdx)
        val replaceStart = if (before.endsWith("{{")) startIdx - 2 else startIdx
        val nextText = currentText.substring(0, replaceStart) + token + after
        val nextCursor = replaceStart + token.length

        uriField = TextFieldValue(
            text = nextText,
            selection = TextRange(nextCursor)
        )
        syncParametersFromUri(nextText)
        syncValidation(nextText)
        onUriChanged(nextText)
    }

    LaunchedEffect(initialUri) {
        if (initialUri != uriField.text) {
            uriField = TextFieldValue(
                text = initialUri,
                selection = TextRange(initialUri.length)
            )
            syncParametersFromUri(initialUri)
            if (parameters.isNotEmpty()) {
                parametersVisible = true
            }
            syncValidation(initialUri)
        }
    }

    defineMissingKeyTarget?.let { missingKey ->
        VariableEditorDialog(
            existing = null,
            initialKey = missingKey,
            onDismiss = { defineMissingKeyTarget = null },
            onConfirm = { key, value, isSecret ->
                onDefineVariable?.invoke(key, value, isSecret)
                defineMissingKeyTarget = null
            }
        )
    }

    val currentUri = uriField.text
    val hasTokens = remember(currentUri) { TemplateResolver.hasTokens(currentUri) }
    val resolvedPreview = remember(currentUri, activeVariables, revealPreviewSecrets, hasTokens) {
        if (hasTokens) {
            TemplateResolver.resolve(
                template = currentUri,
                variables = activeVariables,
                maskSecrets = !revealPreviewSecrets
            )
        } else {
            null
        }
    }

    Column(modifier = modifier) {
        OutlinedTextField(
            value = uriField,
            onValueChange = { newValue ->
                uriField = newValue
                syncParametersFromUri(newValue.text)
                syncValidation(newValue.text)
                onUriChanged(newValue.text)

                val cursor = newValue.selection.start.coerceIn(0, newValue.text.length)
                if (newValue.text.substring(0, cursor).endsWith("{{")) {
                    showVariableMenu = true
                }
            },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("URI") },
            placeholder = { Text("https://{{host}}/path or app://example.com/path") },
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box {
                        IconButton(onClick = { showVariableMenu = true }) {
                            Icon(Icons.Default.DataObject, contentDescription = "Insert Variable")
                        }
                        DropdownMenu(
                            expanded = showVariableMenu,
                            onDismissRequest = { showVariableMenu = false }
                        ) {
                            if (activeVariables.isNotEmpty()) {
                                activeVariables.forEach { (key, variable) ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(
                                                    text = "{{$key}}",
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                val previewVal = when {
                                                    variable.value.isEmpty() -> "(empty)"
                                                    variable.isSecret -> "••••••"
                                                    else -> variable.value
                                                }
                                                Text(
                                                    text = previewVal,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.secondary
                                                )
                                            }
                                        },
                                        onClick = {
                                            showVariableMenu = false
                                            insertVariableToken(key)
                                        }
                                    )
                                }
                                HorizontalDivider()
                            }
                            DropdownMenuItem(
                                text = { Text("{{${TemplateResolver.TOKEN_TIMESTAMP}}} (Unix seconds)") },
                                onClick = {
                                    showVariableMenu = false
                                    insertVariableToken(TemplateResolver.TOKEN_TIMESTAMP)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("{{${TemplateResolver.TOKEN_UUID}}} (Random UUID)") },
                                onClick = {
                                    showVariableMenu = false
                                    insertVariableToken(TemplateResolver.TOKEN_UUID)
                                }
                            )
                            if (onManageEnvironments != null) {
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text("Manage Environments") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Layers,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    },
                                    onClick = {
                                        showVariableMenu = false
                                        onManageEnvironments()
                                    }
                                )
                            }
                        }
                    }
                    IconButton(
                        onClick = { parametersVisible = !parametersVisible },
                        enabled = !isError && currentUri.isNotBlank()
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit Parameters")
                    }
                }
            },
            isError = isError,
            singleLine = true
        )

        if (!isError && currentUri.isNotBlank()) {
            Text(
                text = "Valid syntax",
                color = MaterialTheme.colorScheme.tertiary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.align(Alignment.Start)
            )
        } else if (isError) {
            Text(
                text = validationReason ?: "Invalid URI syntax",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.align(Alignment.Start)
            )
        }

        if (resolvedPreview != null) {
            Spacer(modifier = Modifier.height(8.dp))
            val hasMissing = resolvedPreview.missingKeys.isNotEmpty()
            val containerColor = if (hasMissing) {
                AmberWarning.copy(alpha = 0.14f)
            } else {
                Green.copy(alpha = 0.12f)
            }
            Surface(
                color = containerColor,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (activeEnvironmentName != null) {
                                "Resolved Preview ($activeEnvironmentName)"
                            } else {
                                "Resolved Preview"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (hasMissing) AmberWarning else Green
                        )
                        if (resolvedPreview.containsSecrets) {
                            IconButton(
                                onClick = { revealPreviewSecrets = !revealPreviewSecrets },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    imageVector = if (revealPreviewSecrets) {
                                        Icons.Default.VisibilityOff
                                    } else {
                                        Icons.Default.Visibility
                                    },
                                    contentDescription = if (revealPreviewSecrets) "Mask secrets" else "Reveal secrets",
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }

                    Text(
                        text = resolvedPreview.resolved,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                    )

                    if (hasMissing) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            AssistChip(
                                onClick = {
                                    val firstMissing = resolvedPreview.missingKeys.first()
                                    if (activeEnvironmentName != null && onDefineVariable != null) {
                                        defineMissingKeyTarget = firstMissing
                                    } else {
                                        onManageEnvironments?.invoke()
                                    }
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Warning,
                                        contentDescription = null,
                                        tint = AmberWarning,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                label = {
                                    val missingText = resolvedPreview.missingKeys.joinToString(", ")
                                    val actionSuffix = if (activeEnvironmentName != null && onDefineVariable != null) {
                                        " • Define in $activeEnvironmentName"
                                    } else if (onManageEnvironments != null) {
                                        " • Set up Env"
                                    } else {
                                        ""
                                    }
                                    Text("Missing: $missingText$actionSuffix")
                                }
                            )
                        }
                    }
                }
            }
        }

        if (showButton) {
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PrimaryButton(
                    text = "Launch Deeplink",
                    onClick = onClick,
                    modifier = Modifier.weight(1f)
                )
                if (onInspect != null) {
                    OutlinedButton(
                        onClick = onInspect,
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
                }
            }
        }

        AnimatedVisibility(visible = parametersVisible) {
            Column {
                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "URI Parameters",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Row {
                        TextButton(onClick = { showVariableMenu = true }) {
                            Text("{ } Variable")
                        }
                        IconButton(
                            onClick = {
                                parameters.add(Parameter("", ""))
                                rebuildUriFromParameters()
                            }
                        ) {
                            Icon(Icons.Default.Add, contentDescription = "Add Parameter")
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                LazyColumn(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(parameters) { index, param ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = param.key,
                                onValueChange = {
                                    parameters[index] = param.copy(key = it)
                                    rebuildUriFromParameters()
                                },
                                label = { Text("Key") },
                                modifier = Modifier.weight(1f),
                                singleLine = true
                            )
                            OutlinedTextField(
                                value = param.value,
                                onValueChange = {
                                    parameters[index] = param.copy(value = it)
                                    rebuildUriFromParameters()
                                },
                                label = { Text("Value") },
                                modifier = Modifier.weight(1f),
                                singleLine = true
                            )
                            IconButton(
                                onClick = {
                                    parameters.removeAt(index)
                                    rebuildUriFromParameters()
                                }
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete Parameter", tint = Color.Red)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun parseRawQueryParameters(rawUri: String): List<Parameter> {
    val qIndex = rawUri.indexOf('?')
    if (qIndex < 0 || qIndex >= rawUri.length - 1) return emptyList()
    val afterQ = rawUri.substring(qIndex + 1)
    val hashIndex = afterQ.indexOf('#')
    val query = if (hashIndex >= 0) afterQ.substring(0, hashIndex) else afterQ
    if (query.isEmpty()) return emptyList()

    return query.split('&')
        .filter { it.isNotEmpty() }
        .map { pair ->
            val eq = pair.indexOf('=')
            if (eq < 0) {
                Parameter(pair, "")
            } else {
                Parameter(pair.substring(0, eq), pair.substring(eq + 1))
            }
        }
}

private fun replaceRawQueryParameters(rawUri: String, params: List<Parameter>): String {
    val hashIndex = rawUri.indexOf('#')
    val fragment = if (hashIndex >= 0) rawUri.substring(hashIndex) else ""
    val withoutFragment = if (hashIndex >= 0) rawUri.substring(0, hashIndex) else rawUri
    val qIndex = withoutFragment.indexOf('?')
    val base = if (qIndex >= 0) withoutFragment.substring(0, qIndex) else withoutFragment

    val nonBlank = params.filter { it.key.isNotBlank() || it.value.isNotBlank() }
    if (nonBlank.isEmpty()) {
        return base + fragment
    }
    val queryString = nonBlank.joinToString("&") { p ->
        if (p.value.isEmpty() && p.key.isNotBlank()) "${p.key}=" else "${p.key}=${p.value}"
    }
    return "$base?$queryString$fragment"
}
