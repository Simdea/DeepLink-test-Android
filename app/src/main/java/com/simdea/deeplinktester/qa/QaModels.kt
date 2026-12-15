package com.simdea.deeplinktester.qa

import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/**
 * Outcome recorded by a QA tester for an individual deep link inside a [QaTestRun].
 */
@Serializable
enum class QaResultStatus(val label: String) {
    PASS("Pass"),
    FAIL("Fail"),
    BLOCKED("Blocked"),
    SKIPPED("Skipped")
}

/**
 * Result of testing a single deep link during a sequential batch QA suite run.
 */
@Serializable
data class QaTestItemResult(
    val id: Long = 0L,
    val orderIndex: Int,
    val deeplinkId: Int,
    val title: String,
    val originalUri: String,
    val resolvedUri: String,
    val status: QaResultStatus = QaResultStatus.SKIPPED,
    val resolvedPackage: String? = null,
    val resolvedComponent: String? = null,
    val launchError: String? = null,
    val notes: String = "",
    val screenshotUri: String? = null,
    val checkedAt: Long? = null
)

/**
 * A batch QA suite execution against a Collection under an optional active Environment.
 */
@Serializable
data class QaTestRun(
    val id: Long = 0L,
    val collectionId: Int,
    val collectionName: String,
    val environmentId: Int? = null,
    val environmentName: String? = null,
    val deviceModel: String,
    val osVersion: String,
    val appVersion: String,
    val startedAt: Long,
    val completedAt: Long? = null,
    val items: List<QaTestItemResult> = emptyList()
) {
    val totalCount: Int get() = items.size
    val passCount: Int get() = items.count { it.status == QaResultStatus.PASS }
    val failCount: Int get() = items.count { it.status == QaResultStatus.FAIL }
    val blockedCount: Int get() = items.count { it.status == QaResultStatus.BLOCKED }
    val skippedCount: Int get() = items.count { it.status == QaResultStatus.SKIPPED }
    val checkedCount: Int get() = items.count { it.checkedAt != null }

    /**
     * Pass rate percentage across all items in the run, rounded to one decimal place.
     */
    val passRatePercent: Double
        get() {
            if (items.isEmpty()) return 0.0
            val raw = (passCount * 100.0) / items.size
            return (raw * 10.0).roundToInt() / 10.0
        }
}

/**
 * Device and build metadata stamped onto generated QA reports.
 */
data class QaDeviceInfo(
    val deviceModel: String,
    val osVersion: String,
    val appVersion: String
)
