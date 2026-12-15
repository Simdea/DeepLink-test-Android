package com.simdea.deeplinktester.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.simdea.deeplinktester.core.sync.SyncState

@Entity(tableName = "deeplink_history")
data class Deeplink(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val title: String = "",
    val deeplink: String,
    val timestamp: Long = System.currentTimeMillis(),
    val isFavorite: Boolean = false,
    val intentConfigJson: String? = null,
    val remoteId: String? = null,
    val updatedAt: Long = System.currentTimeMillis(),
    val deletedAt: Long? = null,
    val syncState: SyncState = SyncState.PENDING_UPLOAD
)
