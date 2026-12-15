package com.simdea.deeplinktester.qa

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.util.Locale

/**
 * Formats [QaTestRun] execution results into Markdown (GitHub PR / Jira ready),
 * structured JSON, and RFC-4180 CSV reports.
 */
object QaReportFormatter {

    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    @Serializable
    data class QaReportJsonPayload(
        val schemaVersion: Int = 1,
        val runId: Long,
        val collectionId: Int,
        val collectionName: String,
        val environmentId: Int?,
        val environmentName: String?,
        val deviceModel: String,
        val osVersion: String,
        val appVersion: String,
        val startedAtIso: String,
        val completedAtIso: String?,
        val summary: QaReportSummaryJson,
        val items: List<QaTestItemResult>
    )

    @Serializable
    data class QaReportSummaryJson(
        val total: Int,
        val passed: Int,
        val failed: Int,
        val blocked: Int,
        val skipped: Int,
        val passRatePercent: Double
    )

    fun toMarkdown(run: QaTestRun): String = buildString {
        val envDisplay = run.environmentName?.takeIf { it.isNotBlank() } ?: "None"
        val passRateFormatted = String.format(Locale.US, "%.1f%%", run.passRatePercent)

        appendLine("# QA Test Report: ${run.collectionName}")
        appendLine()
        appendLine("- **Environment:** $envDisplay")
        appendLine("- **Device:** ${run.deviceModel}")
        appendLine("- **OS Version:** ${run.osVersion}")
        appendLine("- **App Version:** ${run.appVersion}")
        appendLine("- **Started:** ${formatIso(run.startedAt)}")
        appendLine("- **Completed:** ${run.completedAt?.let(::formatIso) ?: "In Progress"}")
        appendLine(
            "- **Summary:** ${run.passCount} Pass / ${run.failCount} Fail / " +
                "${run.blockedCount} Blocked / ${run.skippedCount} Skipped " +
                "(${run.totalCount} total, **$passRateFormatted** pass rate)"
        )
        appendLine()

        if (run.items.isEmpty()) {
            appendLine("_No links recorded in this run._")
            return@buildString
        }

        appendLine("| # | Link | Status | Target / Error | Notes |")
        appendLine("| --- | --- | --- | --- | --- |")

        run.items.forEachIndexed { index, item ->
            val linkTitle = item.title.takeIf { it.isNotBlank() }
            val linkCell = if (linkTitle != null && linkTitle != item.resolvedUri) {
                "**${escapeMarkdownCell(linkTitle)}**<br>`${escapeMarkdownCell(item.resolvedUri)}`"
            } else {
                "`${escapeMarkdownCell(item.resolvedUri)}`"
            }
            val statusCell = markdownStatusBadge(item.status)
            val diagnosticText = buildDiagnosticSummary(item)
            val notesCell = buildNotesCell(item)
            appendLine(
                "| ${index + 1} | $linkCell | $statusCell | " +
                    "${escapeMarkdownCell(diagnosticText)} | ${escapeMarkdownCell(notesCell)} |"
            )
        }

        val issues = run.items.filter {
            it.status == QaResultStatus.FAIL || it.status == QaResultStatus.BLOCKED
        }
        if (issues.isNotEmpty()) {
            appendLine()
            appendLine("## Failures & Blocked Diagnostics")
            appendLine()
            for (item in issues) {
                val heading = item.title.takeIf { it.isNotBlank() } ?: item.resolvedUri
                appendLine("### [${item.status.label.uppercase()}] $heading")
                appendLine("- **URI:** `${item.resolvedUri}`")
                if (!item.resolvedComponent.isNullOrBlank()) {
                    appendLine("- **Resolved Component:** `${item.resolvedComponent}`")
                } else if (!item.resolvedPackage.isNullOrBlank()) {
                    appendLine("- **Resolved Package:** `${item.resolvedPackage}`")
                }
                if (!item.launchError.isNullOrBlank()) {
                    appendLine("- **Launch Error:** ${item.launchError}")
                }
                if (item.notes.isNotBlank()) {
                    appendLine("- **Notes:** ${item.notes}")
                }
                if (!item.screenshotUri.isNullOrBlank()) {
                    appendLine("- **Screenshot:** `${item.screenshotUri}`")
                }
                appendLine()
            }
        }
    }.trimEnd()

