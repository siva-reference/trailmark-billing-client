package com.example.trailmark.billing.play

import com.example.trailmark.billing.BillingOutcome
import com.example.trailmark.billing.DevicePurchase
import com.example.trailmark.billing.DevicePurchaseState
import com.example.trailmark.billing.pipeline.PurchaseCatalog

/**
 * ONLY FOR APPS WITHOUT A BACKEND. TRAILMARK DOES NOT USE THIS CLASS.
 *
 * Acknowledges or consumes on the device. Nothing here proves a purchase is real:
 * a patched app can call [grantLocally] for a purchase that never happened, and
 * nothing ever revokes access after a refund. Use it to ship before the backend
 * exists, and delete it the day Chapter 11's /verify goes live.
 */
class AcknowledgeFallback(
    private val gateway: PlayBillingGateway,
    private val purchases: PurchasesSource,
    private val catalog: PurchaseCatalog,
) {
    /**
     * Grants first, then completes the purchase with Play. [grantLocally] must be
     * durable and idempotent by purchase token: if consume fails after the grant,
     * the purchase comes back on the next sync and is granted again.
     */
    suspend fun complete(
        purchase: DevicePurchase,
        grantLocally: suspend (DevicePurchase) -> Unit,
    ): BillingOutcome<Unit> {
        if (purchase.state != DevicePurchaseState.PURCHASED || purchase.isSuspended) {
            // nothing to grant and nothing to acknowledge
            return BillingOutcome.Success(Unit)
        }
        grantLocally(purchase)
        val token = purchase.purchaseToken
        return when {
            // Consuming also acknowledges, and makes the product purchasable again.
            catalog.isConsumable(purchase) ->
                gateway.call("consumeAsync", RetryPolicy.Background) {
                    purchases.consume(token) to Unit }
            !purchase.isAcknowledged ->
                gateway.call("acknowledgePurchase", RetryPolicy.Background) {
                    purchases.acknowledge(token) to Unit }
            else -> BillingOutcome.Success(Unit)
        }
    }
}
