package com.simdea.deeplinktester.qa

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QaReportFormatterTest {

    private fun sampleRun(): QaTestRun = QaTestRun(
        id = 7L,
        collectionId = 3,
        collectionName = "Checkout Release Suite",
        environmentId = 2,
        environmentName = "Staging",
        deviceModel = "Pixel 8",
        osVersion = "Android 15 (API 35)",
        appVersion = "2.0 (2)",
        startedAt = 1_735_000_000_000L,
        completedAt = 1_735_000_120_000L,
        items = listOf(
            QaTestItemResult(
                id = 1L,
                orderIndex = 0,
                deeplinkId = 10,
                title = "Open Cart",
                originalUri = "https://{{host}}/cart",
                resolvedUri = "https://staging.example.com/cart",
                status = QaResultStatus.PASS,
                resolvedPackage = "com.example.shop",
                resolvedComponent = "com.example.shop/.CartActivity",
                notes = "Loaded cart screen smoothly",
                checkedAt = 1_735_000_030_000L
            ),
            QaTestItemResult(
                id = 2L,
                orderIndex = 1,
                deeplinkId = 11,
                title = "Promo | Code",
                originalUri = "myapp://promo?code={{secret_code}}",
                resolvedUri = "myapp://promo?code=***",
                status = QaResultStatus.FAIL,
                launchError = "No matching handler",
                notes = "Crash on cold start\nLine 2 \"quoted\"",
                screenshotUri = "content://media/external/images/42",
                checkedAt = 1_735_000_060_000L
            ),
            QaTestItemResult(
                id = 3L,
                orderIndex = 2,
                deeplinkId = 12,
                title = "Auth Callback",
                originalUri = "myapp://auth",
                resolvedUri = "myapp://auth",
                status = QaResultStatus.BLOCKED,
                notes = "Blocked by test account lock",
                checkedAt = 1_735_000_090_000L
            ),
            QaTestItemResult(
                id = 4L,
                orderIndex = 3,
                deeplinkId = 13,
                title = "Legacy Route",
                originalUri = "myapp://legacy",
                resolvedUri = "myapp://legacy",
                status = QaResultStatus.SKIPPED,
                checkedAt = 1_735_000_110_000L
            )
        )
    )

    @Test
    fun `toMarkdown renders PR-ready header, summary, escaped table, and failure diagnostics`() {
        val md = QaReportFormatter.toMarkdown(sampleRun())

        assertTrue(md.contains("# QA Test Report: Checkout Release Suite"))
        assertTrue(md.contains("- **Environment:** Staging"))
        assertTrue(md.contains("- **Device:** Pixel 8"))
        assertTrue(md.contains("- **OS Version:** Android 15 (API 35)"))
        assertTrue(md.contains("- **App Version:** 2.0 (2)"))
        assertTrue(md.contains("1 Pass / 1 Fail / 1 Blocked / 1 Skipped (4 total, **25.0%** pass rate)"))
        assertTrue(md.contains("| 1 | **Open Cart**<br>`https://staging.example.com/cart` | PASS |"))
        // Pipe and newline escaping inside Markdown table cells
        assertTrue(md.contains("**Promo \\| Code**"))
        assertTrue(md.contains("Crash on cold start<br>Line 2 \"quoted\" [Screenshot attached]"))
        // Diagnostics section for failures and blocked items
        assertTrue(md.contains("## Failures & Blocked Diagnostics"))
        assertTrue(md.contains("### [FAIL] Promo | Code"))
        assertTrue(md.contains("### [BLOCKED] Auth Callback"))
        assertTrue(md.contains("- **Screenshot:** `content://media/external/images/42`"))
    }

    @Test
    fun `toJson produces valid structured JSON matching summary and items`() {
        val jsonText = QaReportFormatter.toJson(sampleRun())
        val parsed = Json.decodeFromString<QaReportFormatter.QaReportJsonPayload>(jsonText)

        assertEquals(1, parsed.schemaVersion)
        assertEquals(7L, parsed.runId)
        assertEquals("Checkout Release Suite", parsed.collectionName)
        assertEquals("Staging", parsed.environmentName)
        assertEquals(4, parsed.summary.total)
        assertEquals(1, parsed.summary.passed)
        assertEquals(1, parsed.summary.failed)
        assertEquals(1, parsed.summary.blocked)
        assertEquals(1, parsed.summary.skipped)
        assertEquals(25.0, parsed.summary.passRatePercent, 0.01)
        assertEquals(4, parsed.items.size)
        assertEquals("myapp://promo?code=***", parsed.items[1].resolvedUri)
    }

    @Test
    fun `toCsv escapes quotes, commas, and multiline notes properly`() {
        val run = sampleRun().let { r ->
            r.copy(
                collectionName = "Suite, \"v2\"",
                items = listOf(r.items[1])
            )
        }
        val csv = QaReportFormatter.toCsv(run)
        val lines = csv.lines()

        assertTrue(lines.first().startsWith("index,deeplinkId,title,originalUri,resolvedUri,status"))
        // Quotes are doubled and multiline field is wrapped in quotes
        assertTrue(csv.contains("\"Crash on cold start\nLine 2 \"\"quoted\"\"\""))
        assertTrue(csv.contains("\"Suite, \"\"v2\"\"\""))
    }

    @Test
    fun `empty run yields 0 percent pass rate and valid exports`() {
        val emptyRun = QaTestRun(
            collectionId = 1,
            collectionName = "Empty",
            deviceModel = "Pixel",
            osVersion = "Android 14",
            appVersion = "1.0",
            startedAt = 1_700_000_000_000L
        )
        assertEquals(0.0, emptyRun.passRatePercent, 0.0)
        assertTrue(QaReportFormatter.toMarkdown(emptyRun).contains("_No links recorded in this run._"))
        assertEquals(1, QaReportFormatter.toCsv(emptyRun).lines().size)
        val parsed = Json.decodeFromString<QaReportFormatter.QaReportJsonPayload>(
            QaReportFormatter.toJson(emptyRun)
        )
        assertEquals(0, parsed.summary.total)
        assertEquals(null, parsed.completedAtIso)
    }
}
