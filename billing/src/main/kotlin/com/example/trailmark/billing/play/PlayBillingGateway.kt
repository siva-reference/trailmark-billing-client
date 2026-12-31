package com.example.trailmark.billing.play

import android.app.Activity
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.FeatureType
import com.android.billingclient.api.BillingResult
import com.example.trailmark.billing.BillingError
import com.example.trailmark.billing.BillingFeature
import com.example.trailmark.billing.BillingGateway
import com.example.trailmark.billing.BillingOutcome
import com.example.trailmark.billing.DevicePurchase
import com.example.trailmark.billing.Handling
import com.example.trailmark.billing.ObfuscatedAccount
import com.example.trailmark.billing.ProductKind
import com.example.trailmark.billing.ProductOffer
import com.example.trailmark.billing.ProductQuery
import com.example.trailmark.billing.ProductRequest
import com.example.trailmark.billing.PurchaseEvent
import com.example.trailmark.billing.logging.BillingLogger
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

class PlayBillingGateway(
    private val client: BillingClient,
    private val gate: BillingConnection,
    private val logger: BillingLogger,
    private val products: ProductRepository,
    private val launcher: PurchaseLauncher<Activity>,
    private val bus: PurchaseEventBus,
    private val purchases: PurchasesSource = PlayPurchasesSource(client),
    private val processing: CoroutineDispatcher = Dispatchers.Default,
) : BillingGateway {

    override val connection: StateFlow<ConnectionStatus> get() = gate.status

    override val purchaseEvents: Flow<PurchaseEvent> get() = bus.events

    override val purchaseInFlight: StateFlow<Boolean> get() = launcher.inFlight

    override suspend fun queryProducts(
        requests: List<ProductRequest>,
    ): BillingOutcome<ProductQuery> =
        call("queryProductDetails", RetryPolicy.InSession) { products.query(requests) }

    override suspend fun launchPurchase(
        activity: Activity,
        offer: ProductOffer,
        account: ObfuscatedAccount,
        personalized: Boolean,
    ): BillingOutcome<Unit> = launcher.launch(activity, offer, account, personalized)

    override suspend fun invalidateProducts() = products.invalidate()

    override suspend fun queryPurchases(
        kind: ProductKind,
        includeSuspended: Boolean,
    ): BillingOutcome<List<DevicePurchase>> =
        // Background policy: a sync runs without a user waiting on it.
        call("queryPurchasesAsync", RetryPolicy.Background) {
            val subs = kind == ProductKind.SUBSCRIPTION
            val (result, raw) =
                purchases.query(kind.playType, includeSuspended = subs && includeSuspended)
            result to raw.mapNotNull(PurchaseMapper::toDevicePurchase)
        }

    override suspend fun isSupported(feature: BillingFeature): BillingOutcome<Boolean> {
        val outcome = call("isFeatureSupported", RetryPolicy.InSession) {
            client.isFeatureSupported(feature.playType) to true
        }
        val error = (outcome as? BillingOutcome.Failure)?.error
        // "Not supported" is an answer. Any other failure stays a failure.
        return if (error is BillingError.FeatureNotSupported) BillingOutcome.Success(false)
            else outcome
    }

    /**
     * The one path every Play call takes: connect, run off the main thread, retry
     * only what is retryable, log, and translate to domain types.
     */
    internal suspend fun <T> call(
        operation: String,
        retry: RetryPolicy,
        block: suspend () -> Pair<BillingResult, T>,
    ): BillingOutcome<T> = withContext(processing) {
        val started = TimeSource.Monotonic.markNow()
        val setup = gate.ensureConnected(retry)
        BillingResultMapper.map(setup)?.let {
            return@withContext BillingOutcome.Failure(it) }

        var attempts = 0
        val (result, value) = retry.run(
            shouldRetry = { BillingResultMapper.map(it.first)?.handling == Handling.RETRY },
        ) { attempt ->
            attempts = attempt
            block()
        }
        gate.onCallResult(result)
        logger.operation(operation, result, started.elapsedNow(), attempts)
        when (val error = BillingResultMapper.map(result)) {
            null -> BillingOutcome.Success(value)
            else -> BillingOutcome.Failure(error)
        }
    }

    private val BillingFeature.playType: String
        get() = when (this) {
            BillingFeature.SUBSCRIPTIONS -> FeatureType.SUBSCRIPTIONS
            BillingFeature.SUBSCRIPTIONS_UPDATE -> FeatureType.SUBSCRIPTIONS_UPDATE
            BillingFeature.PRODUCT_DETAILS -> FeatureType.PRODUCT_DETAILS
            BillingFeature.IN_APP_MESSAGING -> FeatureType.IN_APP_MESSAGING
            BillingFeature.INCLUDE_SUSPENDED_SUBSCRIPTIONS ->
                FeatureType.INCLUDE_SUSPENDED_SUBSCRIPTIONS
        }
}
