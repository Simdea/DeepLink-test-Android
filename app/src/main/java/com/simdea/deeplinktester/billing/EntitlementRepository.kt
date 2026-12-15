package com.simdea.deeplinktester.billing

import android.app.Activity
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.Purchase
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import com.simdea.deeplinktester.ai.AiCopilotException
import com.simdea.deeplinktester.core.ai.AiEntitlementChecker
import com.simdea.deeplinktester.core.billing.BillingSkus
import com.simdea.deeplinktester.core.billing.EntitlementState
import com.simdea.deeplinktester.core.billing.EntitlementTier
import com.simdea.deeplinktester.sync.AuthSessionProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.time.YearMonth
import java.time.ZoneOffset

private val Context.entitlementDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "entitlement_cache"
)

data class CachedEntitlementRecord(
    val state: EntitlementState,
    val hasLocalSupporter: Boolean = false
)

data class RemoteEntitlementRecord(
    val tier: EntitlementTier,
    val status: String,
    val expiresAtEpochMs: Long? = null,
    val aiMonthlyQuotaUsed: Int = 0,
    val aiMonthlyQuotaLimit: Int = 0,
    val updatedAtEpochMs: Long? = null
)

data class LocalPurchaseEntitlement(
    val productIds: List<String>,
    val isPurchased: Boolean = true
)

interface EntitlementCacheStorage {
    val cachedFlow: Flow<CachedEntitlementRecord>
    suspend fun write(record: CachedEntitlementRecord)
}

interface PurchaseVerificationGateway {
    suspend fun verifyPlayPurchase(
        productId: String,
        purchaseToken: String,
        productType: String
    ): Result<RemoteEntitlementRecord>
}

data class AiQuotaConsumptionResult(
    val tier: EntitlementTier,
    val used: Int,
    val limit: Int,
    val remaining: Int,
    val monthKey: String
)

interface AiQuotaGateway {
    suspend fun consumeAiQuota(): Result<AiQuotaConsumptionResult>
}

class DataStoreEntitlementCacheStorage(
    private val context: Context
) : EntitlementCacheStorage {

    private object Keys {
        val TIER = stringPreferencesKey("tier")
        val IS_AD_FREE = booleanPreferencesKey("is_ad_free")
        val HAS_MANAGED_AI = booleanPreferencesKey("has_managed_ai")
        val HAS_CLOUD_SYNC = booleanPreferencesKey("has_cloud_sync")
        val AI_QUOTA_USED = intPreferencesKey("ai_monthly_quota_used")
        val AI_QUOTA_LIMIT = intPreferencesKey("ai_monthly_quota_limit")
        val EXPIRES_AT_MS = longPreferencesKey("expires_at_epoch_ms")
        val LAST_VERIFIED_AT_MS = longPreferencesKey("last_verified_at_epoch_ms")
        val HAS_LOCAL_SUPPORTER = booleanPreferencesKey("has_local_supporter")
    }

    override val cachedFlow: Flow<CachedEntitlementRecord> =
        context.entitlementDataStore.data.map { prefs ->
            val tierName = prefs[Keys.TIER] ?: EntitlementTier.FREE.name
            val tier = EntitlementTier.entries.firstOrNull { it.name == tierName }
                ?: EntitlementTier.FREE
            val state = EntitlementState(
                tier = tier,
                isAdFree = prefs[Keys.IS_AD_FREE] ?: false,
                hasManagedAi = prefs[Keys.HAS_MANAGED_AI] ?: false,
                hasCloudSync = prefs[Keys.HAS_CLOUD_SYNC] ?: false,
                aiMonthlyQuotaUsed = prefs[Keys.AI_QUOTA_USED] ?: 0,
                aiMonthlyQuotaLimit = prefs[Keys.AI_QUOTA_LIMIT] ?: 0,
                expiresAtEpochMs = prefs[Keys.EXPIRES_AT_MS],
                lastVerifiedAtEpochMs = prefs[Keys.LAST_VERIFIED_AT_MS]
            )
            CachedEntitlementRecord(
                state = state,
                hasLocalSupporter = prefs[Keys.HAS_LOCAL_SUPPORTER] ?: (tier == EntitlementTier.SUPPORTER)
            )
        }

    override suspend fun write(record: CachedEntitlementRecord) {
        val state = record.state
        context.entitlementDataStore.edit { prefs ->
            prefs[Keys.TIER] = state.tier.name
            prefs[Keys.IS_AD_FREE] = state.isAdFree
            prefs[Keys.HAS_MANAGED_AI] = state.hasManagedAi
            prefs[Keys.HAS_CLOUD_SYNC] = state.hasCloudSync
            prefs[Keys.AI_QUOTA_USED] = state.aiMonthlyQuotaUsed
            prefs[Keys.AI_QUOTA_LIMIT] = state.aiMonthlyQuotaLimit
            state.expiresAtEpochMs?.let { expiresAt ->
                prefs[Keys.EXPIRES_AT_MS] = expiresAt
            } ?: prefs.remove(Keys.EXPIRES_AT_MS)
            state.lastVerifiedAtEpochMs?.let { verifiedAt ->
                prefs[Keys.LAST_VERIFIED_AT_MS] = verifiedAt
            } ?: prefs.remove(Keys.LAST_VERIFIED_AT_MS)
            prefs[Keys.HAS_LOCAL_SUPPORTER] = record.hasLocalSupporter
        }
    }
}

