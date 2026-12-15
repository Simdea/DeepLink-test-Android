package com.simdea.deeplinktester.core.serialization

import com.simdea.deeplinktester.core.model.CollectionSpec
import com.simdea.deeplinktester.core.model.DeepLinkBundleV2
import com.simdea.deeplinktester.core.model.DeepLinkSpec
import com.simdea.deeplinktester.core.model.EnvironmentSpec
import com.simdea.deeplinktester.core.model.EnvironmentVariableSpec
import com.simdea.deeplinktester.core.model.IntentConfigSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionBundleCodecTest {

    private val codec = CollectionBundleCodec()

    @Test
    fun `v2 bundle round-trips collections, uncategorized deeplinks, and environments`() {
        val original = DeepLinkBundleV2(
            schemaVersion = 2,
            exportedAt = "2026-12-15T16:00:00Z",
            environments = listOf(
                EnvironmentSpec(
                    name = "Staging",
                    variables = listOf(
                        EnvironmentVariableSpec(key = "host", value = "staging.example.com", isSecret = false),
                        EnvironmentVariableSpec(key = "token", value = "", isSecret = true)
                    )
                )
            ),
            collections = listOf(
                CollectionSpec(
                    name = "Checkout",
                    items = listOf(
                        DeepLinkSpec(
                            title = "Open Cart",
                            uri = "https://{{host}}/cart",
                            timestamp = 1700000000000L,
                            isFavorite = true,
                            intentConfig = IntentConfigSpec(targetPackage = "com.example.staging")
                        )
                    )
                )
            ),
            deeplinks = listOf(
                DeepLinkSpec(
                    title = "Home",
                    uri = "myapp://home",
                    timestamp = 1700000001000L,
                    isFavorite = false
                )
            )
        )

        val encoded = codec.encode(original)
        assertTrue(encoded.contains("\"schemaVersion\": 2"))

        val decoded = codec.decode(encoded)
        assertEquals(original, decoded)
    }

    @Test
    fun `decodes legacy v1 flat List of Deeplink JSON`() {
        val legacyFlatJson = """
            [
              {
                "id": 10,
                "title": "Product 1",
                "deeplink": "myapp://product/1",
                "timestamp": 1700000000000,
                "isFavorite": true
              },
              {
                "id": 11,
                "title": "Settings",
                "deeplink": "myapp://settings",
                "timestamp": 1700000005000,
                "isFavorite": false
              }
            ]
        """.trimIndent()

        val decoded = codec.decode(legacyFlatJson)
        assertEquals(2, decoded.schemaVersion)
        assertTrue(decoded.collections.isEmpty())
        assertEquals(2, decoded.deeplinks.size)
        assertEquals("Product 1", decoded.deeplinks[0].title)
        assertEquals("myapp://product/1", decoded.deeplinks[0].uri)
        assertTrue(decoded.deeplinks[0].isFavorite)
        assertEquals("myapp://settings", decoded.deeplinks[1].uri)
    }

    @Test
    fun `decodes legacy v1 List of DeeplinkWithCollections JSON preserving memberships`() {
        val legacyWithCollectionsJson = """
            [
              {
                "deeplink": {
                  "id": 1,
                  "title": "Cart",
                  "deeplink": "myapp://cart",
                  "timestamp": 1700000000000,
                  "isFavorite": true
                },
                "collections": [
                  { "collectionId": 5, "name": "Checkout" },
                  { "collectionId": 6, "name": "Smoke" }
                ]
              },
              {
                "deeplink": {
                  "id": 2,
                  "title": "Loose Link",
                  "deeplink": "myapp://loose",
                  "timestamp": 1700000002000,
                  "isFavorite": false
                },
                "collections": []
              }
            ]
        """.trimIndent()

        val decoded = codec.decode(legacyWithCollectionsJson)
        assertEquals(2, decoded.schemaVersion)
        assertEquals(2, decoded.collections.size)
        assertEquals("Checkout", decoded.collections[0].name)
        assertEquals(listOf("myapp://cart"), decoded.collections[0].items.map { it.uri })
        assertEquals("Smoke", decoded.collections[1].name)
        assertEquals(listOf("myapp://cart"), decoded.collections[1].items.map { it.uri })
        assertEquals(1, decoded.deeplinks.size)
        assertEquals("myapp://loose", decoded.deeplinks[0].uri)
    }

    @Test
    fun `decodes empty array to empty v2 bundle`() {
        val decoded = codec.decode("[]")
        assertEquals(DeepLinkBundleV2(schemaVersion = 2), decoded)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects unsupported future schemaVersion`() {
        codec.decode("""{"schemaVersion": 99, "collections": []}""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects blank input`() {
        codec.decode("   ")
    }

    @Test
    fun `encode strips secret variable values by default when includeSecrets is false`() {
        val bundle = DeepLinkBundleV2(
            schemaVersion = 2,
            exportedAt = "2026-12-15T16:00:00Z",
            environments = listOf(
                EnvironmentSpec(
                    name = "Staging",
                    variables = listOf(
                        EnvironmentVariableSpec(key = "host", value = "staging.example.com", isSecret = false),
                        EnvironmentVariableSpec(key = "auth_token", value = "super-secret-token", isSecret = true)
                    )
                )
            )
        )

        val encoded = codec.encode(bundle)
        assertTrue(!encoded.contains("super-secret-token"))

        val decoded = codec.decode(encoded)
        val env = decoded.environments.single()
        assertEquals("staging.example.com", env.variables[0].value)
        assertEquals("", env.variables[1].value)
        assertTrue(env.variables[1].isSecret)
    }

    @Test
    fun `encode preserves secret variable values when includeSecrets is true`() {
        val bundle = DeepLinkBundleV2(
            schemaVersion = 2,
            exportedAt = "2026-12-15T16:00:00Z",
            environments = listOf(
                EnvironmentSpec(
                    name = "Staging",
                    variables = listOf(
                        EnvironmentVariableSpec(key = "host", value = "staging.example.com", isSecret = false),
                        EnvironmentVariableSpec(key = "auth_token", value = "super-secret-token", isSecret = true)
                    )
                )
            )
        )

        val encoded = codec.encode(bundle, includeSecrets = true)
        assertTrue(encoded.contains("super-secret-token"))

        val decoded = codec.decode(encoded)
        assertEquals(bundle, decoded)
    }

    @Test
    fun `decodes v2 JSON when optional environments list is omitted`() {
        val v2WithoutEnvironments = """
            {
              "schemaVersion": 2,
              "collections": [
                {
                  "name": "Smoke",
                  "items": [
                    { "title": "Home", "uri": "myapp://home" }
                  ]
                }
              ]
            }
        """.trimIndent()

        val decoded = codec.decode(v2WithoutEnvironments)
        assertEquals(2, decoded.schemaVersion)
        assertTrue(decoded.environments.isEmpty())
        assertEquals(1, decoded.collections.size)
        assertEquals("myapp://home", decoded.collections.single().items.single().uri)
    }
}
