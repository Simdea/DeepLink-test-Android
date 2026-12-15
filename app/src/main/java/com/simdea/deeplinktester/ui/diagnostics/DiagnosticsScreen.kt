package com.simdea.deeplinktester.ui.diagnostics

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.simdea.deeplinktester.core.diagnostics.AasaValidationResult
import com.simdea.deeplinktester.core.diagnostics.AssetLinksValidationResult
import com.simdea.deeplinktester.core.diagnostics.CheckStatus
import com.simdea.deeplinktester.core.diagnostics.DecodedAttribution
import com.simdea.deeplinktester.core.diagnostics.HopHintType
import com.simdea.deeplinktester.core.diagnostics.RedirectHop
import com.simdea.deeplinktester.core.diagnostics.RedirectTraceResult
import com.simdea.deeplinktester.core.diagnostics.UserAgentPreset
import com.simdea.deeplinktester.core.diagnostics.ValidationCheck
import com.simdea.deeplinktester.ui.ai.AiCloudDisclosureDialog
import com.simdea.deeplinktester.ui.ai.AiDiagnosisCard
import com.simdea.deeplinktester.ui.theme.Green
import com.simdea.deeplinktester.ui.theme.Red

private val Amber = Color(0xFFFFA000)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsScreen(
    viewModel: DiagnosticsViewModel,
    onNavigateUp: () -> Unit = {},
    onOpenInTester: (String) -> Unit = {},
    onExplainWithAi: ((diagnosticSummary: String) -> Unit)? = null,
    onConfigureByok: () -> Unit = {},
    onUpgradePro: () -> Unit = {},
    onSnippetCopied: () -> Unit = {},
    onMonitorDaily: ((domain: String, testUrl: String, expectedPackage: String?, expectedSha256: String?) -> Unit)? = null
) {
    val uiState by viewModel.uiState.collectAsState()

    val triggerExplainWithAi: (String) -> Unit = { summary ->
        viewModel.explainWithAi(summary)
        onExplainWithAi?.invoke(summary)
    }

    if (uiState.showCloudDisclosureDialog) {
        AiCloudDisclosureDialog(
            onConfirm = viewModel::acceptCloudDisclosureAndRetry,
            onDismiss = viewModel::dismissCloudDisclosure
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Link Diagnostics") },
                navigationIcon = {
                    IconButton(onClick = onNavigateUp) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                }
            )
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            DiagnosticsHeader(
                uiState = uiState,
                onUrlChanged = viewModel::onUrlChanged,
                onUserAgentSelected = viewModel::onUserAgentSelected,
                onInspectClick = viewModel::inspectAll
            )

            PrimaryTabRow(selectedTabIndex = uiState.selectedTab.ordinal) {
                DiagnosticsTab.entries.forEach { tab ->
                    Tab(
                        selected = uiState.selectedTab == tab,
                        onClick = { viewModel.onTabSelected(tab) },
                        text = {
                            Text(
                                text = tab.title,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }

            uiState.errorMessage?.let { errorMsg ->
                Surface(
                    color = Red.copy(alpha = 0.12f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = errorMsg,
                        color = Red,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            uiState.launchError?.let { launchErr ->
                Surface(
                    color = Amber.copy(alpha = 0.14f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Launch Failure: $launchErr",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                        ExplainWithAiButton(
                            onClick = { triggerExplainWithAi("Launch error: $launchErr") }
                        )
                    }
                }
            }

            val aiCardSlot: @Composable () -> Unit = {
                AiDiagnosisCard(
                    explanation = uiState.aiExplanation,
                    isLoading = uiState.isExplainingWithAi,
                    error = uiState.aiError,
                    onRetry = viewModel::retryExplainWithAi,
                    onConfigureByok = onConfigureByok,
                    onUpgradePro = onUpgradePro,
                    onAcceptCloudConsent = viewModel::acceptCloudDisclosureAndRetry,
                    onSnippetCopied = onSnippetCopied
                )
            }

            when (uiState.selectedTab) {
                DiagnosticsTab.REDIRECTS -> RedirectsTabContent(
                    traceResult = uiState.traceResult,
                    isTracing = uiState.isTracing,
                    hasAiCard = uiState.isExplainingWithAi || uiState.aiExplanation != null || uiState.aiError != null,
                    aiCardContent = aiCardSlot,
                    onOpenInTester = onOpenInTester,
                    onExplainWithAi = triggerExplainWithAi
                )
                DiagnosticsTab.ATTRIBUTION -> AttributionTabContent(
                    attribution = uiState.attribution,
                    hasAiCard = uiState.isExplainingWithAi || uiState.aiExplanation != null || uiState.aiError != null,
                    aiCardContent = aiCardSlot,
                    onOpenInTester = onOpenInTester,
                    onExplainWithAi = triggerExplainWithAi
                )
                DiagnosticsTab.APP_LINKS_AASA -> AppLinksAasaTabContent(
                    uiState = uiState,
                    hasAiCard = uiState.isExplainingWithAi || uiState.aiExplanation != null || uiState.aiError != null,
                    aiCardContent = aiCardSlot,
                    onExpectedPackageChanged = viewModel::onExpectedPackageNameChanged,
                    onExpectedShaChanged = viewModel::onExpectedSha256Changed,
                    onExpectedBundleChanged = viewModel::onExpectedBundleIdChanged,
                    onValidateClick = viewModel::validateDomainOnly,
                    onToggleRawAssetLinks = viewModel::toggleRawAssetLinksJson,
                    onToggleRawAasa = viewModel::toggleRawAasaJson,
                    onExplainWithAi = triggerExplainWithAi,
                    onMonitorDaily = onMonitorDaily
                )
            }
        }
    }
}

@Composable
private fun DiagnosticsHeader(
    uiState: DiagnosticsUiState,
    onUrlChanged: (String) -> Unit,
    onUserAgentSelected: (UserAgentPreset) -> Unit,
    onInspectClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = uiState.urlInput,
                onValueChange = onUrlChanged,
                label = { Text("URL or domain") },
                placeholder = { Text("https://example.com/product/42?utm_source=...") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = onInspectClick,
                enabled = !uiState.isBusy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier.height(56.dp)
            ) {
                if (uiState.isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                } else {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(4.dp))
                    Text("Inspect")
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            UserAgentPreset.entries.forEach { preset ->
                FilterChip(
                    selected = uiState.selectedUserAgent == preset,
                    onClick = { onUserAgentSelected(preset) },
                    label = { Text(preset.label) }
                )
            }
        }
    }
}

@Composable
private fun RedirectsTabContent(
    traceResult: RedirectTraceResult?,
    isTracing: Boolean,
    hasAiCard: Boolean,
    aiCardContent: @Composable () -> Unit,
    onOpenInTester: (String) -> Unit,
    onExplainWithAi: (String) -> Unit
) {
    if (isTracing && traceResult == null && !hasAiCard) {
        CenteredProgress("Tracing redirect chain...")
        return
    }
    if (traceResult == null && !hasAiCard) {
        EmptyStateCard("Tap Inspect to trace HTTP hops, meta-refresh/JS redirects, and custom-scheme handoffs.")
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (hasAiCard) {
            item(key = "ai_diagnosis_card") {
                aiCardContent()
            }
        }
        if (traceResult != null) {
            item {
                TraceSummaryCard(
                    traceResult = traceResult,
                    onOpenInTester = onOpenInTester,
                    onExplainWithAi = onExplainWithAi
                )
            }
            items(traceResult.hops, key = { "${it.hopIndex}:${it.url}" }) { hop ->
                RedirectHopCard(hop = hop, onOpenInTester = onOpenInTester)
            }
        } else if (isTracing) {
            item { CenteredProgress("Tracing redirect chain...") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TraceSummaryCard(
    traceResult: RedirectTraceResult,
    onOpenInTester: (String) -> Unit,
    onExplainWithAi: (String) -> Unit
) {
    val hasWarningOrError = traceResult.loopDetected ||
        traceResult.hasHttpsDowngrade ||
        traceResult.maxHopsReached ||
        traceResult.hops.any { it.hintType == HopHintType.ERROR }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${traceResult.totalHops} hop(s) • ${traceResult.totalLatencyMs} ms",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                StatusPill(
                    label = if (hasWarningOrError) "Issues Detected" else "Clean Chain",
                    color = if (hasWarningOrError) Amber else Green
                )
            }

            Text(
                text = "Final URL: ${traceResult.finalUrl}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (traceResult.loopDetected) {
                    StatusPill("Redirect Loop", Red)
                }
                if (traceResult.hasHttpsDowngrade) {
                    StatusPill("HTTPS -> HTTP Downgrade", Red)
                }
                if (traceResult.maxHopsReached) {
                    StatusPill("Max Hops Reached", Amber)
                }
                traceResult.customSchemeHandoff?.let { handoff ->
                    AssistChip(
                        onClick = { onOpenInTester(handoff) },
                        label = { Text("Open Handoff in Tester") },
                        leadingIcon = {
                            Icon(
                                Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    )
                }
            }

            ExplainWithAiButton(
                onClick = {
                    onExplainWithAi(
                        "Redirect trace for ${traceResult.initialUrl}: " +
                            "hops=${traceResult.totalHops}, loop=${traceResult.loopDetected}, " +
                            "httpsDowngrade=${traceResult.hasHttpsDowngrade}, final=${traceResult.finalUrl}"
                    )
                }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RedirectHopCard(
    hop: RedirectHop,
    onOpenInTester: (String) -> Unit
) {
    val badgeColor = when (hop.hintType) {
        HopHintType.ERROR, HopHintType.LOOP_DETECTED -> Red
        HopHintType.HTML_META_REFRESH, HopHintType.JS_REDIRECT, HopHintType.MAX_HOPS_REACHED -> Amber
        HopHintType.CUSTOM_SCHEME_HANDOFF, HopHintType.TERMINAL -> Green
        HopHintType.HTTP_REDIRECT -> MaterialTheme.colorScheme.primary
    }
    val badgeText = when (hop.hintType) {
        HopHintType.HTTP_REDIRECT -> hop.statusCode?.toString() ?: "3XX"
        HopHintType.HTML_META_REFRESH -> "META"
        HopHintType.JS_REDIRECT -> "JS"
        HopHintType.CUSTOM_SCHEME_HANDOFF -> hop.statusCode?.let { "$it -> APP" } ?: "APP"
        HopHintType.TERMINAL -> hop.statusCode?.toString() ?: "200"
        HopHintType.LOOP_DETECTED -> "LOOP"
        HopHintType.MAX_HOPS_REACHED -> "MAX"
        HopHintType.ERROR -> "ERR"
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "#${hop.hopIndex + 1}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    StatusPill(label = badgeText, color = badgeColor)
                    if (hop.httpsDowngrade) {
                        StatusPill(label = "HTTP Downgrade", color = Red)
                    }
                }
                Text(
                    text = "${hop.latencyMs} ms",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary
                )
            }

            Text(
                text = hop.url,
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace
            )

            hop.location?.let { loc ->
                Text(
                    text = "Location -> $loc",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary
                )
            }

            hop.error?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = Red
                )
            }

            if (hop.addedParams.isNotEmpty() || hop.droppedParams.isNotEmpty() || hop.changedParams.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    hop.addedParams.forEach { key -> StatusPill("+$key", Green) }
                    hop.droppedParams.forEach { key -> StatusPill("-$key", Red) }
                    hop.changedParams.forEach { key -> StatusPill("~$key", Amber) }
                }
            }

            if (hop.hintType == HopHintType.CUSTOM_SCHEME_HANDOFF && hop.statusCode == null) {
                TextButton(
                    onClick = { onOpenInTester(hop.url) },
                    contentPadding = PaddingValues(0.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Open in Tester")
                }
            }
        }
    }
}

@Composable
private fun AttributionTabContent(
    attribution: DecodedAttribution?,
    hasAiCard: Boolean,
    aiCardContent: @Composable () -> Unit,
    onOpenInTester: (String) -> Unit,
    onExplainWithAi: (String) -> Unit
) {
    if (attribution == null && !hasAiCard) {
        EmptyStateCard("Enter any URL (UTM, Branch, AppsFlyer OneLink, Adjust, or wrapper link) to decode its attribution parameters.")
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (hasAiCard) {
            item(key = "ai_diagnosis_card") {
                aiCardContent()
            }
        }
        if (attribution == null) return@LazyColumn

        val candidates = attribution.extractDeepLinkCandidates()

        if (attribution.doubleEncodedFlags.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Amber.copy(alpha = 0.14f))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = Amber)
                            Text(
                                text = "Double-Encoded Parameters Detected",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = "Flags: ${attribution.doubleEncodedFlags.joinToString(", ")}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        ExplainWithAiButton(
                            onClick = {
                                onExplainWithAi(
                                    "Double-encoded query parameters on ${attribution.url}: ${attribution.doubleEncodedFlags.joinToString()}"
                                )
                            }
                        )
                    }
                }
            }
        }

        if (candidates.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Inner Deep Link Targets",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        candidates.forEach { (key, uriValue) ->
                            OutlinedButton(
                                onClick = { onOpenInTester(uriValue) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Filled.OpenInNew,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Open inner $key in Tester",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        if (attribution.utm.isNotEmpty()) {
            item { AttributionMapCard("Standard UTM", attribution.utm) }
        }
        if (attribution.branch.isNotEmpty()) {
            item { AttributionMapCard("Branch.io", attribution.branch) }
        }
        if (attribution.appsflyer.isNotEmpty()) {
            item { AttributionMapCard("AppsFlyer / OneLink", attribution.appsflyer) }
        }
        if (attribution.adjust.isNotEmpty()) {
            item { AttributionMapCard("Adjust", attribution.adjust) }
        }
        if (attribution.otherParams.isNotEmpty()) {
            item { AttributionMapCard("Other Query Parameters", attribution.otherParams) }
        }

        if (!attribution.hasAnyAttribution && attribution.otherParams.isEmpty()) {
            item {
                EmptyStateCard("No UTM, Branch, AppsFlyer, Adjust, or query parameters found on this URL.")
            }
        }

        items(attribution.nestedUrls) { nested ->
            NestedAttributionCard(nested = nested, depth = 1)
        }
    }
}

@Composable
private fun AttributionMapCard(title: String, values: Map<String, String>) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            HorizontalDivider()
            values.forEach { (k, v) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = k,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(0.4f)
                    )
                    Text(
                        text = v,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.weight(0.6f)
                    )
                }
            }
        }
    }
}

