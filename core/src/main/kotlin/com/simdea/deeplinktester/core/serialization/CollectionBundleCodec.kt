package com.simdea.deeplinktester.core.serialization

import com.simdea.deeplinktester.core.model.CollectionSpec
import com.simdea.deeplinktester.core.model.DeepLinkBundleV2
import com.simdea.deeplinktester.core.model.DeepLinkSpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

/**
 * Encodes and decodes [DeepLinkBundleV2] JSON payloads, with v1 fallback support
 * for legacy Gson-exported `List<Deeplink>` and `List<DeeplinkWithCollections>` arrays.
 */
class CollectionBundleCodec(
    private val json: Json = defaultJson
) {
    fun encode(
        bundle: DeepLinkBundleV2,
        includeSecrets: Boolean = false
    ): String {
        require(bundle.schemaVersion == DeepLinkBundleV2.CURRENT_SCHEMA_VERSION) {
            "Expected schemaVersion ${DeepLinkBundleV2.CURRENT_SCHEMA_VERSION}, got ${bundle.schemaVersion}"
        }
        val payload = if (includeSecrets) bundle else stripSecrets(bundle)
        return json.encodeToString(DeepLinkBundleV2.serializer(), payload)
    }

    /**
     * Returns a copy of [bundle] with all `isSecret = true` variable values cleared to `""`.
     */
    fun stripSecrets(bundle: DeepLinkBundleV2): DeepLinkBundleV2 {
        if (bundle.environments.isEmpty()) return bundle
        return bundle.copy(
            environments = bundle.environments.map { env ->
                env.copy(
                    variables = env.variables.map { variable ->
                        if (variable.isSecret) variable.copy(value = "") else variable
                    }
                )
            }
        )
    }

    fun decode(rawJson: String): DeepLinkBundleV2 {
        val trimmed = rawJson.trim()
        require(trimmed.isNotEmpty()) { "Bundle JSON cannot be blank" }

        val rootElement: JsonElement = json.parseToJsonElement(trimmed)
        return when (rootElement) {
            is JsonObject -> decodeV2Object(rootElement)
            is JsonArray -> decodeLegacyV1Array(rootElement)
            else -> throw IllegalArgumentException("Unsupported JSON root type: expected object or array")
        }
    }

    private fun decodeV2Object(root: JsonObject): DeepLinkBundleV2 {
        val bundle = json.decodeFromJsonElement(DeepLinkBundleV2.serializer(), root)
        require(bundle.schemaVersion in 1..DeepLinkBundleV2.CURRENT_SCHEMA_VERSION) {
            "Unsupported bundle schemaVersion: ${bundle.schemaVersion}"
        }
        return bundle
    }

    private fun decodeLegacyV1Array(array: JsonArray): DeepLinkBundleV2 {
        if (array.isEmpty()) {
            return DeepLinkBundleV2(schemaVersion = DeepLinkBundleV2.CURRENT_SCHEMA_VERSION)
        }

        val firstObj = array.first() as? JsonObject
            ?: throw IllegalArgumentException("Legacy v1 array elements must be JSON objects")

        val deeplinkField = firstObj["deeplink"]
        return when (deeplinkField) {
            is JsonObject -> decodeLegacyWithCollections(array)
            is JsonPrimitive -> decodeLegacyFlatList(array)
            else -> throw IllegalArgumentException("Unrecognized legacy v1 bundle item structure")
        }
    }

    private fun decodeLegacyFlatList(array: JsonArray): DeepLinkBundleV2 {
        val items = array.map { element ->
            val legacy = json.decodeFromJsonElement<LegacyDeeplink>(element)
            legacy.toSpec()
        }
        return DeepLinkBundleV2(
            schemaVersion = DeepLinkBundleV2.CURRENT_SCHEMA_VERSION,
            deeplinks = items
        )
    }

    private fun decodeLegacyWithCollections(array: JsonArray): DeepLinkBundleV2 {
        val itemsByCollection = linkedMapOf<String, MutableList<DeepLinkSpec>>()
        val uncategorized = mutableListOf<DeepLinkSpec>()

        for (element in array) {
            val legacyEntry = json.decodeFromJsonElement<LegacyDeeplinkWithCollections>(element)
            val spec = legacyEntry.deeplink.toSpec()
            if (legacyEntry.collections.isEmpty()) {
                uncategorized.add(spec)
            } else {
                for (collection in legacyEntry.collections) {
                    val name = collection.name.trim()
                    if (name.isNotEmpty()) {
                        itemsByCollection.getOrPut(name) { mutableListOf() }.add(spec)
                    } else {
                        uncategorized.add(spec)
                    }
                }
            }
        }

        val collections = itemsByCollection.map { (name, items) ->
            CollectionSpec(name = name, items = items)
        }

        return DeepLinkBundleV2(
            schemaVersion = DeepLinkBundleV2.CURRENT_SCHEMA_VERSION,
            collections = collections,
            deeplinks = uncategorized
        )
    }

    @Serializable
    private data class LegacyDeeplink(
        val id: Int = 0,
        val title: String = "",
        val deeplink: String,
        val timestamp: Long = 0L,
        val isFavorite: Boolean = false
    ) {
        fun toSpec(): DeepLinkSpec = DeepLinkSpec(
            title = title,
            uri = deeplink,
            timestamp = timestamp,
            isFavorite = isFavorite
        )
    }

    @Serializable
    private data class LegacyCollection(
        val collectionId: Int = 0,
        val name: String
    )

    @Serializable
    private data class LegacyDeeplinkWithCollections(
        val deeplink: LegacyDeeplink,
        val collections: List<LegacyCollection> = emptyList()
    )

    companion object {
        val defaultJson: Json = Json {
            prettyPrint = true
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
