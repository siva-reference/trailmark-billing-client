package com.example.trailmark.billing.play

import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ConsumeParams
import com.android.billingclient.api.QueryPurchasesParams
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** Play's owned-purchases calls, one suspend function each. Faked in tests. */
interface PurchasesSource {
    suspend fun query(
        type: String, includeSuspended: Boolean): Pair<BillingResult, List<RawPurchase>>
    suspend fun acknowledge(purchaseToken: String): BillingResult
    suspend fun consume(purchaseToken: String): BillingResult
}

/**
 * The callback APIs, wrapped by hand as in Listing 4.1. Cancelling the coroutine stops
 * the wait, not the request: an acknowledgement may still succeed after cancellation.
 */
class PlayPurchasesSource(private val client: BillingClient) : PurchasesSource {

    override suspend fun query(
        type: String,
        includeSuspended: Boolean,
    ): Pair<BillingResult, List<RawPurchase>> {
        val params = QueryPurchasesParams.newBuilder()
            .setProductType(type)
            .apply { if (includeSuspended) includeSuspendedSubscriptions(true) } // 8.1+
            .build()
        return suspendCancellableCoroutine { cont ->
            client.queryPurchasesAsync(params) { result, purchases ->
                val raw = purchases.orEmpty().map { it.toRaw() }
                if (cont.isActive) cont.resume(result to raw)
            }
        }
    }

    override suspend fun acknowledge(purchaseToken: String): BillingResult {
        val params = AcknowledgePurchaseParams.newBuilder().setPurchaseToken(purchaseToken)
            .build()
        return suspendCancellableCoroutine { cont ->
            client.acknowledgePurchase(params) { result ->
                if (cont.isActive) cont.resume(result) }
        }
    }

    override suspend fun consume(purchaseToken: String): BillingResult {
        val params = ConsumeParams.newBuilder().setPurchaseToken(purchaseToken).build()
        return suspendCancellableCoroutine { cont ->
            client.consumeAsync(params) { result, _ ->
                if (cont.isActive) cont.resume(result) }
        }
    }
}
