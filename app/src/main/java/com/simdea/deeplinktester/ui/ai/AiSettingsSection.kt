package com.simdea.deeplinktester.ui.ai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.simdea.deeplinktester.ai.AiPreferences
import com.simdea.deeplinktester.ai.ByokProviderType
import com.simdea.deeplinktester.ai.NanoAvailability
import com.simdea.deeplinktester.ui.theme.Green

/**
 * Settings section for AI Copilot configuration:
 * - Managed Cloud AI (Pro) status
 * - Local BYOK key & endpoint settings (strictly Keystore-encrypted on device)
 * - On-device Gemini Nano availability & offline offload toggle
 * - Cloud AI privacy notice status
 */
@Composable
fun AiSettingsSection(
    preferences: AiPreferences,
    isProEntitled: Boolean,
    maskedByokKeyPreview: String?,
    nanoAvailability: NanoAvailability,
    modifier: Modifier = Modifier,
    onSaveByokConfig: (providerType: ByokProviderType, modelName: String, baseUrl: String, newApiKey: String?) -> Unit,
    onClearByokKey: () -> Unit,
    onTogglePreferOnDeviceOffline: (Boolean) -> Unit,
    onDownloadGeminiNano: () -> Unit = {},
    onResetCloudConsent: () -> Unit = {},
    onToggleCloudDisclosure: ((Boolean) -> Unit)? = null,
    onUpgradeProClick: () -> Unit = {}
) {
    var selectedType by rememberSaveable(preferences.byokProviderType) {
        mutableStateOf(preferences.byokProviderType)
    }
    var modelName by rememberSaveable(preferences.byokModelName) {
        mutableStateOf(preferences.byokModelName)
    }
    var baseUrl by rememberSaveable(preferences.byokBaseUrl) {
        mutableStateOf(preferences.byokBaseUrl)
    }
    var apiKeyDraft by rememberSaveable { mutableStateOf("") }
    var showApiKey by rememberSaveable { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "AI Copilot Provider",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Surface(
                    color = (if (isProEntitled) MaterialTheme.colorScheme.primary else Green).copy(alpha = 0.16f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = when {
                            isProEntitled -> "Pro Managed AI"
                            maskedByokKeyPreview != null -> "BYOK Active"
                            nanoAvailability == NanoAvailability.AVAILABLE -> "Nano Ready"
                            else -> "Free Tier"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            if (!isProEntitled) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Bring your own API key (Free) or upgrade for zero-config Pro Cloud AI.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onUpgradeProClick) {
                        Text("Unlock Pro")
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "Bring Your Own Key (BYOK)",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(8.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ByokProviderType.entries.forEach { type ->
                    FilterChip(
                        selected = selectedType == type,
                        onClick = {
                            selectedType = type
                            modelName = type.defaultModel
                            baseUrl = type.defaultBaseUrl
                        },
                        label = {
                            Text(
                                if (type == ByokProviderType.GEMINI) "Gemini" else "OpenAI-Compatible"
                            )
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = modelName,
                onValueChange = { modelName = it },
                label = { Text("Model Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = baseUrl,
                onValueChange = { baseUrl = it },
                label = { Text("API Base URL") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = apiKeyDraft,
                onValueChange = { apiKeyDraft = it },
                label = {
                    Text(
                        if (maskedByokKeyPreview != null) {
                            "API Key (Saved: $maskedByokKeyPreview)"
                        } else {
                            "Paste API Key"
                        }
                    )
                },
                singleLine = true,
                visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showApiKey = !showApiKey }) {
                        Icon(
                            imageVector = if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = if (showApiKey) "Hide API Key" else "Show API Key"
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    tint = Green,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Encrypted locally with Android Keystore AES-GCM. Never exported or synced to cloud.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        onSaveByokConfig(
                            selectedType,
                            modelName,
                            baseUrl,
                            apiKeyDraft.takeIf { it.isNotBlank() }
                        )
                        apiKeyDraft = ""
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Save BYOK Settings")
                }
                if (maskedByokKeyPreview != null) {
                    OutlinedButton(
                        onClick = onClearByokKey
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "Clear Key", modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Clear")
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Prefer On-Device Gemini Nano Offline",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    val statusLabel = when (nanoAvailability) {
                        NanoAvailability.AVAILABLE -> "Status: Available on this device"
                        NanoAvailability.DOWNLOADABLE -> "Status: Downloadable via AICore"
                        NanoAvailability.DOWNLOADING -> "Status: Downloading model…"
                        NanoAvailability.UNAVAILABLE -> "Status: Not supported on this device/emulator"
                    }
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = preferences.preferOnDeviceWhenOffline,
                    onCheckedChange = onTogglePreferOnDeviceOffline
                )
            }

            if (nanoAvailability == NanoAvailability.DOWNLOADABLE) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(onClick = onDownloadGeminiNano) {
                    Text("Download Gemini Nano Model")
                }
            }

            if (onToggleCloudDisclosure != null) {
                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Cloud AI Privacy Disclosure",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Allow sending redacted URIs & headers to Gemini via Firebase AI Logic.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = preferences.hasAcceptedCloudDisclosure,
                        onCheckedChange = onToggleCloudDisclosure
                    )
                }
            } else if (preferences.hasAcceptedCloudDisclosure) {
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = onResetCloudConsent) {
                    Text("Reset Cloud AI Privacy Notice")
                }
            }
        }
    }
}
