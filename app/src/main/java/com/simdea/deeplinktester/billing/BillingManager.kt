package com.simdea.deeplinktester.billing

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.PurchasesUpdatedListener
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.simdea.deeplinktester.core.billing.BillingSkus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.min

enum class BillingConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    UNAVAILABLE
}

data class BillingProductOffer(
    val productId: String,
    val productType: String,
    val title: String,
    val description: String,
    val formattedPrice: String,
    val offerToken: String? = null,
    val hasFreeTrial: Boolean = false,
    val trialPeriodLabel: String? = null
)

sealed interface PurchaseUpdateEvent {
    data class PurchasesReceived(val purchases: List<Purchase>) : PurchaseUpdateEvent
    data object UserCancelled : PurchaseUpdateEvent
    data class Error(val responseCode: Int, val debugMessage: String) : PurchaseUpdateEvent
}

interface BillingClientGateway {
    val productOffers: StateFlow<Map<String, BillingProductOffer>>
    val activePurchases: StateFlow<List<Purchase>>
    val purchaseEvents: SharedFlow<PurchaseUpdateEvent>
    val connectionState: StateFlow<BillingConnectionState>

    fun startConnection()
    suspend fun refreshCatalogAndPurchases()
    fun launchPurchaseFlow(activity: Activity, productId: String): BillingResult
    suspend fun acknowledgePurchaseIfNeeded(purchase: Purchase): BillingResult
    fun endConnection()
}

