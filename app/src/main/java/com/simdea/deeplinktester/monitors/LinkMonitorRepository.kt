package com.simdea.deeplinktester.monitors

import com.google.firebase.firestore.FirebaseFirestore
import com.simdea.deeplinktester.sync.AuthSessionProvider
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await
import java.util.UUID

enum class MonitorFrequency {
    DAILY,
    HOURLY
}

enum class MonitorStatus {
    UNKNOWN,
    HEALTHY,
    DEGRADED,
    BROKEN
}

data class LinkMonitor(
    val id: String = "",
    val domain: String,
    val expectedPackage: String? = null,
    val expectedSha256: String? = null,
    val testUrl: String,
    val frequency: MonitorFrequency = MonitorFrequency.DAILY,
    val lastStatus: MonitorStatus = MonitorStatus.UNKNOWN,
    val lastCheckedAt: Long? = null,
    val lastError: String? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LinkMonitorRepository(
    private val authSessionProvider: AuthSessionProvider
) {
    private val firestore: FirebaseFirestore? by lazy {
        runCatching { FirebaseFirestore.getInstance() }.getOrNull()
    }

    fun observeMonitors(): Flow<List<LinkMonitor>> {
        return authSessionProvider.currentUser.flatMapLatest { user ->
            val db = firestore
            if (user == null || db == null) {
                flowOf(emptyList())
            } else {
                callbackFlow {
                    val reg = db.collection("users")
                        .document(user.uid)
                        .collection("monitors")
                        .addSnapshotListener { snapshot, _ ->
                            val monitors = snapshot?.documents?.mapNotNull { doc ->
                                val domain = doc.getString("domain") ?: return@mapNotNull null
                                val testUrl = doc.getString("testUrl") ?: "https://$domain"
                                val freqName = doc.getString("frequency")?.uppercase() ?: "DAILY"
                                val statusName = doc.getString("lastStatus")?.uppercase() ?: "UNKNOWN"
                                LinkMonitor(
                                    id = doc.id,
                                    domain = domain,
                                    expectedPackage = doc.getString("expectedPackage"),
                                    expectedSha256 = doc.getString("expectedSha256"),
                                    testUrl = testUrl,
                                    frequency = MonitorFrequency.entries.firstOrNull { it.name == freqName }
                                        ?: MonitorFrequency.DAILY,
                                    lastStatus = MonitorStatus.entries.firstOrNull { it.name == statusName }
                                        ?: MonitorStatus.UNKNOWN,
                                    lastCheckedAt = doc.getLong("lastCheckedAt"),
                                    lastError = doc.getString("lastError"),
                                    updatedAt = doc.getLong("updatedAt") ?: 0L
                                )
                            }.orEmpty().sortedBy { it.domain }
                            trySend(monitors)
                        }
                    awaitClose { reg.remove() }
                }
            }
        }
    }

    suspend fun upsertMonitor(
        domain: String,
        testUrl: String,
        expectedPackage: String? = null,
        expectedSha256: String? = null,
        frequency: MonitorFrequency = MonitorFrequency.DAILY
    ): Result<LinkMonitor> {
        val uid = authSessionProvider.currentUserId ?: return Result.failure(
            IllegalStateException("Sign in with a Pro account to create scheduled monitors.")
        )
        val db = firestore ?: return Result.failure(
            IllegalStateException("Firestore is unavailable.")
        )
        val normalizedDomain = normalizeDomain(domain)
        if (normalizedDomain.isBlank()) {
            return Result.failure(IllegalArgumentException("Domain cannot be blank."))
        }

        val docId = UUID.nameUUIDFromBytes(normalizedDomain.toByteArray(Charsets.UTF_8)).toString()
        val now = System.currentTimeMillis()
        val monitor = LinkMonitor(
            id = docId,
            domain = normalizedDomain,
            expectedPackage = expectedPackage?.trim()?.takeIf { it.isNotEmpty() },
            expectedSha256 = expectedSha256?.trim()?.takeIf { it.isNotEmpty() },
            testUrl = testUrl.trim().ifBlank { "https://$normalizedDomain" },
            frequency = frequency,
            lastStatus = MonitorStatus.UNKNOWN,
            lastCheckedAt = null,
            updatedAt = now
        )

        val payload = hashMapOf<String, Any?>(
            "domain" to monitor.domain,
            "expectedPackage" to monitor.expectedPackage,
            "expectedSha256" to monitor.expectedSha256,
            "testUrl" to monitor.testUrl,
            "frequency" to monitor.frequency.name,
            "lastStatus" to monitor.lastStatus.name,
            "lastCheckedAt" to monitor.lastCheckedAt,
            "lastError" to null,
            "updatedAt" to monitor.updatedAt
        )

        return runCatching {
            db.collection("users")
                .document(uid)
                .collection("monitors")
                .document(docId)
                .set(payload)
                .await()
            monitor
        }
    }

    suspend fun deleteMonitor(monitorId: String): Result<Unit> {
        val uid = authSessionProvider.currentUserId ?: return Result.failure(
            IllegalStateException("Sign in required.")
        )
        val db = firestore ?: return Result.failure(
            IllegalStateException("Firestore is unavailable.")
        )
        return runCatching {
            db.collection("users")
                .document(uid)
                .collection("monitors")
                .document(monitorId)
                .delete()
                .await()
            Unit
        }
    }

    companion object {
        fun normalizeDomain(input: String): String {
            val trimmed = input.trim()
            if (trimmed.isEmpty()) return ""
            val withoutScheme = trimmed.substringAfter("://", trimmed)
            return withoutScheme.substringBefore("/").substringBefore("?").lowercase()
        }
    }
}