@Composable
private fun NestedAttributionCard(nested: DecodedAttribution, depth: Int) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = (depth * 8).dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "Nested URL (${nested.sourceParam ?: "param"})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = nested.url,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.secondary
            )
            val combined = nested.utm + nested.branch + nested.appsflyer + nested.adjust + nested.otherParams
            combined.forEach { (k, v) ->
                Text(
                    text = "$k = $v",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace
                )
            }
            nested.nestedUrls.forEach { child ->
                NestedAttributionCard(nested = child, depth = depth + 1)
            }
        }
    }
}

@Composable
private fun AppLinksAasaTabContent(
    uiState: DiagnosticsUiState,
    hasAiCard: Boolean,
    aiCardContent: @Composable () -> Unit,
    onExpectedPackageChanged: (String) -> Unit,
    onExpectedShaChanged: (String) -> Unit,
    onExpectedBundleChanged: (String) -> Unit,
    onValidateClick: () -> Unit,
    onToggleRawAssetLinks: () -> Unit,
    onToggleRawAasa: () -> Unit,
    onExplainWithAi: (String) -> Unit,
    onMonitorDaily: ((domain: String, testUrl: String, expectedPackage: String?, expectedSha256: String?) -> Unit)? = null
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (hasAiCard) {
            item(key = "ai_diagnosis_card") {
                aiCardContent()
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Optional App Verification Targets",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    OutlinedTextField(
                        value = uiState.expectedPackageName,
                        onValueChange = onExpectedPackageChanged,
                        label = { Text("Expected Android packageName") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = uiState.expectedSha256,
                        onValueChange = onExpectedShaChanged,
                        label = { Text("Expected SHA-256 fingerprint") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = uiState.expectedBundleId,
                        onValueChange = onExpectedBundleChanged,
                        label = { Text("Expected iOS bundle ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = onValidateClick,
                        enabled = !uiState.isValidatingDomain,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (uiState.isValidatingDomain) "Validating..." else "Re-validate AssetLinks & AASA"
                        )
                    }
                    if (onMonitorDaily != null) {
                        OutlinedButton(
                            onClick = {
                                val raw = uiState.urlInput.trim()
                                val testUrl = if (raw.contains("://")) raw else "https://$raw"
                                onMonitorDaily(
                                    raw,
                                    testUrl,
                                    uiState.expectedPackageName.takeIf { it.isNotBlank() },
                                    uiState.expectedSha256.takeIf { it.isNotBlank() }
                                )
                            },
                            enabled = uiState.urlInput.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = Icons.Default.NotificationsActive,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Monitor Daily (Pro)")
                        }
                    }
                }
            }
        }

        if (uiState.assetLinksResult == null && uiState.aasaResult == null) {
            item {
                EmptyStateCard("Tap Inspect to validate /.well-known/assetlinks.json and Apple AASA.")
            }
        }

        uiState.assetLinksResult?.let { result ->
            item {
                AssetLinksResultCard(
                    result = result,
                    showRawJson = uiState.showRawAssetLinksJson,
                    onToggleRawJson = onToggleRawAssetLinks,
                    onExplainWithAi = onExplainWithAi
                )
            }
        }

        uiState.aasaResult?.let { result ->
            item {
                AasaResultCard(
                    result = result,
                    showRawJson = uiState.showRawAasaJson,
                    onToggleRawJson = onToggleRawAasa,
                    onExplainWithAi = onExplainWithAi
                )
            }
        }
    }
}

