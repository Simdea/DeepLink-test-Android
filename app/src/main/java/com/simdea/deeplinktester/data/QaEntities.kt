package com.simdea.deeplinktester.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import androidx.room.TypeConverter
import com.simdea.deeplinktester.qa.QaResultStatus
import com.simdea.deeplinktester.qa.QaTestItemResult
import com.simdea.deeplinktester.qa.QaTestRun

object QaTypeConverters {
    @TypeConverter
    fun fromQaResultStatus(status: QaResultStatus): String = status.name

    @TypeConverter
    fun toQaResultStatus(value: String): QaResultStatus =
        QaResultStatus.entries.firstOrNull { it.name == value } ?: QaResultStatus.SKIPPED
}

@Entity(tableName = "qa_runs")
data class QaRunEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val collectionId: Int,
    val collectionName: String,
    val environmentId: Int? = null,
    val environmentName: String? = null,
    val deviceModel: String,
    val osVersion: String,
    val appVersion: String,
    val startedAt: Long,
    val completedAt: Long? = null
)

@Entity(
    tableName = "qa_item_results",
    foreignKeys = [
        ForeignKey(
            entity = QaRunEntity::class,
            parentColumns = ["id"],
            childColumns = ["runId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["runId"])]
)
data class QaItemResultEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val runId: Long,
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

data class QaRunWithItems(
    @Embedded val run: QaRunEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "runId"
    )
    val items: List<QaItemResultEntity>
) {
    fun toDomain(): QaTestRun = QaTestRun(
        id = run.id,
        collectionId = run.collectionId,
        collectionName = run.collectionName,
        environmentId = run.environmentId,
        environmentName = run.environmentName,
        deviceModel = run.deviceModel,
        osVersion = run.osVersion,
        appVersion = run.appVersion,
        startedAt = run.startedAt,
        completedAt = run.completedAt,
        items = items
            .sortedBy { it.orderIndex }
            .map { item ->
                QaTestItemResult(
                    id = item.id,
                    orderIndex = item.orderIndex,
                    deeplinkId = item.deeplinkId,
                    title = item.title,
                    originalUri = item.originalUri,
                    resolvedUri = item.resolvedUri,
                    status = item.status,
                    resolvedPackage = item.resolvedPackage,
                    resolvedComponent = item.resolvedComponent,
                    launchError = item.launchError,
                    notes = item.notes,
                    screenshotUri = item.screenshotUri,
                    checkedAt = item.checkedAt
                )
            }
    )
}
