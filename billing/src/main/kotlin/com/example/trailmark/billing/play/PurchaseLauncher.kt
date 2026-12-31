package com.example.trailmark.billing.play

import android.app.Activity
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.example.trailmark.billing.BillingError
import com.example.trailmark.billing.BillingOutcome
import com.example.trailmark.billing.ObfuscatedAccount
import com.example.trailmark.billing.ProductOffer
import com.example.trailmark.billing.PurchaseEvent
import com.example.trailmark.billing.logging.BillingLogger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Starts Play's purchase sheet on [host], on the main thread. Returns null if the host
 * can no longer show it. [H] is Activity in the app and a placeholder in JVM tests,
 * where an Activity can't be constructed.
 */
fun interface BillingFlowStarter<in H> {
    fun start(host: H, product: RawProduct, offer: ProductOffer, account: ObfuscatedAccount,
        personalized: Boolean): BillingResult?
}

/**
 * Launches one purchase at a time. The guard is set before anything else and
 * cleared by the next purchase event, a failed launch, or [stuckTimeout].
 * A launch is never retried: a retry would open a second purchase sheet.
 */
class PurchaseLauncher<H>(
    private val gate: BillingConnection,
    private val products: ProductRepository,
    private val starter: BillingFlowStarter<H>,
    private val logger: BillingLogger,
    events: Flow<PurchaseEvent>,
    private val scope: CoroutineScope,
    private val main: CoroutineDispatcher = Dispatchers.Main.immediate,
    /**
     * Products older than this are re-queried before launch; stale details
     * can fail the launch.
     */
    private val maxDetailsAge: Duration = 2.minutes,
    /**
     * Clears the guard if Play never reports an outcome, e.g. after the
     * connection dropped.
     */
    private val stuckTimeout: Duration = 10.minutes,
) {
    private val _inFlight = MutableStateFlow(false)
    val inFlight: StateFlow<Boolean> = _inFlight.asStateFlow()
    @Volatile private var watchdog: Job? = null

    init {
        // UNDISPATCHED: subscribed before the constructor returns, so no event is missed.
        scope.launch(start = CoroutineStart.UNDISPATCHED) { events.collect { release() } }
    }

    suspend fun launch(
        host: H,
        offer: ProductOffer,
        account: ObfuscatedAccount,
        personalized: Boolean,
    ): BillingOutcome<Unit> {
        // compareAndSet makes the check and the set one step, so a double tap can't
        // slip through.
        if (!_inFlight.compareAndSet(expect = false, update = true)) {
            return BillingOutcome.Failure(BillingError.PurchaseInProgress)
        }
        return try {
            launchGuarded(host, offer, account, personalized)
        } catch (e: Throwable) {
            // Cancelled (the paywall closed) or crashed before an answer: without this,
            // the buy button would stay disabled until the process died.
            release()
            throw e
        }
    }

    private suspend fun launchGuarded(
        host: H,
        offer: ProductOffer,
        account: ObfuscatedAccount,
        personalized: Boolean,
    ): BillingOutcome<Unit> {
        val started = TimeSource.Monotonic.markNow()

        val setup = gate.ensureConnected(RetryPolicy.InSession)
        BillingResultMapper.map(setup)?.let { return fail(it) }

        val (product, current) = freshSnapshot(offer)
            ?: return fail(BillingError.ItemUnavailable(
                "Offer ${offer.planId}/${offer.offerId} is no longer returned"))

        val result = withContext(main) {
                starter.start(host, product, current, account, personalized) }
            ?: return fail(
                BillingError.UserCanceled("Activity was finishing; sheet not launched"))

        gate.onCallResult(result)
        logger.operation("launchBillingFlow", result, started.elapsedNow(), attempts = 1)

        val error = BillingResultMapper.map(result)
            ?: return BillingOutcome.Success(Unit).also { armWatchdog() }
        if (error is BillingError.DeveloperError || error is BillingError.ItemUnavailable) {
            products.invalidate() // most often a stale offer token
        }
        return fail(error)
    }

    private suspend fun freshSnapshot(offer: ProductOffer): Pair<RawProduct, ProductOffer>? =
        products.current(offer, maxDetailsAge)

    private fun fail(error: BillingError): BillingOutcome<Unit> {
        release()
        return BillingOutcome.Failure(error)
    }

    private fun release() {
        watchdog?.cancel()
        watchdog = null
        _inFlight.value = false
    }

    private fun armWatchdog() {
        if (!_inFlight.value) return // the outcome arrived before the launch returned
        watchdog = scope.launch {
            delay(stuckTimeout)
            _inFlight.value = false
        }
    }
}

/** The app's starter. Everything it touches is Play's, so it holds no logic to test. */
class PlayFlowStarter(private val client: BillingClient) : BillingFlowStarter<Activity> {
    override fun start(
        host: Activity,
        product: RawProduct,
        offer: ProductOffer,
        account: ObfuscatedAccount,
        personalized: Boolean,
    ): BillingResult? {
        if (host.isFinishing || host.isDestroyed) return null
        val details = checkNotNull(product.details) { "Only tests leave details null" }
        val params = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(listOf(
                BillingFlowParams.ProductDetailsParams.newBuilder()
                    .setProductDetails(details)
                    .setOfferToken(offer.offerToken)
                    .build(),
            ))
            .setObfuscatedAccountId(account.accountId)
            .apply { account.profileId?.let { setObfuscatedProfileId(it) } }
            .setIsOfferPersonalized(personalized)
            .build()
        return client.launchBillingFlow(host, params)
    }
}
