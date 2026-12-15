package com.simdea.deeplinktester.core.ai

import com.simdea.deeplinktester.core.model.ExtraType
import com.simdea.deeplinktester.core.model.IntentFlag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiResponseParserTest {

    @Test
    fun `parseDiagnosticExplanation parses fenced JSON with mixed-case severities`() {
        val raw = """
            Here is the analysis:
            ```json
            {
              "summary": "App Links verification failed due to assetlinks.json redirect.",
              "probableRootCauses": [
                {
                  "title": "302 Redirect on well-known endpoint",
                  "explanation": "Android requires HTTP 200 without redirects.",
                  "severity": "critical"
                }
              ],
              "recommendedFixes": [
                {
                  "title": "Serve assetlinks.json directly in Nginx",
                  "language": "nginx",
                  "code": "location = /.well-known/assetlinks.json { return 200; }"
                }
              ],
              "verificationSteps": [
                "Re-run App Links check in Diagnostics",
                "Run adb shell pm get-app-links com.example.app"
              ]
            }
            ```
        """.trimIndent()

        val result = AiResponseParser.parseDiagnosticExplanation(raw, AiProviderTier.FIREBASE_AI)
        assertTrue(result.isSuccess)
        val parsed = result.getOrThrow()
        assertEquals(AiProviderTier.FIREBASE_AI, parsed.providerTier)
        assertEquals(1, parsed.probableRootCauses.size)
        assertEquals(DiagnosticSeverity.CRITICAL, parsed.probableRootCauses[0].severity)
        assertEquals("nginx", parsed.recommendedFixes[0].language)
        assertEquals(2, parsed.verificationSteps.size)
    }

    @Test
    fun `parseGeneratedTestSuite parses cases, intentConfigs, and validates URIs via UriValidator and AdbCommandCodec`() {
        val raw = """
            {
              "suggestedCollectionName": "Checkout Flows",
              "cases": [
                {
                  "title": "Valid Checkout Deep Link",
                  "uri": "https://{{host}}/checkout/42?utm_source=app",
                  "intentConfig": {
                    "action": "android.intent.action.VIEW",
                    "categories": ["android.intent.category.BROWSABLE"],
                    "flags": ["FLAG_ACTIVITY_NEW_TASK"],
                    "targetPackage": "com.shop.app",
                    "extras": [
                      { "key": "coupon", "type": "string", "value": "SAVE20" },
                      { "key": "retry", "type": "int", "value": "1" }
                    ]
                  },
                  "rationale": "Verifies happy path checkout routing",
                  "category": "happy_path"
                },
                {
                  "title": "Malformed URI with whitespace",
                  "uri": "https://shop.example.com/bad path",
                  "rationale": "Edge case test for invalid whitespace",
                  "category": "edge-case"
                }
              ]
            }
        """.trimIndent()

        val result = AiResponseParser.parseGeneratedTestSuite(raw, AiProviderTier.BYOK)
        assertTrue(result.isSuccess)
        val suite = result.getOrThrow()
        assertEquals("Checkout Flows", suite.suggestedCollectionName)
        assertEquals(AiProviderTier.BYOK, suite.providerTier)
        assertEquals(2, suite.cases.size)

        val validCase = suite.cases[0]
        assertTrue(validCase.isValidUri)
        assertNull(validCase.validationWarning)
        assertEquals(TestCaseCategory.HAPPY_PATH, validCase.category)
        assertEquals("com.shop.app", validCase.intentConfig.targetPackage)
        assertEquals(listOf(IntentFlag.FLAG_ACTIVITY_NEW_TASK), validCase.intentConfig.flags)
        assertEquals(ExtraType.INT, validCase.intentConfig.extras[1].type)

        val invalidCase = suite.cases[1]
        assertFalse(invalidCase.isValidUri)
        assertNotNull(invalidCase.validationWarning)
        assertEquals(TestCaseCategory.EDGE_CASE, invalidCase.category)
    }

    @Test
    fun `parseAttributionAuditReport parses summary, warnings, and dropped params`() {
        val raw = """
            {
              "plainEnglishSummary": "Routes Android users via AppsFlyer OneLink to product 42.",
              "warnings": [
                {
                  "title": "Double-encoded af_dp parameter",
                  "details": "af_dp contains %253A%252F%252F which breaks direct URI parsing.",
                  "severity": "HIGH"
                }
              ],
              "droppedParamsAcrossHops": ["utm_content", "gclid"]
            }
        """.trimIndent()

        val result = AiResponseParser.parseAttributionAuditReport(raw, AiProviderTier.GEMINI_NANO)
        assertTrue(result.isSuccess)
        val report = result.getOrThrow()
        assertEquals(AiProviderTier.GEMINI_NANO, report.providerTier)
        assertEquals(1, report.warnings.size)
        assertEquals(DiagnosticSeverity.HIGH, report.warnings[0].severity)
        assertEquals(listOf("utm_content", "gclid"), report.droppedParamsAcrossHops)
    }

    @Test
    fun `parser returns failure on empty or non-JSON responses`() {
        assertTrue(AiResponseParser.parseDiagnosticExplanation("").isFailure)
        assertTrue(AiResponseParser.parseGeneratedTestSuite("not json at all").isFailure)
        assertTrue(AiResponseParser.parseAttributionAuditReport("{}").isFailure)
    }
}
