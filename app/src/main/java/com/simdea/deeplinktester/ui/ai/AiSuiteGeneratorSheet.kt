package com.simdea.deeplinktester.ui.ai

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simdea.deeplinktester.core.ai.GeneratedTestCase
import com.simdea.deeplinktester.core.ai.GeneratedTestSuite
import com.simdea.deeplinktester.core.ai.TestCaseCategory
import com.simdea.deeplinktester.core.ai.TestSuiteGenerationInput
import com.simdea.deeplinktester.core.ai.TestSuiteInputMode
import com.simdea.deeplinktester.data.Collection
import com.simdea.deeplinktester.ui.theme.Red

/**
 * Bottom sheet for generating runnable deep-link test collections from an AndroidManifest
 * `<intent-filter>` XML snippet, a URL pattern, or a plain-English prompt.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AiSuiteGeneratorSheet(
    generatedSuite: GeneratedTestSuite?,
    isGenerating: Boolean,
    error: Throwable?,
    onDismiss: () -> Unit,
    onGenerate: (TestSuiteGenerationInput) -> Unit,
    onSaveToCollection: (collectionName: String, selectedCases: List<GeneratedTestCase>) -> Unit,
    onConfigureByok: () -> Unit = {},
    onUpgradePro: () -> Unit = {},
    onAcceptCloudConsent: () -> Unit = {},
    existingCollections: List<Collection> = emptyList()
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedMode by rememberSaveable { mutableStateOf(TestSuiteInputMode.PROMPT) }
    var contentInput by rememberSaveable { mutableStateOf("") }
    var targetPackageInput by rememberSaveable { mutableStateOf("") }
    var includeEdgeCases by rememberSaveable { mutableStateOf(true) }
    var includeSecurityFuzz by rememberSaveable { mutableStateOf(true) }
    var includeAttribution by rememberSaveable { mutableStateOf(true) }

    var editableCollectionName by rememberSaveable(generatedSuite) {
        mutableStateOf(generatedSuite?.suggestedCollectionName ?: "AI Generated Suite")
    }
    val checkedMap = remember(generatedSuite) {
        mutableStateMapOf<Int, Boolean>().apply {
            generatedSuite?.cases?.forEachIndexed { idx, testCase ->
                put(idx, testCase.isValidUri)
            }
        }
    }

    LaunchedEffect(generatedSuite) {
        if (generatedSuite != null) {
            editableCollectionName = generatedSuite.suggestedCollectionName
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Generate Test Suite with AI",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                AiProviderTierBadge(tier = generatedSuite?.providerTier)
            }

            Spacer(modifier = Modifier.height(12.dp))

            PrimaryTabRow(selectedTabIndex = selectedMode.ordinal) {
                val tabs = listOf(
                    TestSuiteInputMode.INTENT_FILTER_XML to "<intent-filter>",
                    TestSuiteInputMode.URL_PATTERN to "URL Pattern",
                    TestSuiteInputMode.PROMPT to "Prompt"
                )
                tabs.forEach { (mode, label) ->
                    Tab(
                        selected = selectedMode == mode,
                        onClick = { selectedMode = mode },
                        text = {
                            Text(
                                text = label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            val placeholderText = when (selectedMode) {
                TestSuiteInputMode.INTENT_FILTER_XML ->
                    "<intent-filter android:autoVerify=\"true\">\n  <data android:scheme=\"https\" android:host=\"shop.example.com\" android:pathPrefix=\"/deal\" />\n</intent-filter>"
                TestSuiteInputMode.URL_PATTERN ->
                    "https://shop.example.com/products/{id}?coupon={code}&utm_source={source}"
                TestSuiteInputMode.PROMPT ->
                    "e-commerce checkout + OAuth callback + malformed edge cases"
            }

            OutlinedTextField(
                value = contentInput,
                onValueChange = { contentInput = it },
                label = {
                    Text(
                        when (selectedMode) {
                            TestSuiteInputMode.INTENT_FILTER_XML -> "Paste <intent-filter> XML"
                            TestSuiteInputMode.URL_PATTERN -> "URL Pattern"
                            TestSuiteInputMode.PROMPT -> "Describe the flows to test"
                        }
                    )
                },
                placeholder = { Text(placeholderText) },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = targetPackageInput,
                onValueChange = { targetPackageInput = it },
                label = { Text("Target Package (optional)") },
                placeholder = { Text("com.example.app") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(10.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                FilterChip(
                    selected = includeEdgeCases,
                    onClick = { includeEdgeCases = !includeEdgeCases },
                    label = { Text("Edge Cases") }
                )
                FilterChip(
                    selected = includeSecurityFuzz,
                    onClick = { includeSecurityFuzz = !includeSecurityFuzz },
                    label = { Text("Security Fuzz") }
                )
                FilterChip(
                    selected = includeAttribution,
                    onClick = { includeAttribution = !includeAttribution },
                    label = { Text("Attribution") }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            val currentInput = TestSuiteGenerationInput(
                mode = selectedMode,
                content = contentInput.trim(),
                targetPackage = targetPackageInput.trim().takeIf { it.isNotEmpty() },
                includeEdgeCases = includeEdgeCases,
                includeSecurityFuzz = includeSecurityFuzz,
                includeAttribution = includeAttribution
            )

            Button(
                onClick = { onGenerate(currentInput) },
                enabled = !isGenerating && contentInput.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isGenerating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Generating Test Suite…")
                } else {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Generate Test Cases")
                }
            }

            if (error != null) {
                Spacer(modifier = Modifier.height(12.dp))
                AiErrorOrPromptBanner(
                    error = error,
                    onConfigureByokClick = onConfigureByok,
                    onUpgradeProClick = onUpgradePro,
                    onAcceptCloudConsent = onAcceptCloudConsent,
                    onRetryClick = {
                        if (contentInput.isNotBlank()) onGenerate(currentInput)
                    }
                )
            }

            if (generatedSuite != null) {
                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = editableCollectionName,
                    onValueChange = { editableCollectionName = it },
                    label = { Text("Collection Name (new or existing)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (existingCollections.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Or save into an existing collection:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        existingCollections.forEach { existing ->
                            FilterChip(
                                selected = editableCollectionName.trim().equals(existing.name, ignoreCase = true),
                                onClick = { editableCollectionName = existing.name },
                                label = { Text(existing.name) }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                generatedSuite.cases.forEachIndexed { idx, testCase ->
                    val isChecked = checkedMap[idx] == true
                    GeneratedTestCaseRow(
                        testCase = testCase,
                        checked = isChecked,
                        onCheckedChange = { checkedMap[idx] = it }
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }

                val selectedCases = generatedSuite.cases.filterIndexed { idx, _ ->
                    checkedMap[idx] == true
                }

                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Close")
                    }
                    Button(
                        onClick = {
                            onSaveToCollection(
                                editableCollectionName.trim().ifEmpty { "AI Generated Suite" },
                                selectedCases
                            )
                        },
                        enabled = selectedCases.isNotEmpty(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save (${selectedCases.size})")
                    }
                }
            }
        }
    }
}

@Composable
private fun GeneratedTestCaseRow(
    testCase: GeneratedTestCase,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val categoryColor = when (testCase.category) {
        TestCaseCategory.HAPPY_PATH -> MaterialTheme.colorScheme.primary
        TestCaseCategory.EDGE_CASE -> AiAmber
        TestCaseCategory.SECURITY_FUZZ -> Red
        TestCaseCategory.ATTRIBUTION -> MaterialTheme.colorScheme.tertiary
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.Top
        ) {
            Checkbox(
                checked = checked,
                onCheckedChange = onCheckedChange
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = testCase.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        color = categoryColor.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(5.dp)
                    ) {
                        Text(
                            text = testCase.category.name,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = testCase.uri,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                )
                if (testCase.rationale.isNotBlank()) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = testCase.rationale,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                val warningText = testCase.validationWarning
                if (!testCase.isValidUri && !warningText.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = Red,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = warningText,
                            style = MaterialTheme.typography.labelSmall,
                            color = Red
                        )
                    }
                }
            }
        }
    }
}