class FirebasePurchaseVerificationGateway : PurchaseVerificationGateway {
    private val functions: FirebaseFunctions? by lazy {
        runCatching { FirebaseFunctions.getInstance() }.getOrNull()
    }

    override suspend fun verifyPlayPurchase(
        productId: String,
        purchaseToken: String,
        productType: String
    ): Result<RemoteEntitlementRecord> {
        val fn = functions ?: return Result.failure(
            IllegalStateException("Firebase Functions is unavailable.")
        )
        return runCatching {
            val payload = hashMapOf(
                "productId" to productId,
                "purchaseToken" to purchaseToken,
                "productType" to productType
            )
            val result = fn.getHttpsCallable("verifyPlayPurchase")
                .call(payload)
                .await()
            val data = result.getData() as? Map<*, *> ?: emptyMap<Any?, Any?>()
            val tierRaw = (data["tier"] as? String)?.uppercase() ?: "FREE"
            val tier = EntitlementTier.entries.firstOrNull { it.name == tierRaw }
                ?: EntitlementTier.FREE
            val expiresAt = (data["expiresAtEpochMs"] as? Number)?.toLong()
            val quotaLimit = (data["aiMonthlyQuotaLimit"] as? Number)?.toInt()
                ?: EntitlementState.forTier(tier).aiMonthlyQuotaLimit
            RemoteEntitlementRecord(
                tier = tier,
                status = (data["status"] as? String) ?: "ACTIVE",
                expiresAtEpochMs = expiresAt,
                aiMonthlyQuotaUsed = (data["aiMonthlyQuotaUsed"] as? Number)?.toInt() ?: 0,
                aiMonthlyQuotaLimit = quotaLimit,
                updatedAtEpochMs = System.currentTimeMillis()
            )
        }
    }
}

class FirebaseAiQuotaGateway : AiQuotaGateway {
    private val functions: FirebaseFunctions? by lazy {
        runCatching { FirebaseFunctions.getInstance() }.getOrNull()
    }