class BillingManager(
    context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) : BillingClientGateway, PurchasesUpdatedListener {

    private val appContext = context.applicationContext

    private val _connectionState = MutableStateFlow(BillingConnectionState.DISCONNECTED)
    override val connectionState: StateFlow<BillingConnectionState> = _connectionState.asStateFlow()

    private val _productDetails = MutableStateFlow<Map<String, ProductDetails>>(emptyMap())
    private val _productOffers = MutableStateFlow<Map<String, BillingProductOffer>>(emptyMap())
    override val productOffers: StateFlow<Map<String, BillingProductOffer>> = _productOffers.asStateFlow()

    private val _activePurchases = MutableStateFlow<List<Purchase>>(emptyList())
    override val activePurchases: StateFlow<List<Purchase>> = _activePurchases.asStateFlow()

    private val _purchaseEvents = MutableSharedFlow<PurchaseUpdateEvent>(extraBufferCapacity = 16)
    override val purchaseEvents: SharedFlow<PurchaseUpdateEvent> = _purchaseEvents.asSharedFlow()

    private var reconnectAttempt = 0
    private var reconnectJob: Job? = null

    private val billingClient: BillingClient = BillingClient.newBuilder(appContext)
        .setListener(this)
        .enablePendingPurchases(
            PendingPurchasesParams.newBuilder()
                .enableOneTimeProducts()
                .build()
        )
        .enableAutoServiceReconnection()
        .build()

    override fun startConnection() {
        if (billingClient.isReady) {
            _connectionState.value = BillingConnectionState.CONNECTED
            scope.launch { refreshCatalogAndPurchases() }
            return
        }
        if (_connectionState.value == BillingConnectionState.CONNECTING) return

        _connectionState.value = BillingConnectionState.CONNECTING
        billingClient.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(billingResult: BillingResult) {
                if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    reconnectAttempt = 0
                    reconnectJob?.cancel()
                    _connectionState.value = BillingConnectionState.CONNECTED
                    scope.launch { refreshCatalogAndPurchases() }
                } else if (billingResult.responseCode == BillingClient.BillingResponseCode.BILLING_UNAVAILABLE) {
                    _connectionState.value = BillingConnectionState.UNAVAILABLE
                } else {
                    _connectionState.value = BillingConnectionState.DISCONNECTED
                    scheduleReconnectWithBackoff()
                }
            }

            override fun onBillingServiceDisconnected() {
                _connectionState.value = BillingConnectionState.DISCONNECTED
                scheduleReconnectWithBackoff()
            }
        })
    }

    private fun scheduleReconnectWithBackoff() {
        if (reconnectJob?.isActive == true) return
        if (reconnectAttempt >= MAX_RECONNECT_ATTEMPTS) return

        val attempt = reconnectAttempt++
        val delayMs = min(INITIAL_BACKOFF_MS shl attempt, MAX_BACKOFF_MS)
        reconnectJob = scope.launch {
            delay(delayMs)
            startConnection()
        }
    }

    override suspend fun refreshCatalogAndPurchases() {
        if (!billingClient.isReady) {
            startConnection()
            return
        }
        queryAllProductDetails()
        queryActivePurchases()
    }

    private suspend fun queryAllProductDetails() {
        val inAppDetails = queryProductsByType(BillingSkus.INAPP_SKUS, BillingClient.ProductType.INAPP)
        val subsDetails = queryProductsByType(BillingSkus.SUBSCRIPTION_SKUS, BillingClient.ProductType.SUBS)

        val combined = (inAppDetails + subsDetails).associateBy { it.productId }
        _productDetails.value = combined
        _productOffers.value = combined.mapValues { (_, details) -> details.toOffer() }
    }

    private suspend fun queryProductsByType(
        productIds: List<String>,
        productType: String
    ): List<ProductDetails> {
        if (productIds.isEmpty() || !billingClient.isReady) return emptyList()

        val products = productIds.map { sku ->
            QueryProductDetailsParams.Product.newBuilder()
                .setProductId(sku)
                .setProductType(productType)
                .build()
        }
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(products)
            .build()

        return suspendCancellableCoroutine { cont ->
            billingClient.queryProductDetailsAsync(params) { billingResult, queryResult ->
                if (!cont.isActive) return@queryProductDetailsAsync
                if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    cont.resume(queryResult.productDetailsList)
                } else {
                    cont.resume(emptyList())
                }
            }
        }
    }

    suspend fun queryActivePurchases(): List<Purchase> {
        if (!billingClient.isReady) return emptyList()

        val inAppPurchases = queryPurchasesByType(BillingClient.ProductType.INAPP)
        val subsPurchases = queryPurchasesByType(BillingClient.ProductType.SUBS)
        val combined = (inAppPurchases + subsPurchases)
            .filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }

        _activePurchases.value = combined
        return combined
    }

    private suspend fun queryPurchasesByType(productType: String): List<Purchase> {
        if (!billingClient.isReady) return emptyList()
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(productType)
            .build()
        return suspendCancellableCoroutine { cont ->
            billingClient.queryPurchasesAsync(params) { billingResult, purchases ->
                if (!cont.isActive) return@queryPurchasesAsync
                if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                    cont.resume(purchases)
                } else {
                    cont.resume(emptyList())
                }
            }
        }
    }

    override fun launchPurchaseFlow(activity: Activity, productId: String): BillingResult {
        if (!billingClient.isReady) {
            startConnection()
            return BillingResult.newBuilder()
                .setResponseCode(BillingClient.BillingResponseCode.SERVICE_DISCONNECTED)
                .setDebugMessage("Play Billing is connecting. Please try again in a moment.")
                .build()
        }

        val details = _productDetails.value[productId]
            ?: return BillingResult.newBuilder()
                .setResponseCode(BillingClient.BillingResponseCode.ITEM_UNAVAILABLE)
                .setDebugMessage("Product $productId is not loaded from Google Play yet.")
                .build()

        val productDetailsParamsBuilder = BillingFlowParams.ProductDetailsParams.newBuilder()
            .setProductDetails(details)

        if (details.productType == BillingClient.ProductType.SUBS) {
            val selectedOffer = selectPreferredSubOffer(details)
                ?: return BillingResult.newBuilder()
                    .setResponseCode(BillingClient.BillingResponseCode.ITEM_UNAVAILABLE)
                    .setDebugMessage("No active subscription offer found for $productId.")
                    .build()
            productDetailsParamsBuilder.setOfferToken(selectedOffer.offerToken)
        }

        val flowParams = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(productDetailsParamsBuilder.build()))
            .build()

        return billingClient.launchBillingFlow(activity, flowParams)
    }

    override suspend fun acknowledgePurchaseIfNeeded(purchase: Purchase): BillingResult {
        if (purchase.purchaseState != Purchase.PurchaseState.PURCHASED || purchase.isAcknowledged) {
            return BillingResult.newBuilder()
                .setResponseCode(BillingClient.BillingResponseCode.OK)
                .build()
        }
        if (!billingClient.isReady) {
            return BillingResult.newBuilder()
                .setResponseCode(BillingClient.BillingResponseCode.SERVICE_DISCONNECTED)
                .setDebugMessage("BillingClient is not ready to acknowledge purchase.")
                .build()
        }
        val params = AcknowledgePurchaseParams.newBuilder()
            .setPurchaseToken(purchase.purchaseToken)
            .build()

        return suspendCancellableCoroutine { cont ->
            billingClient.acknowledgePurchase(params) { billingResult ->
                if (cont.isActive) {
                    cont.resume(billingResult)
                }
            }
        }
    }

    override fun onPurchasesUpdated(
        billingResult: BillingResult,
        purchases: MutableList<Purchase>?
    ) {
        when (billingResult.responseCode) {
            BillingClient.BillingResponseCode.OK -> {
                val list = purchases.orEmpty()
                if (list.isNotEmpty()) {
                    scope.launch {
                        val merged = (_activePurchases.value + list)
                            .filter { it.purchaseState == Purchase.PurchaseState.PURCHASED }
                            .distinctBy { it.purchaseToken }
                        _activePurchases.value = merged
                        _purchaseEvents.emit(PurchaseUpdateEvent.PurchasesReceived(list))
                    }
                }
            }
            BillingClient.BillingResponseCode.USER_CANCELED -> {
                scope.launch { _purchaseEvents.emit(PurchaseUpdateEvent.UserCancelled) }
            }
            else -> {
                scope.launch {
                    _purchaseEvents.emit(
                        PurchaseUpdateEvent.Error(
                            responseCode = billingResult.responseCode,
                            debugMessage = billingResult.debugMessage
                        )
                    )
                }
            }
        }
    }

    override fun endConnection() {
        reconnectJob?.cancel()
        if (billingClient.isReady) {
            billingClient.endConnection()
        }
        _connectionState.value = BillingConnectionState.DISCONNECTED
    }

    private fun selectPreferredSubOffer(
        details: ProductDetails
    ): ProductDetails.SubscriptionOfferDetails? {
        val offers = details.subscriptionOfferDetails.orEmpty()
        if (offers.isEmpty()) return null
        return offers.firstOrNull { offer ->
            offer.pricingPhases.pricingPhaseList.any { it.priceAmountMicros == 0L }
        } ?: offers.first()
    }

    private fun ProductDetails.toOffer(): BillingProductOffer {
        return if (productType == BillingClient.ProductType.INAPP) {
            val oneTime = oneTimePurchaseOfferDetails
            BillingProductOffer(
                productId = productId,
                productType = productType,
                title = title,
                description = description,
                formattedPrice = oneTime?.formattedPrice.orEmpty()
            )
        } else {
            val offer = selectPreferredSubOffer(this)
            val phases = offer?.pricingPhases?.pricingPhaseList.orEmpty()
            val freePhase = phases.firstOrNull { it.priceAmountMicros == 0L }
            val recurringPhase = phases.lastOrNull()
            BillingProductOffer(
                productId = productId,
                productType = productType,
                title = title,
                description = description,
                formattedPrice = recurringPhase?.formattedPrice.orEmpty(),
                offerToken = offer?.offerToken,
                hasFreeTrial = freePhase != null,
                trialPeriodLabel = freePhase?.billingPeriod
            )
        }
    }

    companion object {
        private const val INITIAL_BACKOFF_MS = 1_000L
        private const val MAX_BACKOFF_MS = 32_000L
        private const val MAX_RECONNECT_ATTEMPTS = 6
    }
}
