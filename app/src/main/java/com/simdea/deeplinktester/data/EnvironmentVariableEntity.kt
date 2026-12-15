package com.simdea.deeplinktester.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "environment_variables",
    foreignKeys = [
        ForeignKey(
            entity = EnvironmentEntity::class,
            parentColumns = ["id"],
            childColumns = ["environmentId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["environmentId"])]
)
data class EnvironmentVariableEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val environmentId: Int,
    val key: String,
    val value: String,
    val isSecret: Boolean = false
)