@Composable
private fun AssetLinksResultCard(
    result: AssetLinksValidationResult,
    showRawJson: Boolean,
    onToggleRawJson: () -> Unit,
    onExplainWithAi: (String) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Android assetlinks.json",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                StatusPill(result.status.name, statusColor(result.status))
            }
            Text(
                text = result.url,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary
            )

            result.checks.forEach { check ->
                ValidationCheckRow(check)
            }

            if (result.targets.isNotEmpty()) {
                HorizontalDivider()
                Text(
                    text = "Declared Android Targets",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                result.targets.forEach { target ->
                    Text(
                        text = "Package: ${target.packageName ?: "<missing>"}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                    target.sha256CertFingerprints.forEach { fp ->
                        Text(
                            text = "SHA-256: $fp",
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }

            if (result.status != CheckStatus.PASS) {
                ExplainWithAiButton(
                    onClick = {
                        val issues = result.checks
                            .filter { it.status != CheckStatus.PASS }
                            .joinToString("; ") { "${it.label}: ${it.details}" }
                        onExplainWithAi("assetlinks.json (${result.url}) issues: $issues")
                    }
                )
            }

            RawJsonSection(
                rawJson = result.rawJson,
                expanded = showRawJson,
                onToggle = onToggleRawJson
            )
        }
    }
}

@Composable
private fun AasaResultCard(
    result: AasaValidationResult,
    showRawJson: Boolean,
    onToggleRawJson: () -> Unit,
    onExplainWithAi: (String) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "iOS Universal Links (AASA)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                StatusPill(result.status.name, statusColor(result.status))
            }
            Text(
                text = result.url,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary
            )

            result.checks.forEach { check ->
                ValidationCheckRow(check)
            }

            if (result.apps.isNotEmpty()) {
                HorizontalDivider()
                Text(
                    text = "Declared iOS Apps",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                result.apps.forEach { app ->
                    Text(
                        text = "appIDs: ${app.appIDs.joinToString(", ").ifEmpty { "<none>" }}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                    app.matchesTestedUrl?.let { matches ->
                        StatusPill(
                            label = if (matches) "Matches Universal Link Rule" else "Excluded / No Matching Rule",
                            color = if (matches) Green else Amber
                        )
                    }
                }
            }

            if (result.status != CheckStatus.PASS) {
                ExplainWithAiButton(
                    onClick = {
                        val issues = result.checks
                            .filter { it.status != CheckStatus.PASS }
                            .joinToString("; ") { "${it.label}: ${it.details}" }
                        onExplainWithAi("AASA (${result.url}) issues: $issues")
                    }
                )
            }

            RawJsonSection(
                rawJson = result.rawJson,
                expanded = showRawJson,
                onToggle = onToggleRawJson
            )
        }
    }
}

