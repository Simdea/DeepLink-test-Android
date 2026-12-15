package com.simdea.deeplinktester.billing

import com.simdea.deeplinktester.core.billing.BillingSkus
import com.simdea.deeplinktester.core.billing.EntitlementState
import com.simdea.deeplinktester.core.billing.EntitlementTier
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
}