    override suspend fun consumeAiQuota(): Result<AiQuotaConsumptionResult> {
        val fn = functions ?: return Result.failure(
            IllegalStateException("Firebase Functions is unavailable.")
        )
        return try {
            val result = fn.getHttpsCallable("consumeAiQuota")
                .call()
                .await()
            val data = result.getData() as? Map<*, *> ?: emptyMap<Any?, Any?>()
            val tierRaw = (data["tier"] as? String)?.uppercase() ?: "PRO"
            val tier = EntitlementTier.entries.firstOrNull { it.name == tierRaw } ?: EntitlementTier.PRO
            val used = (data["used"] as? Number)?.toInt() ?: 0
            val limit = (data["limit"] as? Number)?.toInt()
                ?: EntitlementState.forTier(tier).aiMonthlyQuotaLimit
            val remaining = (data["remaining"] as? Number)?.toInt()
                ?: (limit - used).coerceAtLeast(0)
            val monthKey = (data["monthKey"] as? String).orEmpty()
            Result.success(
                AiQuotaConsumptionResult(
                    tier = tier,
                    used = used,
                    limit = limit,
                    remaining = remaining,
                    monthKey = monthKey
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: FirebaseFunctionsException) {
            when (e.code) {
                FirebaseFunctionsException.Code.RESOURCE_EXHAUSTED ->
                    Result.failure(AiCopilotException.QuotaExceededException())
                FirebaseFunctionsException.Code.PERMISSION_DENIED ->
                    Result.failure(AiCopilotException.ProEntitlementRequiredException())
                else -> Result.failure(e)
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }
}

object EntitlementResolver {
    const val OFFLINE_GRACE_WINDOW_MS: Long = 72L * 60L * 60L * 1000L

    fun resolve(
        cached: CachedEntitlementRecord?,
        localPurchases: List<LocalPurchaseEntitlement>,
        remoteEntitlement: RemoteEntitlementRecord?,
        nowEpochMs: Long = System.currentTimeMillis()
    ): EntitlementState {
        val activeSkus = localPurchases
            .filter { it.isPurchased }
            .flatMap { it.productIds }

        val hasLocalPro = activeSkus.any { it in BillingSkus.SUBSCRIPTION_SKUS }
        val hasLocalSupporter = activeSkus.contains(BillingSkus.SUPPORTER_AD_FREE) ||
            (cached?.hasLocalSupporter == true)

        val remoteActive = remoteEntitlement?.let { remote ->
            val revoked = remote.status.equals("REVOKED", ignoreCase = true) ||
                remote.status.equals("EXPIRED", ignoreCase = true)
            val expiredPastGrace = remote.expiresAtEpochMs != null &&
                nowEpochMs > remote.expiresAtEpochMs + OFFLINE_GRACE_WINDOW_MS
            !revoked && !expiredPastGrace
        } ?: false

        val remoteTier = if (remoteActive) remoteEntitlement?.tier ?: EntitlementTier.FREE else EntitlementTier.FREE
        val localTier = when {
            hasLocalPro -> EntitlementTier.PRO
            hasLocalSupporter -> EntitlementTier.SUPPORTER
            else -> EntitlementTier.FREE
        }

        // If neither Play Billing nor remote Firestore confirms Pro/Team, fall back to offline grace cache
        if (remoteTier == EntitlementTier.FREE && localTier == EntitlementTier.FREE && cached != null) {
            val cachedState = cached.state
            if (cachedState.tier == EntitlementTier.SUPPORTER) {
                return cachedState
            }
            if (cachedState.tier == EntitlementTier.PRO || cachedState.tier == EntitlementTier.TEAM) {
                val expiry = cachedState.expiresAtEpochMs
                val lastVerified = cachedState.lastVerifiedAtEpochMs
                val withinExpiryGrace = expiry != null && nowEpochMs <= expiry + OFFLINE_GRACE_WINDOW_MS
                val withinVerificationGrace = expiry == null && lastVerified != null &&
                    nowEpochMs <= lastVerified + OFFLINE_GRACE_WINDOW_MS
                if (withinExpiryGrace || withinVerificationGrace) {
                    val inGrace = expiry != null && nowEpochMs > expiry
                    return cachedState.copy(isGracePeriodActive = inGrace)
                }
            }
            return EntitlementState.FREE
        }

        val effectiveTier = maxOf(remoteTier, localTier, compareBy { it.ordinal })
        return when (effectiveTier) {
            EntitlementTier.TEAM -> {
                val expiresAt = remoteEntitlement?.expiresAtEpochMs
                EntitlementState.team(
                    aiMonthlyQuotaUsed = remoteEntitlement?.aiMonthlyQuotaUsed ?: 0,
                    aiMonthlyQuotaLimit = remoteEntitlement?.aiMonthlyQuotaLimit
                        ?: EntitlementState.DEFAULT_TEAM_AI_MONTHLY_LIMIT,
                    expiresAtEpochMs = expiresAt,
                    isGracePeriodActive = expiresAt != null && nowEpochMs > expiresAt,
                    lastVerifiedAtEpochMs = remoteEntitlement?.updatedAtEpochMs ?: nowEpochMs
                )
            }
            EntitlementTier.PRO -> {
                val expiresAt = remoteEntitlement?.expiresAtEpochMs ?: cached?.state?.expiresAtEpochMs
                val used = remoteEntitlement?.aiMonthlyQuotaUsed ?: cached?.state?.aiMonthlyQuotaUsed ?: 0
                val limit = remoteEntitlement?.aiMonthlyQuotaLimit?.takeIf { it > 0 }
                    ?: EntitlementState.DEFAULT_PRO_AI_MONTHLY_LIMIT
                EntitlementState.pro(
                    aiMonthlyQuotaUsed = used,
                    aiMonthlyQuotaLimit = limit,
                    expiresAtEpochMs = expiresAt,
                    isGracePeriodActive = expiresAt != null && nowEpochMs > expiresAt,
                    lastVerifiedAtEpochMs = remoteEntitlement?.updatedAtEpochMs ?: nowEpochMs
                )
            }
            EntitlementTier.SUPPORTER -> EntitlementState.supporter(
                lastVerifiedAtEpochMs = remoteEntitlement?.updatedAtEpochMs ?: nowEpochMs
            )
            EntitlementTier.FREE -> EntitlementState.FREE
        }
    }
}

class EntitlementRepository internal constructor(
    private val billingManager: BillingClientGateway,
    private val authSessionProvider: AuthSessionProvider,
    private val cacheStorage: EntitlementCacheStorage,
    private val verificationGateway: PurchaseVerificationGateway,
    private val scope: CoroutineScope,
    private val aiQuotaGateway: AiQuotaGateway,
    private val firestoreProvider: () -> FirebaseFirestore?
) : AiEntitlementChecker {
    constructor(
        context: Context,
        billingManager: BillingClientGateway,
        authSessionProvider: AuthSessionProvider,
        cacheStorage: EntitlementCacheStorage = DataStoreEntitlementCacheStorage(context.applicationContext),
        verificationGateway: PurchaseVerificationGateway = FirebasePurchaseVerificationGateway(),
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        aiQuotaGateway: AiQuotaGateway = FirebaseAiQuotaGateway()
    ) : this(
        billingManager = billingManager,
        authSessionProvider = authSessionProvider,
        cacheStorage = cacheStorage,
        verificationGateway = verificationGateway,
        scope = scope,
        aiQuotaGateway = aiQuotaGateway,
        firestoreProvider = {
            try {
                FirebaseFirestore.getInstance()
            } catch (_: Throwable) {
                null
            }
        }
    )

    private val firestore: FirebaseFirestore? by lazy { firestoreProvider() }

    private val _entitlementState = MutableStateFlow(EntitlementState.FREE)
    val entitlementState: StateFlow<EntitlementState> = _entitlementState.asStateFlow()

    private val _isHydrated = MutableStateFlow(false)
    val isHydrated: StateFlow<Boolean> = _isHydrated.asStateFlow()

    private val _billingMessage = MutableStateFlow<String?>(null)
    val billingMessage: StateFlow<String?> = _billingMessage.asStateFlow()

    val productOffers: StateFlow<Map<String, BillingProductOffer>>
        get() = billingManager.productOffers

    private val _remoteEntitlement = MutableStateFlow<RemoteEntitlementRecord?>(null)
    private val _cachedRecord = MutableStateFlow<CachedEntitlementRecord?>(null)
    private val _monthlyQuotaUsed = MutableStateFlow<Int?>(null)

    private var entitlementListener: ListenerRegistration? = null
    private var usageListener: ListenerRegistration? = null

    init {
        scope.launch {
            val initialCache = runCatching { cacheStorage.cachedFlow.first() }.getOrNull()
            _cachedRecord.value = initialCache
            recomputeState()
            _isHydrated.value = true

            billingManager.startConnection()
        }

        scope.launch {
            billingManager.activePurchases.collectLatest { purchases ->
                handlePurchases(purchases)
                recomputeState()
            }
        }

        scope.launch {
            billingManager.purchaseEvents.collectLatest { event ->
                when (event) {
                    is PurchaseUpdateEvent.PurchasesReceived -> {
                        handlePurchases(event.purchases)
                        recomputeState()
                    }
                    PurchaseUpdateEvent.UserCancelled -> {
                        _billingMessage.value = "Purchase cancelled."
                    }
                    is PurchaseUpdateEvent.Error -> {
                        _billingMessage.value = event.debugMessage.ifBlank {
                            "Billing error (code ${event.responseCode})."
                        }
                    }
                }
            }
        }

        scope.launch {
            authSessionProvider.currentUser.collectLatest { user ->
                attachFirestoreListeners(user?.uid)
                if (user != null) {
                    verifyActivePurchasesWithServer()
                }
            }
        }

        scope.launch {
            _remoteEntitlement.collectLatest { recomputeState() }
        }

        scope.launch {
            _monthlyQuotaUsed.collectLatest { used ->
                val currentRemote = _remoteEntitlement.value
                if (currentRemote != null && used != null) {
                    _remoteEntitlement.value = currentRemote.copy(aiMonthlyQuotaUsed = used)
                }
            }
        }
    }

    fun onAppForegrounded() {
        scope.launch {
            billingManager.refreshCatalogAndPurchases()
        }
    }

    fun launchPurchase(activity: Activity, productId: String) {
        val result = billingManager.launchPurchaseFlow(activity, productId)
        if (result.responseCode != BillingClient.BillingResponseCode.OK) {
            _billingMessage.value = result.debugMessage.ifBlank {
                "Unable to start Google Play purchase flow."
            }
        }
    }

    fun restorePurchases() {
        scope.launch {
            billingManager.refreshCatalogAndPurchases()
            verifyActivePurchasesWithServer()
            recomputeState()
            val tier = _entitlementState.value.tier
            _billingMessage.value = if (tier == EntitlementTier.FREE) {
                "No active Play purchases found for this account."
            } else {
                "Restored ${tier.name.lowercase().replaceFirstChar(Char::titlecase)} entitlement."
            }
        }
    }

    fun clearBillingMessage() {
        _billingMessage.value = null
    }

    override suspend fun isProEntitled(): Boolean {
        val state = _entitlementState.value
        return state.hasManagedAi && (state.tier == EntitlementTier.PRO || state.tier == EntitlementTier.TEAM)
    }

    override suspend fun hasRemainingCloudQuota(): Boolean {
        val state = _entitlementState.value
        if (!state.hasManagedAi) return false
        return state.aiQuotaRemaining > 0
    }

    override suspend fun recordCloudAiUsage(): Result<Unit> =
        consumeAiQuota().map { }

    suspend fun consumeAiQuota(): Result<AiQuotaConsumptionResult> {
        val currentState = _entitlementState.value
        if (!currentState.hasManagedAi) {
            return Result.failure(AiCopilotException.ProEntitlementRequiredException())
        }

        val uid = authSessionProvider.currentUserId
        if (uid != null) {
            val remoteResult = aiQuotaGateway.consumeAiQuota()
            remoteResult.onSuccess { usage ->
                applyQuotaUpdate(used = usage.used, limit = usage.limit)
            }.onFailure { err ->
                if (err is AiCopilotException.QuotaExceededException) {
                    val exhausted = maxOf(currentState.aiMonthlyQuotaUsed, currentState.aiMonthlyQuotaLimit)
                    applyQuotaUpdate(used = exhausted, limit = currentState.aiMonthlyQuotaLimit)
                }
            }
            return remoteResult
        }

        if (currentState.aiQuotaRemaining <= 0) {
            return Result.failure(AiCopilotException.QuotaExceededException())
        }
        val nextUsed = currentState.aiMonthlyQuotaUsed + 1
        val limit = currentState.aiMonthlyQuotaLimit
        applyQuotaUpdate(used = nextUsed, limit = limit)
        return Result.success(
            AiQuotaConsumptionResult(
                tier = currentState.tier,
                used = nextUsed,
                limit = limit,
                remaining = (limit - nextUsed).coerceAtLeast(0),
                monthKey = YearMonth.now(ZoneOffset.UTC).toString()
            )
        )
    }

    private suspend fun applyQuotaUpdate(used: Int, limit: Int) {
        _monthlyQuotaUsed.value = used
        _remoteEntitlement.value = _remoteEntitlement.value?.let { remote ->
            remote.copy(
                aiMonthlyQuotaUsed = used,
                aiMonthlyQuotaLimit = if (limit > 0) limit else remote.aiMonthlyQuotaLimit
            )
        }
        val updatedState = _entitlementState.value.let { state ->
            state.copy(
                aiMonthlyQuotaUsed = used.coerceAtLeast(0),
                aiMonthlyQuotaLimit = if (limit > 0) limit else state.aiMonthlyQuotaLimit
            )
        }
        _entitlementState.value = updatedState
        val updatedRecord = CachedEntitlementRecord(
            state = updatedState,
            hasLocalSupporter = _cachedRecord.value?.hasLocalSupporter
                ?: (updatedState.tier == EntitlementTier.SUPPORTER)
        )
        _cachedRecord.value = updatedRecord
        runCatching { cacheStorage.write(updatedRecord) }
    }

    private suspend fun verifyActivePurchasesWithServer() {
        handlePurchases(billingManager.activePurchases.value)
    }

    private suspend fun handlePurchases(purchases: List<Purchase>) {
        if (purchases.isEmpty()) return

        val uid = authSessionProvider.currentUserId
        for (purchase in purchases) {
            if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED) continue

            val primaryProductId = purchase.products.firstOrNull() ?: continue
            val productType = if (primaryProductId in BillingSkus.SUBSCRIPTION_SKUS) {
                BillingClient.ProductType.SUBS
            } else {
                BillingClient.ProductType.INAPP
            }

            if (uid != null) {
                val verificationResult = verificationGateway.verifyPlayPurchase(
                    productId = primaryProductId,
                    purchaseToken = purchase.purchaseToken,
                    productType = productType
                )
                verificationResult.onSuccess { remote ->
                    _remoteEntitlement.value = remote
                    authSessionProvider.refreshIdToken(forceRefresh = true)
                    billingManager.acknowledgePurchaseIfNeeded(purchase)
                }.onFailure {
                    // Offline purchase / transient server error fallback:
                    // Acknowledge locally so Google Play does not auto-refund after 3 days,
                    // while server verification will retry on next foreground/sign-in.
                    billingManager.acknowledgePurchaseIfNeeded(purchase)
                }
            } else {
                // Supporter or offline local purchase without Firebase Auth account:
                // Acknowledge locally and grant local entitlement immediately.
                billingManager.acknowledgePurchaseIfNeeded(purchase)
            }
        }
    }

    private fun attachFirestoreListeners(uid: String?) {
        entitlementListener?.remove()
        entitlementListener = null
        usageListener?.remove()
        usageListener = null

        if (uid == null) {
            _remoteEntitlement.value = null
            _monthlyQuotaUsed.value = null
            return
        }

        val db = firestore ?: return
        entitlementListener = db.collection("users")
            .document(uid)
            .collection("entitlement")
            .document("current")
            .addSnapshotListener { snapshot, _ ->
                if (snapshot != null && snapshot.exists()) {
                    _remoteEntitlement.value = snapshot.toRemoteEntitlement(_monthlyQuotaUsed.value)
                } else {
                    _remoteEntitlement.value = null
                }
            }

        val currentMonthKey = YearMonth.now(ZoneOffset.UTC).toString() // YYYY-MM
        usageListener = db.collection("users")
            .document(uid)
            .collection("usage")
            .document(currentMonthKey)
            .addSnapshotListener { snapshot, _ ->
                if (snapshot != null && snapshot.exists()) {
                    _monthlyQuotaUsed.value = snapshot.getLong("aiCalls")?.toInt() ?: 0
                }
            }
    }

    private suspend fun recomputeState() {
        val localPurchases = billingManager.activePurchases.value.map { purchase ->
            LocalPurchaseEntitlement(
                productIds = purchase.products,
                isPurchased = purchase.purchaseState == Purchase.PurchaseState.PURCHASED
            )
        }
        val resolved = EntitlementResolver.resolve(
            cached = _cachedRecord.value,
            localPurchases = localPurchases,
            remoteEntitlement = _remoteEntitlement.value
        )
        _entitlementState.value = resolved

        val hasSupporter = localPurchases.any {
            it.isPurchased && BillingSkus.SUPPORTER_AD_FREE in it.productIds
        } || resolved.tier == EntitlementTier.SUPPORTER

        val updatedRecord = CachedEntitlementRecord(
            state = resolved,
            hasLocalSupporter = hasSupporter
        )
        _cachedRecord.value = updatedRecord
        runCatching { cacheStorage.write(updatedRecord) }
    }

    private fun DocumentSnapshot.toRemoteEntitlement(latestQuotaUsed: Int?): RemoteEntitlementRecord {
        val tierName = getString("tier")?.uppercase() ?: "FREE"
        val tier = EntitlementTier.entries.firstOrNull { it.name == tierName } ?: EntitlementTier.FREE
        val status = getString("status") ?: "ACTIVE"
        val expiresAt = getLong("expiresAtEpochMs") ?: getTimestamp("expiresAt")?.toDate()?.time
        val limit = getLong("aiMonthlyQuotaLimit")?.toInt()
            ?: EntitlementState.forTier(tier).aiMonthlyQuotaLimit
        val used = latestQuotaUsed ?: getLong("aiMonthlyQuotaUsed")?.toInt() ?: 0
        val updatedAt = getTimestamp("updatedAt")?.toDate()?.time ?: System.currentTimeMillis()
        return RemoteEntitlementRecord(
            tier = tier,
            status = status,
            expiresAtEpochMs = expiresAt,
            aiMonthlyQuotaUsed = used,
            aiMonthlyQuotaLimit = limit,
            updatedAtEpochMs = updatedAt
        )
    }
}
