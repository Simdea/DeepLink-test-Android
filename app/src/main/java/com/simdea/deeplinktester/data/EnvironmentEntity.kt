package com.simdea.deeplinktester.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Relation

@Entity(tableName = "environments")
data class EnvironmentEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val name: String,
    val createdAt: Long = System.currentTimeMillis()
)

data class EnvironmentWithVariables(
    @Embedded val environment: EnvironmentEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "environmentId"
    )
    val variables: List<EnvironmentVariableEntity>
)
