package com.simdea.deeplinktester.core.model

import kotlinx.serialization.Serializable

/**
 * Pure-Kotlin Intent configuration attached to a deep link item in v2 bundles.
 */
@Serializable
data class IntentConfigSpec(
    val action: String? = null,
    val targetPackage: String? = null,
    val category: String? = null,
    val flags: List<String> = emptyList(),
    val extras: List<IntentExtraSpec> = emptyList()
)

@Serializable
data class IntentExtraSpec(
    val key: String,
    val type: String = "string",
    val value: String = ""
)

@Serializable
data class DeepLinkSpec(
    val title: String = "",
    val uri: String,
    val timestamp: Long = 0L,
    val isFavorite: Boolean = false,
    val intentConfig: IntentConfigSpec? = null
)

@Serializable
data class CollectionSpec(
    val name: String,
    val items: List<DeepLinkSpec> = emptyList()
)

@Serializable
data class EnvironmentVariableSpec(
    val key: String,
    val value: String = "",
    val isSecret: Boolean = false
)

@Serializable
data class EnvironmentSpec(
    val name: String,
    val variables: List<EnvironmentVariableSpec> = emptyList()
)

/**
 * Versioned `deeplink-collection.json` v2 interchange bundle.
 */
@Serializable
data class DeepLinkBundleV2(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val exportedAt: String? = null,
    val environments: List<EnvironmentSpec> = emptyList(),
    val collections: List<CollectionSpec> = emptyList(),
    val deeplinks: List<DeepLinkSpec> = emptyList()
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 2
    }
}
