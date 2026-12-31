package com.example.trailmark.billing.testing

import android.app.Activity
import com.example.trailmark.billing.BillingError
import com.example.trailmark.billing.BillingFeature
import com.example.trailmark.billing.BillingGateway
import com.example.trailmark.billing.BillingOutcome
import com.example.trailmark.billing.DevicePurchase
import com.example.trailmark.billing.DevicePurchaseState
import com.example.trailmark.billing.MissingProduct
import com.example.trailmark.billing.MissingReason
import com.example.trailmark.billing.ObfuscatedAccount
import com.example.trailmark.billing.ProductKind
import com.example.trailmark.billing.ProductOffer
import com.example.trailmark.billing.ProductQuery
import com.example.trailmark.billing.ProductRequest
import com.example.trailmark.billing.PurchaseEvent
import com.example.trailmark.billing.PurchasedItem
import com.example.trailmark.billing.catalog.Recurrence
import com.example.trailmark.billing.play.ConnectionStatus
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

enum class FakeCall { IS_SUPPORTED, QUERY_PRODUCTS, QUERY_PURCHASES, LAUNCH }

data class PurchaseQueryCall(val kind: ProductKind, val includeSuspended: Boolean)

/**
 * A BillingGateway with no Play behind it. Tests set its state directly or drive it
 * with a scenario (BillingScenario.kt). It keeps the promises PlayBillingGateway keeps:
 * one purchase flow at a time, offers matched by plan and offer ID, suspended
 * subscriptions only on request, events with no replay, and a dropped connection
 * that comes back on the next call (Chapter 3's automatic reconnection).
 */
