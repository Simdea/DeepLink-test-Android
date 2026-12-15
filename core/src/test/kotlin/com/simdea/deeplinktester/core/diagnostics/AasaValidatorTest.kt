package com.simdea.deeplinktester.core.diagnostics

import com.simdea.deeplinktester.core.network.HttpInspectorClient
import com.simdea.deeplinktester.core.network.HttpResponseSnapshot
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AasaValidatorTest {

    private fun validatorFor(responses: Map<String, HttpResponseSnapshot>) = AasaValidator(
        httpClient = object : HttpInspectorClient {
            override suspend fun request(
                method: String,
                url: String,
                headers: Map<String, String>,
                followRedirects: Boolean,
                timeoutMs: Long
            ): HttpResponseSnapshot {
                assertFalse(followRedirects)
                return responses[url] ?: HttpResponseSnapshot(url = url, statusCode = 404)
            }
        }
    )

    @Test
    fun `evaluates modern AASA components with query, case insensitivity, and exclude rules`() = runTest {
        val aasaJson = """
            {
              "applinks": {
                "details": [
                  {
                    "appIDs": ["ABCDE12345.com.simdea.deeplinktester"],
                    "components": [
                      {
                        "/": "/admin/*",
                        "exclude": true,
                        "comment": "Exclude admin panel"
                      },
                      {
                        "/": "/Product/*",
                        "?": { "ref": "promo_*" },
                        "caseSensitive": false
                      }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()

        val validator = validatorFor(
            mapOf(
                "https://shop.example.com/.well-known/apple-app-site-association" to HttpResponseSnapshot(
                    url = "https://shop.example.com/.well-known/apple-app-site-association",
                    statusCode = 200,
                    headers = mapOf("Content-Type" to listOf("application/json")),
                    body = aasaJson
                )
            )
        )

        val matched = validator.validate(
            domainOrUrl = "https://shop.example.com/product/shoes?ref=promo_vip",
            expectedBundleId = "com.simdea.deeplinktester"
        )
        assertEquals(CheckStatus.PASS, matched.status)
        assertFalse(matched.usedRootFallback)
        assertEquals(true, matched.apps.single().matchesTestedUrl)
        assertEquals(CheckStatus.PASS, matched.checks.first { it.id == "aasa_bundle_match" }.status)
        assertEquals(CheckStatus.PASS, matched.checks.first { it.id == "aasa_path_match" }.status)

        val excluded = validator.validate(
            domainOrUrl = "shop.example.com",
            testPath = "/admin/settings"
        )
        assertEquals(false, excluded.apps.single().matchesTestedUrl)
        assertEquals(CheckStatus.WARN, excluded.checks.first { it.id == "aasa_path_match" }.status)
    }

    @Test
    fun `falls back to root apple-app-site-association on 404 and evaluates legacy NOT paths`() = runTest {
        val legacyJson = """
            {
              "applinks": {
                "apps": [],
                "details": [
                  {
                    "appID": "TEAM1.com.example.legacy",
                    "paths": ["NOT /private/*", "/catalog/*"]
                  }
                ]
              }
            }
        """.trimIndent()

        val validator = validatorFor(
            mapOf(
                "https://legacy.example.com/.well-known/apple-app-site-association" to HttpResponseSnapshot(
                    url = "https://legacy.example.com/.well-known/apple-app-site-association",
                    statusCode = 404
                ),
                "https://legacy.example.com/apple-app-site-association" to HttpResponseSnapshot(
                    url = "https://legacy.example.com/apple-app-site-association",
                    statusCode = 200,
                    headers = mapOf("Content-Type" to listOf("application/json")),
                    body = legacyJson
                )
            )
        )

        val allowed = validator.validate("legacy.example.com", testPath = "/catalog/item1")
        assertTrue(allowed.usedRootFallback)
        assertEquals("https://legacy.example.com/apple-app-site-association", allowed.url)
        assertEquals(CheckStatus.WARN, allowed.status)
        assertEquals(true, allowed.apps.single().matchesTestedUrl)

        val blocked = validator.validate("legacy.example.com", testPath = "/private/secret")
        assertEquals(false, blocked.apps.single().matchesTestedUrl)
    }

    @Test
    fun `fails when applinks details is missing`() = runTest {
        val validator = validatorFor(
            mapOf(
                "https://broken.example.com/.well-known/apple-app-site-association" to HttpResponseSnapshot(
                    url = "https://broken.example.com/.well-known/apple-app-site-association",
                    statusCode = 200,
                    headers = mapOf("Content-Type" to listOf("application/json")),
                    body = """{"webcredentials":{"apps":["TEAM.com.example"]}}"""
                )
            )
        )

        val result = validator.validate("broken.example.com")
        assertEquals(CheckStatus.FAIL, result.status)
        assertEquals(CheckStatus.FAIL, result.checks.first { it.id == "aasa_applinks" }.status)
    }
}
