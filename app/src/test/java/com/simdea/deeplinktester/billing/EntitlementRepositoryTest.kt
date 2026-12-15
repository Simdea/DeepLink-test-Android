package com.simdea.deeplinktester.billing

import android.app.Activity
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.Purchase
import com.simdea.deeplinktester.ai.AiCopilotException
import com.simdea.deeplinktester.core.billing.BillingSkus
import com.simdea.deeplinktester.core.billing.EntitlementState
import com.simdea.deeplinktester.core.billing.EntitlementTier
import com.simdea.deeplinktester.sync.AuthSessionProvider
import com.simdea.deeplinktester.sync.AuthUser
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EntitlementRepositoryTest {

    @Test
    fun `offline supporter cache stays ad free indefinitely without remote verification`() {
        val now = 10_000_000_000L
        val cached = CachedEntitlementRecord(
            state = EntitlementState.supporter(lastVerifiedAtEpochMs = 1_000L),
            hasLocalSupporter = true
        )

        val resolved = EntitlementResolver.resolve(
            cached = cached,
            localPurchases = emptyList(),
            remoteEntitlement = null,
            nowEpochMs = now
        )

        assertEquals(EntitlementTier.SUPPORTER, resolved.tier)
        assertTrue(resolved.isAdFree)
        assertFalse(resolved.hasCloudSync)
    }

    @Test
    fun `offline pro cache honors 72h grace window and downgrades once expired past grace`() {
        val expiry = 1_000_000_000L
        val cached = CachedEntitlementRecord(
            state = EntitlementState.pro(
                expiresAtEpochMs = expiry,
                lastVerifiedAtEpochMs = expiry - 10_000L
            ),
            hasLocalSupporter = false
        )

        val withinGrace = EntitlementResolver.resolve(
            cached = cached,
            localPurchases = emptyList(),
            remoteEntitlement = null,
            nowEpochMs = expiry + 60_000L
        )
        assertEquals(EntitlementTier.PRO, withinGrace.tier)
        assertTrue(withinGrace.isGracePeriodActive)
        assertTrue(withinGrace.hasCloudSync)

        val pastGrace = EntitlementResolver.resolve(
            cached = cached,
            localPurchases = emptyList(),
            remoteEntitlement = null,
            nowEpochMs = expiry + EntitlementResolver.OFFLINE_GRACE_WINDOW_MS + 1L
        )
        assertEquals(EntitlementTier.FREE, pastGrace.tier)
        assertFalse(pastGrace.isAdFree)
        assertFalse(pastGrace.hasCloudSync)
    }

    @Test
    fun `revoked remote subscription downgrades pro to supporter if local supporter purchase exists`() {
        val now = 5_000_000L
        val resolved = EntitlementResolver.resolve(
            cached = null,
            localPurchases = listOf(
                LocalPurchaseEntitlement(productIds = listOf(BillingSkus.SUPPORTER_AD_FREE))
            ),
            remoteEntitlement = RemoteEntitlementRecord(
                tier = EntitlementTier.PRO,
                status = "REVOKED",
                expiresAtEpochMs = now - 1000L
            ),
            nowEpochMs = now
        )

        assertEquals(EntitlementTier.SUPPORTER, resolved.tier)
        assertTrue(resolved.isAdFree)
        assertFalse(resolved.hasManagedAi)
        assertFalse(resolved.hasCloudSync)
    }

    @Test
    fun `active remote pro grants pro capabilities even when local Play purchase list is empty`() {
        val now = 5_000_000L
        val resolved = EntitlementResolver.resolve(
            cached = null,
            localPurchases = emptyList(),
            remoteEntitlement = RemoteEntitlementRecord(
                tier = EntitlementTier.PRO,
                status = "ACTIVE",
                expiresAtEpochMs = now + 86_400_000L,
                aiMonthlyQuotaUsed = 12,
                aiMonthlyQuotaLimit = 300,
                updatedAtEpochMs = now
            ),
            nowEpochMs = now
        )

        assertEquals(EntitlementTier.PRO, resolved.tier)
        assertTrue(resolved.isAdFree)
        assertTrue(resolved.hasManagedAi)
        assertTrue(resolved.hasCloudSync)
        assertEquals(12, resolved.aiMonthlyQuotaUsed)
        assertEquals(300, resolved.aiMonthlyQuotaLimit)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `EntitlementRepository bridges AiEntitlementChecker and updates quota via consumeAiQuota`() = runTest(UnconfinedTestDispatcher()) {
        val futureExpiry = System.currentTimeMillis() + 86_400_000L
        val cache = InMemoryEntitlementCacheStorage(
            CachedEntitlementRecord(
                state = EntitlementState.pro(
                    aiMonthlyQuotaUsed = 5,
                    aiMonthlyQuotaLimit = 300,
                    expiresAtEpochMs = futureExpiry,
                    lastVerifiedAtEpochMs = System.currentTimeMillis()
                )
            )
        )
        var quotaGatewayResult: Result<AiQuotaConsumptionResult> = Result.success(
            AiQuotaConsumptionResult(
                tier = EntitlementTier.PRO,
                used = 6,
                limit = 300,
                remaining = 294,
                monthKey = "2026-12"
            )
        )
        val repo = EntitlementRepository(
            billingManager = FakeBillingGateway(),
            authSessionProvider = FakeAuthSessionProvider(uid = "user-123"),
            cacheStorage = cache,
            verificationGateway = FakeVerificationGateway(),
            scope = backgroundScope,
            aiQuotaGateway = object : AiQuotaGateway {
                override suspend fun consumeAiQuota(): Result<AiQuotaConsumptionResult> = quotaGatewayResult
            },
            firestoreProvider = { null }
        )

        assertTrue(repo.isProEntitled())
        assertTrue(repo.hasRemainingCloudQuota())
        assertEquals(5, repo.entitlementState.value.aiMonthlyQuotaUsed)

        val usageResult = repo.recordCloudAiUsage()
        assertTrue(usageResult.isSuccess)
        assertEquals(6, repo.entitlementState.value.aiMonthlyQuotaUsed)
        assertEquals(6, cache.lastWritten?.state?.aiMonthlyQuotaUsed)

        quotaGatewayResult = Result.failure(AiCopilotException.QuotaExceededException())
        val exhaustedResult = repo.consumeAiQuota()
        assertTrue(exhaustedResult.isFailure)
        assertTrue(exhaustedResult.exceptionOrNull() is AiCopilotException.QuotaExceededException)
        assertFalse(repo.hasRemainingCloudQuota())
        assertEquals(300, repo.entitlementState.value.aiMonthlyQuotaUsed)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `EntitlementRepository denies cloud AI quota when user is Free`() = runTest(UnconfinedTestDispatcher()) {
        val repo = EntitlementRepository(
            billingManager = FakeBillingGateway(),
            authSessionProvider = FakeAuthSessionProvider(uid = null),
            cacheStorage = InMemoryEntitlementCacheStorage(CachedEntitlementRecord(EntitlementState.FREE)),
            verificationGateway = FakeVerificationGateway(),
            scope = backgroundScope,
            aiQuotaGateway = object : AiQuotaGateway {
                override suspend fun consumeAiQuota(): Result<AiQuotaConsumptionResult> =
                    error("Should not call server for Free tier")
            },
            firestoreProvider = { null }
        )

        assertFalse(repo.isProEntitled())
        assertFalse(repo.hasRemainingCloudQuota())
        val result = repo.consumeAiQuota()
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is AiCopilotException.ProEntitlementRequiredException)
    }

    private class InMemoryEntitlementCacheStorage(
        initial: CachedEntitlementRecord
    ) : EntitlementCacheStorage {
        private val flow = MutableStateFlow(initial)
        var lastWritten: CachedEntitlementRecord? = null
        override val cachedFlow: Flow<CachedEntitlementRecord> = flow
        override suspend fun write(record: CachedEntitlementRecord) {
            lastWritten = record
            flow.value = record
        }
    }

    private class FakeBillingGateway : BillingClientGateway {
        override val productOffers: StateFlow<Map<String, BillingProductOffer>> = MutableStateFlow(emptyMap())
        override val activePurchases: StateFlow<List<Purchase>> = MutableStateFlow(emptyList())
        override val purchaseEvents: SharedFlow<PurchaseUpdateEvent> = MutableSharedFlow()
        override val connectionState: StateFlow<BillingConnectionState> = MutableStateFlow(BillingConnectionState.DISCONNECTED)
        override fun startConnection() {}
        override suspend fun refreshCatalogAndPurchases() {}
        override fun launchPurchaseFlow(activity: Activity, productId: String): BillingResult =
            BillingResult.newBuilder().setResponseCode(0).build()
        override suspend fun acknowledgePurchaseIfNeeded(purchase: Purchase): BillingResult =
            BillingResult.newBuilder().setResponseCode(0).build()
        override fun endConnection() {}
    }

    private class FakeAuthSessionProvider(uid: String?) : AuthSessionProvider {
        override val currentUser: StateFlow<AuthUser?> = MutableStateFlow(
            uid?.let { AuthUser(uid = it, email = "test@example.com", displayName = "Test", photoUrl = null, providerIds = listOf("google.com")) }
        )
        override val currentUserId: String? = uid
        override suspend fun refreshIdToken(forceRefresh: Boolean): String? = null
    }

    private class FakeVerificationGateway : PurchaseVerificationGateway {
        override suspend fun verifyPlayPurchase(
            productId: String,
            purchaseToken: String,
            productType: String
        ): Result<RemoteEntitlementRecord> = Result.failure(IllegalStateException("unused"))
    }
}
