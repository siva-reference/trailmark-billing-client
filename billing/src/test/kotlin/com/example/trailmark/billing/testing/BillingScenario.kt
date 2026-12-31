package com.example.trailmark.billing.testing

import com.example.trailmark.billing.BillingError
import com.example.trailmark.billing.BillingFeature
import com.example.trailmark.billing.DevicePurchase
import com.example.trailmark.billing.DevicePurchaseState
import com.example.trailmark.billing.MissingReason
import com.example.trailmark.billing.ProductKind
import com.example.trailmark.billing.ProductOffer
import com.example.trailmark.billing.PurchaseEvent
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@DslMarker
annotation class ScenarioDsl

/**
 * Runs [script] in [scope]. UNDISPATCHED: every step up to the first wait has happened
 * when this returns, so a test can set the scene and call the code under test at once.
 */
fun FakeBillingGateway.scenario(
    scope: CoroutineScope, script: BillingScenario.() -> Unit): Job {
    val scenario = BillingScenario(this).apply(script)
    return scope.launch(start = CoroutineStart.UNDISPATCHED) {
        scenario.steps.forEach { it() } }
}

/**
 * A script for FakeBillingGateway, written in the order things happen on a phone.
 * Steps run one after another; `later` and `wait` use the test's virtual clock, so a
 * slow card that approves after three minutes takes no real time. Steps that act on
 * "the purchase" act on the one made by the last purchase() or owns().
 */
@ScenarioDsl
class BillingScenario internal constructor(private val gateway: FakeBillingGateway) {
    internal val steps = mutableListOf<suspend () -> Unit>()
    private var currentToken: String? = null

    // ---- Connection and catalog ----
    fun connect() = step { gateway.connect() }
    fun disconnect() = step { gateway.disconnect() }
    fun connectionFails(error: BillingError) = step { gateway.connectionFails(error) }
    fun products(vararg products: FakeProduct) = step { gateway.products(*products) }
    fun missing(productId: String, kind: ProductKind, reason: MissingReason) =
        step { gateway.missing(productId, kind, reason) }
    fun unsupported(vararg features: BillingFeature) =
        step { gateway.unsupported(*features) }
    fun fails(
        call: FakeCall,
        error: BillingError,
        times: Int = 1,
        kind: ProductKind? = null,
    ) =
        step { gateway.fails(call, error, times, kind) }

    /** Suspends the script until the app calls launchPurchase. */
    fun awaitLaunch() = step { gateway.launchSignal.receive() }

    /** The user already owns it when the script starts: no listener event. */
    fun owns(
        product: FakeProduct,
        acknowledged: Boolean = true,
        offer: ProductOffer = product.offer(),
        quantity: Int = 1,
    ) = step {
        own(product.kind, gateway.newPurchase(
            product, offer, acknowledged = acknowledged, quantity = quantity))
    }

    /** The user completes Play's sheet. The listener hears about it. */
    fun purchase(
        product: FakeProduct,
        state: DevicePurchaseState = DevicePurchaseState.PURCHASED,
        offer: ProductOffer = product.offer(),
        quantity: Int = 1,
    ) = step {
        val bought = gateway.newPurchase(product, offer, state, quantity = quantity)
        own(product.kind, bought)
        report(bought)
    }

    /** The pending purchase becomes [state] on its own, [after] a delay. */
    fun later(state: DevicePurchaseState, after: Duration) = step {
        delay(after)
        replace { it.copy(state = state, orderId = it.orderId ?: gateway.orderId()) }
        report(currentPurchase().second)
    }

    /**
     * A pending payment is declined or abandoned [after] a delay: Play stops reporting
     * it. No listener event is sent; Trailmark's sync notices the purchase is gone.
     */
    fun laterCanceled(after: Duration = 3.minutes) = step {
        delay(after)
        gateway.forget(currentPurchase().second.purchaseToken)
    }

    fun userCancels() = step { gateway.deliver(PurchaseEvent.Canceled) }
    fun purchaseFails(error: BillingError) =
        step { gateway.deliver(PurchaseEvent.Failed(error)) }
    /** What Play reports once the backend has acknowledged the purchase. */
    fun acknowledged() = step { replace { it.copy(isAcknowledged = true) } }
    /** Paused, or on hold after a declined renewal (section 5.5). */
    fun suspend() = step { replace { it.copy(isSuspended = true) } }
    fun resume() = step { replace { it.copy(isSuspended = false) } }
    /** Expired, revoked or refunded: Play no longer returns it. */
    fun gone() = step { gateway.forget(currentPurchase().second.purchaseToken) }
    fun wait(duration: Duration) = step { delay(duration) }

    private fun step(block: suspend () -> Unit) { steps += block }

    private fun own(kind: ProductKind, purchase: DevicePurchase) {
        gateway.owns(purchase, kind)
        currentToken = purchase.purchaseToken
    }

    private suspend fun report(purchase: DevicePurchase) = gateway.deliver(
        if (purchase.state == DevicePurchaseState.PENDING) PurchaseEvent.Pending(purchase)
        else PurchaseEvent.Purchased(purchase))

    private fun currentPurchase(): Pair<ProductKind, DevicePurchase> {
        val token = checkNotNull(currentToken) { "No purchase() or owns() yet" }
        val kind = ProductKind.entries.first { kind ->
            gateway.owned(kind).any { it.purchaseToken == token } }
        return kind to checkNotNull(gateway.ownedPurchase(token))
    }

    private fun replace(change: (DevicePurchase) -> DevicePurchase) {
        val (kind, purchase) = currentPurchase()
        gateway.owns(change(purchase), kind)
    }
}