@Composable
private fun ValidationCheckRow(check: ValidationCheck) {
    val color = statusColor(check.status)
    val icon = when (check.status) {
        CheckStatus.PASS -> Icons.Default.CheckCircle
        CheckStatus.WARN -> Icons.Default.Warning
        CheckStatus.FAIL -> Icons.Default.Error
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = icon,
            contentDescription = check.status.name,
            tint = color,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(18.dp)
        )
        Column {
            Text(
                text = check.label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = check.details,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary
            )
        }
    }
}

@Composable
private fun RawJsonSection(
    rawJson: String?,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    if (rawJson.isNullOrBlank()) return
    TextButton(onClick = onToggle, contentPadding = PaddingValues(0.dp)) {
        Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(if (expanded) "Hide Raw JSON" else "View Raw JSON")
    }
    AnimatedVisibility(visible = expanded) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = rawJson,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(10.dp)
            )
        }
    }
}

@Composable
private fun ExplainWithAiButton(onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth()
    ) {
        Icon(
            imageVector = Icons.Default.AutoAwesome,
            contentDescription = null,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text("Explain / Fix with AI")
    }
}

@Composable
private fun StatusPill(label: String, color: Color) {
    Surface(
        color = color.copy(alpha = 0.16f),
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text = label,
            color = color,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun EmptyStateCard(message: String) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.padding(16.dp)
        )
    }
}

@Composable
private fun CenteredProgress(label: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CircularProgressIndicator()
        Spacer(Modifier.height(12.dp))
        Text(text = label, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun statusColor(status: CheckStatus): Color = when (status) {
    CheckStatus.PASS -> Green
    CheckStatus.WARN -> Amber
    CheckStatus.FAIL -> Red
}
