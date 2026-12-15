package com.simdea.deeplinktester.ui.upgrade

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.simdea.deeplinktester.billing.BillingProductOffer
import com.simdea.deeplinktester.core.billing.BillingSkus
import com.simdea.deeplinktester.core.billing.EntitlementState
import com.simdea.deeplinktester.core.billing.EntitlementTier

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpgradeScreen(
    entitlementState: EntitlementState,
    offers: Map<String, BillingProductOffer>,
    onPurchaseProduct: (String) -> Unit,
    onRestorePurchases: () -> Unit,
    onManageSubscription: () -> Unit,
    onNavigateBack: () -> Unit
) {
    val supporterOffer = offers[BillingSkus.SUPPORTER_AD_FREE]
    val proMonthlyOffer = offers[BillingSkus.PRO_MONTHLY]
    val proAnnualOffer = offers[BillingSkus.PRO_ANNUAL]

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("DeepLink Tester Plans") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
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
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            CurrentPlanBanner(entitlementState = entitlementState)

            Text(
                text = "All core local testing tools (Intent Lab, Environments, QR Scanner, local App Links/AASA checks, and BYOK AI) stay free and open-source.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.secondary
            )

            PlanCard(
                title = "Free (OSS + Ads)",
                priceLabel = "$0",
                badge = if (entitlementState.tier == EntitlementTier.FREE) "Current" else null,
                features = listOf(
                    "Full Intent Lab & ADB export/import",
                    "Environments & {{variables}} with secret redaction",
                    "Local assetlinks.json, AASA & redirect tracer",
                    "BYOK AI & on-device Gemini Nano (supported devices)"
                ),
                highlighted = false,
                actionLabel = null,
                onAction = null
            )

            val supporterPrice = supporterOffer?.formattedPrice?.takeIf { it.isNotBlank() } ?: "$9.99"
            val isSupporterOrHigher = entitlementState.tier != EntitlementTier.FREE
            PlanCard(
                title = "Supporter (One-time)",
                priceLabel = "$supporterPrice once",
                badge = if (entitlementState.tier == EntitlementTier.SUPPORTER) "Active" else "No Subscription",
                features = listOf(
                    "Permanently removes Banner Ads",
                    "Zero Ad SDK initialization or network traffic",
                    "Supporter badge & supports open-source development"
                ),
                highlighted = false,
                actionLabel = if (isSupporterOrHigher) "Unlocked" else "Get Supporter ($supporterPrice)",
                actionEnabled = !isSupporterOrHigher,
                onAction = { onPurchaseProduct(BillingSkus.SUPPORTER_AD_FREE) }
            )

            val monthlyPrice = proMonthlyOffer?.formattedPrice?.takeIf { it.isNotBlank() } ?: "$4.99"
            val annualPrice = proAnnualOffer?.formattedPrice?.takeIf { it.isNotBlank() } ?: "$39.99"
            val isProOrHigher = entitlementState.tier == EntitlementTier.PRO ||
                entitlementState.tier == EntitlementTier.TEAM

            Card(
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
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
                            Icon(
                                imageVector = Icons.Default.CloudSync,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Pro (Cloud & AI)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.primary,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = if (isProOrHigher) "Active" else "Save ~33% Annual",
                                color = MaterialTheme.colorScheme.onPrimary,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    listOf(
                        "Everything in Supporter (Ad-free)",
                        "Managed Cloud AI (300 diagnostics/generations per month)",
                        "Multi-device Firestore Cloud Sync (Collections & Environments)",
                        "Scheduled Link Health Monitors with FCM breakage alerts"
                    ).forEach { feature ->
                        FeatureRow(text = feature)
                    }

                    Text(
                        text = "Includes 7-day free trial for new subscribers on Google Play. Cancel anytime in Play Store before trial ends.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )

                    if (isProOrHigher) {
                        OutlinedButton(
                            onClick = onManageSubscription,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Manage Subscription on Google Play")
                        }
                    } else {
                        Button(
                            onClick = { onPurchaseProduct(BillingSkus.PRO_ANNUAL) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Start Pro Annual ($annualPrice / yr)")
                        }
                        OutlinedButton(
                            onClick = { onPurchaseProduct(BillingSkus.PRO_MONTHLY) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Start Pro Monthly ($monthlyPrice / mo)")
                        }
                    }
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onRestorePurchases) {
                    Text("Restore Purchases")
                }
                TextButton(onClick = onManageSubscription) {
                    Text("Manage Subscriptions")
                }
            }
        }
    }
}

@Composable
private fun CurrentPlanBanner(entitlementState: EntitlementState) {
    val label = when (entitlementState.tier) {
        EntitlementTier.FREE -> "Current Plan: Free (OSS + Ads)"
        EntitlementTier.SUPPORTER -> "Current Plan: Supporter (Ad-Free)"
        EntitlementTier.PRO -> "Current Plan: Pro (Cloud & AI)"
        EntitlementTier.TEAM -> "Current Plan: Team"
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = when (entitlementState.tier) {
                    EntitlementTier.SUPPORTER -> Icons.Default.Favorite
                    EntitlementTier.PRO, EntitlementTier.TEAM -> Icons.Default.Verified
                    EntitlementTier.FREE -> Icons.Default.Check
                },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                if (entitlementState.hasManagedAi && entitlementState.aiMonthlyQuotaLimit > 0) {
                    Text(
                        text = "Managed AI Quota: ${entitlementState.aiMonthlyQuotaUsed} / ${entitlementState.aiMonthlyQuotaLimit} used this month",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                if (entitlementState.isGracePeriodActive) {
                    Text(
                        text = "Offline grace window active — reconnect soon to refresh Play receipt.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@Composable
private fun PlanCard(
    title: String,
    priceLabel: String,
    badge: String?,
    features: List<String>,
    highlighted: Boolean,
    actionLabel: String?,
    actionEnabled: Boolean = true,
    onAction: (() -> Unit)?
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        border = if (highlighted) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null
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
                Column {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = priceLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                badge?.let {
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            features.forEach { FeatureRow(text = it) }

            if (actionLabel != null && onAction != null) {
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedButton(
                    onClick = onAction,
                    enabled = actionEnabled,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}

@Composable
private fun FeatureRow(text: String) {
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Default.Check,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .padding(top = 2.dp)
                .size(16.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall
        )
    }
}