    fun toJson(run: QaTestRun): String {
        val payload = QaReportJsonPayload(
            runId = run.id,
            collectionId = run.collectionId,
            collectionName = run.collectionName,
            environmentId = run.environmentId,
            environmentName = run.environmentName,
            deviceModel = run.deviceModel,
            osVersion = run.osVersion,
            appVersion = run.appVersion,
            startedAtIso = formatIso(run.startedAt),
            completedAtIso = run.completedAt?.let(::formatIso),
            summary = QaReportSummaryJson(
                total = run.totalCount,
                passed = run.passCount,
                failed = run.failCount,
                blocked = run.blockedCount,
                skipped = run.skippedCount,
                passRatePercent = run.passRatePercent
            ),
            items = run.items
        )
        return prettyJson.encodeToString(payload)
    }

    fun toCsv(run: QaTestRun): String = buildString {
        appendLine(
            listOf(
                "index",
                "deeplinkId",
                "title",
                "originalUri",
                "resolvedUri",
                "status",
                "resolvedPackage",
                "resolvedComponent",
                "launchError",
                "notes",
                "screenshotUri",
                "checkedAt",
                "collectionName",
                "environmentName",
                "deviceModel",
                "osVersion",
                "appVersion"
            ).joinToString(",")
        )
        run.items.forEachIndexed { idx, item ->
            val row = listOf(
                (idx + 1).toString(),
                item.deeplinkId.toString(),
                item.title,
                item.originalUri,
                item.resolvedUri,
                item.status.name,
                item.resolvedPackage.orEmpty(),
                item.resolvedComponent.orEmpty(),
                item.launchError.orEmpty(),
                item.notes,
                item.screenshotUri.orEmpty(),
                item.checkedAt?.let(::formatIso).orEmpty(),
                run.collectionName,
                run.environmentName.orEmpty(),
                run.deviceModel,
                run.osVersion,
                run.appVersion
            ).joinToString(",") { escapeCsvField(it) }
            appendLine(row)
        }
    }.trimEnd()

    private fun buildDiagnosticSummary(item: QaTestItemResult): String {
        val parts = buildList {
            val target = item.resolvedComponent ?: item.resolvedPackage
            if (!target.isNullOrBlank()) add(target)
            if (!item.launchError.isNullOrBlank()) add("Error: ${item.launchError}")
        }
        return if (parts.isEmpty()) "—" else parts.joinToString(" • ")
    }

    private fun buildNotesCell(item: QaTestItemResult): String {
        val parts = buildList {
            if (item.notes.isNotBlank()) add(item.notes.trim())
            if (!item.screenshotUri.isNullOrBlank()) add("[Screenshot attached]")
        }
        return if (parts.isEmpty()) "—" else parts.joinToString(" ")
    }

    private fun markdownStatusBadge(status: QaResultStatus): String = when (status) {
        QaResultStatus.PASS -> "PASS"
        QaResultStatus.FAIL -> "**FAIL**"
        QaResultStatus.BLOCKED -> "**BLOCKED**"
        QaResultStatus.SKIPPED -> "SKIPPED"
    }

    private fun escapeMarkdownCell(raw: String): String =
        raw.replace("|", "\\|")
            .replace("\r\n", "<br>")
            .replace("\n", "<br>")
            .replace("\r", "<br>")

    private fun escapeCsvField(raw: String): String {
        val needsQuotes = raw.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (!needsQuotes) {
            raw
        } else {
            "\"${raw.replace("\"", "\"\"")}\""
        }
    }

    private fun formatIso(epochMillis: Long): String = Instant.ofEpochMilli(epochMillis).toString()
}