class FakeBillingGateway(
    private val clock: Clock =
        Clock.fixed(Instant.parse("2026-12-20T10:00:00Z"), ZoneOffset.UTC),
) : BillingGateway {
    private class Scripted(
        val call: FakeCall, val error: BillingError, var left: Int, val kind: ProductKind?)

    private val _connection = MutableStateFlow(ConnectionStatus.CONNECTED)
    private val events = MutableSharedFlow<PurchaseEvent>(extraBufferCapacity = 64)
    private val _inFlight = MutableStateFlow(false)
    private var connectionError: BillingError? = null
    private var catalog: List<FakeProduct> = FakeCatalog.all
    private val missing = mutableListOf<MissingProduct>()
    private val unsupported = mutableSetOf<BillingFeature>()
    private val scripted = mutableListOf<Scripted>()
    private val owned = linkedMapOf<String, Pair<ProductKind, DevicePurchase>>()
    private var lastAccount: ObfuscatedAccount? = null
    private var purchasesMade = 0

    override val connection: StateFlow<ConnectionStatus> = _connection.asStateFlow()

    override val purchaseEvents: Flow<PurchaseEvent> = events.asSharedFlow()

    override val purchaseInFlight: StateFlow<Boolean> = _inFlight.asStateFlow()

    internal val launchSignal = Channel<ProductOffer>(Channel.UNLIMITED)

    // ---- What the code under test did ----
    val launches = mutableListOf<ProductOffer>()
    val purchaseQueries = mutableListOf<PurchaseQueryCall>()
    var invalidations = 0
        private set

    fun owned(kind: ProductKind): List<DevicePurchase> =
        owned.values.filter { it.first == kind }.map { it.second }
    fun ownedPurchase(purchaseToken: String): DevicePurchase? = owned[purchaseToken]?.second

    /**
     * launchPurchase without an Activity, for JVM tests. Code that needs a real
     * Activity is tested with Robolectric instead.
     */
    suspend fun launch(
        offer: ProductOffer,
        account: ObfuscatedAccount,
    ): BillingOutcome<Unit> {
        if (!_inFlight.compareAndSet(expect = false, update = true)) {
            return BillingOutcome.Failure(BillingError.PurchaseInProgress)
        }
        failure(FakeCall.LAUNCH)?.let { _inFlight.value = false; return it }
        val current = catalog.firstOrNull { it.productId == offer.productId }?.offers
            ?.firstOrNull { it.planId == offer.planId && it.offerId == offer.offerId }
        if (current == null) {
            _inFlight.value = false
            return BillingOutcome.Failure(BillingError.ItemUnavailable(
                "Offer ${offer.planId}/${offer.offerId} is no longer returned"))
        }
        lastAccount = account
        launches += current
        launchSignal.trySend(current)
        return BillingOutcome.Success(Unit)
    }

    // ---- What a test or a scenario sets ----
    fun connect() {
        connectionError = null
        _connection.value = ConnectionStatus.CONNECTED
    }

    fun disconnect() {
        _connection.value = ConnectionStatus.DISCONNECTED
    }

    /** Every call fails with [error] until [connect], like a blocked Play Store. */
    fun connectionFails(error: BillingError) {
        connectionError = error
        _connection.value = ConnectionStatus.UNAVAILABLE
    }

    fun products(vararg products: FakeProduct) { catalog = products.toList() }

    fun missing(productId: String, kind: ProductKind, reason: MissingReason) {
        catalog = catalog.filterNot { it.productId == productId }
        missing += MissingProduct(productId, kind, reason)
    }

    fun unsupported(vararg features: BillingFeature) { unsupported += features }

    fun fails(call: FakeCall, error: BillingError, times: Int = 1, kind: ProductKind? = null) {
        scripted += Scripted(call, error, times, kind)
    }

    fun owns(purchase: DevicePurchase, kind: ProductKind) {
        owned[purchase.purchaseToken] = kind to purchase
    }

    fun forget(purchaseToken: String) { owned.remove(purchaseToken) }

    /** A purchase as Play would report it. Not owned until [owns]. */
    fun newPurchase(
        product: FakeProduct,
        offer: ProductOffer = product.offer(),
        state: DevicePurchaseState = DevicePurchaseState.PURCHASED,
        acknowledged: Boolean = false,
        quantity: Int = 1,
    ): DevicePurchase {
        val n = ++purchasesMade
        return DevicePurchase(
            purchaseToken = "fake-token-$n",
            orderId = if (state == DevicePurchaseState.PENDING) null else orderId(n),
            state = state,
            items = listOf(PurchasedItem(product.productId, quantity, autoRenewing(offer))),
            purchasedAt = clock.instant(),
            isAcknowledged = acknowledged,
            isSuspended = false,
            obfuscatedAccountId = lastAccount?.accountId,
            obfuscatedProfileId = lastAccount?.profileId,
        )
    }

    internal fun orderId(n: Int = purchasesMade) = "GPA.0000-0000-0000-%05d".format(n)

    private fun autoRenewing(offer: ProductOffer): Boolean? = when (offer.kind) {
        ProductKind.ONE_TIME -> null
        ProductKind.SUBSCRIPTION -> offer.phases.last().recurrence == Recurrence.INFINITE
    }

    /** What the listener would report. Any outcome ends the purchase flow. */
    suspend fun deliver(event: PurchaseEvent) {
        _inFlight.value = false
        events.emit(event)
    }

    // ---- BillingGateway ----
    override suspend fun isSupported(feature: BillingFeature): BillingOutcome<Boolean> =
        failure(FakeCall.IS_SUPPORTED) ?: BillingOutcome.Success(feature !in unsupported)

    override suspend fun queryProducts(
        requests: List<ProductRequest>): BillingOutcome<ProductQuery> {
        failure(FakeCall.QUERY_PRODUCTS)?.let { return it }
        val found = requests.mapNotNull { request ->
            catalog.firstOrNull {
                it.productId == request.productId && it.kind == request.kind } }
        val known = found.map { it.productId }.toSet()
        return BillingOutcome.Success(ProductQuery(
            offers = found.flatMap { it.offers },
            missing = requests.filterNot { it.productId in known }.map { request ->
                missing.firstOrNull { it.productId == request.productId } ?: MissingProduct(
                    request.productId, request.kind, MissingReason.NOT_FOUND) },
        ))
    }

    override suspend fun queryPurchases(
        kind: ProductKind, includeSuspended: Boolean): BillingOutcome<List<DevicePurchase>> {
        purchaseQueries += PurchaseQueryCall(kind, includeSuspended)
        failure(FakeCall.QUERY_PURCHASES, kind)?.let { return it }
        return BillingOutcome.Success(
            owned(kind).filter { includeSuspended || !it.isSuspended })
    }

    override suspend fun launchPurchase(
        activity: Activity,
        offer: ProductOffer,
        account: ObfuscatedAccount,
        personalized: Boolean,
    ): BillingOutcome<Unit> = launch(offer, account)

    override suspend fun invalidateProducts() { invalidations++ }

    /**
     * The connection first, then a scripted failure. A dropped connection comes back on
     * the next call, as automatic reconnection does.
     */
    private fun failure(call: FakeCall, kind: ProductKind? = null): BillingOutcome.Failure? {
        connectionError?.let { return BillingOutcome.Failure(it) }
        _connection.value = ConnectionStatus.CONNECTED
        val hit = scripted.firstOrNull {
            it.call == call && (it.kind == null || it.kind == kind) } ?: return null
        if (--hit.left == 0) scripted -= hit
        if (hit.error is BillingError.ServiceDisconnected) disconnect()
        return BillingOutcome.Failure(hit.error)
    }
}
