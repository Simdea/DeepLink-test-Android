package com.simdea.deeplinktester.core.billing

import kotlinx.serialization.Serializable

@Serializable
enum class EntitlementTier {
    FREE,
    SUPPORTER,
    PRO,
    TEAM
}

@Serializable
data class EntitlementState(
    val tier: EntitlementTier = EntitlementTier.FREE,
    val isAdFree: Boolean = false,
    val hasManagedAi: Boolean = false,
    val hasCloudSync: Boolean = false,
    val aiMonthlyQuotaUsed: Int = 0,
    val aiMonthlyQuotaLimit: Int = 0,
    val expiresAtEpochMs: Long? = null,
    val isGracePeriodActive: Boolean = false,
    val lastVerifiedAtEpochMs: Long? = null
) {
    val hasScheduledMonitors: Boolean
        get() = tier == EntitlementTier.PRO || tier == EntitlementTier.TEAM

    val aiQuotaRemaining: Int
        get() = (aiMonthlyQuotaLimit - aiMonthlyQuotaUsed).coerceAtLeast(0)

    fun isExpiredAt(nowEpochMs: Long): Boolean {
        val expiry = expiresAtEpochMs ?: return false
        return nowEpochMs > expiry
    }

    companion object {
        const val DEFAULT_PRO_AI_MONTHLY_LIMIT = 300
        const val DEFAULT_TEAM_AI_MONTHLY_LIMIT = 1000

        val FREE = EntitlementState(
            tier = EntitlementTier.FREE,
            isAdFree = false,
            hasManagedAi = false,
            hasCloudSync = false,
            aiMonthlyQuotaUsed = 0,
            aiMonthlyQuotaLimit = 0
        )

        fun supporter(lastVerifiedAtEpochMs: Long? = null): EntitlementState = EntitlementState(
            tier = EntitlementTier.SUPPORTER,
            isAdFree = true,
            hasManagedAi = false,
            hasCloudSync = false,
            aiMonthlyQuotaUsed = 0,
            aiMonthlyQuotaLimit = 0,
            lastVerifiedAtEpochMs = lastVerifiedAtEpochMs
        )

        fun pro(
            aiMonthlyQuotaUsed: Int = 0,
            aiMonthlyQuotaLimit: Int = DEFAULT_PRO_AI_MONTHLY_LIMIT,
            expiresAtEpochMs: Long? = null,
            isGracePeriodActive: Boolean = false,
            lastVerifiedAtEpochMs: Long? = null
        ): EntitlementState = EntitlementState(
            tier = EntitlementTier.PRO,
            isAdFree = true,
            hasManagedAi = true,
            hasCloudSync = true,
            aiMonthlyQuotaUsed = aiMonthlyQuotaUsed.coerceAtLeast(0),
            aiMonthlyQuotaLimit = aiMonthlyQuotaLimit.coerceAtLeast(0),
            expiresAtEpochMs = expiresAtEpochMs,
            isGracePeriodActive = isGracePeriodActive,
            lastVerifiedAtEpochMs = lastVerifiedAtEpochMs
        )

        fun team(
            aiMonthlyQuotaUsed: Int = 0,
            aiMonthlyQuotaLimit: Int = DEFAULT_TEAM_AI_MONTHLY_LIMIT,
            expiresAtEpochMs: Long? = null,
            isGracePeriodActive: Boolean = false,
            lastVerifiedAtEpochMs: Long? = null
        ): EntitlementState = EntitlementState(
            tier = EntitlementTier.TEAM,
            isAdFree = true,
            hasManagedAi = true,
            hasCloudSync = true,
            aiMonthlyQuotaUsed = aiMonthlyQuotaUsed.coerceAtLeast(0),
            aiMonthlyQuotaLimit = aiMonthlyQuotaLimit.coerceAtLeast(0),
            expiresAtEpochMs = expiresAtEpochMs,
            isGracePeriodActive = isGracePeriodActive,
            lastVerifiedAtEpochMs = lastVerifiedAtEpochMs
        )

        fun forTier(
            tier: EntitlementTier,
            aiMonthlyQuotaUsed: Int = 0,
            aiMonthlyQuotaLimit: Int? = null,
            expiresAtEpochMs: Long? = null,
            isGracePeriodActive: Boolean = false,
            lastVerifiedAtEpochMs: Long? = null
        ): EntitlementState = when (tier) {
            EntitlementTier.FREE -> FREE
            EntitlementTier.SUPPORTER -> supporter(lastVerifiedAtEpochMs = lastVerifiedAtEpochMs)
            EntitlementTier.PRO -> pro(
                aiMonthlyQuotaUsed = aiMonthlyQuotaUsed,
                aiMonthlyQuotaLimit = aiMonthlyQuotaLimit ?: DEFAULT_PRO_AI_MONTHLY_LIMIT,
                expiresAtEpochMs = expiresAtEpochMs,
                isGracePeriodActive = isGracePeriodActive,
                lastVerifiedAtEpochMs = lastVerifiedAtEpochMs
            )
            EntitlementTier.TEAM -> team(
                aiMonthlyQuotaUsed = aiMonthlyQuotaUsed,
                aiMonthlyQuotaLimit = aiMonthlyQuotaLimit ?: DEFAULT_TEAM_AI_MONTHLY_LIMIT,
                expiresAtEpochMs = expiresAtEpochMs,
                isGracePeriodActive = isGracePeriodActive,
                lastVerifiedAtEpochMs = lastVerifiedAtEpochMs
            )
        }
    }
}

object BillingSkus {
    const val SUPPORTER_AD_FREE = "supporter_ad_free"
    const val PRO_MONTHLY = "pro_monthly"
    const val PRO_ANNUAL = "pro_annual"

    val INAPP_SKUS: List<String> = listOf(SUPPORTER_AD_FREE)
    val SUBSCRIPTION_SKUS: List<String> = listOf(PRO_MONTHLY, PRO_ANNUAL)

    fun tierForProductId(productId: String): EntitlementTier? = when (productId) {
        SUPPORTER_AD_FREE -> EntitlementTier.SUPPORTER
        PRO_MONTHLY, PRO_ANNUAL -> EntitlementTier.PRO
        else -> null
    }
}
