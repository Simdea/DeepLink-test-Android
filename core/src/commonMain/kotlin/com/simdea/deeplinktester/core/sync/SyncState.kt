package com.simdea.deeplinktester.core.sync

import kotlinx.serialization.Serializable

@Serializable
enum class SyncState {
    SYNCED,
    PENDING_UPLOAD,
    PENDING_DELETE,
    CONFLICT
}
