package com.simdea.deeplinktester.core.billing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EntitlementStateTest {

    @Test
    fun `FREE tier has ads and no cloud or managed AI capabilities`() {
        val state = EntitlementState.FREE
        assertEquals(EntitlementTier.FREE, state.tier)
        assertFalse(state.isAdFree)
        assertFalse(state.hasManagedAi)
        assertFalse(state.hasCloudSync)
        assertFalse(state.hasScheduledMonitors)
        assertEquals(0, state.aiQuotaRemaining)
        assertFalse(state.isExpiredAt(1_000_000L))
    }

    @Test
    fun `SUPPORTER tier is ad free without cloud sync or managed AI`() {
        val state = EntitlementState.supporter(lastVerifiedAtEpochMs = 1234L)
        assertEquals(EntitlementTier.SUPPORTER, state.tier)
        assertTrue(state.isAdFree)
        assertFalse(state.hasManagedAi)
        assertFalse(state.hasCloudSync)
        assertFalse(state.hasScheduledMonitors)
        assertEquals(1234L, state.lastVerifiedAtEpochMs)
    }

    @Test
    fun `PRO tier enables all cloud features and tracks AI quota`() {
        val state = EntitlementState.pro(
            aiMonthlyQuotaUsed = 45,
            aiMonthlyQuotaLimit = 300,
            expiresAtEpochMs = 2_000_000L
        )
        assertEquals(EntitlementTier.PRO, state.tier)
        assertTrue(state.isAdFree)
        assertTrue(state.hasManagedAi)
        assertTrue(state.hasCloudSync)
        assertTrue(state.hasScheduledMonitors)
        assertEquals(255, state.aiQuotaRemaining)
        assertFalse(state.isExpiredAt(2_000_000L))
        assertTrue(state.isExpiredAt(2_000_001L))
    }

    @Test
    fun `BillingSkus maps known product IDs to expected tiers`() {
        assertEquals(EntitlementTier.SUPPORTER, BillingSkus.tierForProductId(BillingSkus.SUPPORTER_AD_FREE))
        assertEquals(EntitlementTier.PRO, BillingSkus.tierForProductId(BillingSkus.PRO_MONTHLY))
        assertEquals(EntitlementTier.PRO, BillingSkus.tierForProductId(BillingSkus.PRO_ANNUAL))
        assertNull(BillingSkus.tierForProductId("unknown_sku"))
    }
}
