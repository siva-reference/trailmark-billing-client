package com.example.trailmark.billing.play

import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.QueryProductDetailsParams
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * The callback API, wrapped by hand. The 8.0+ callback signature is documented,
 * so this file depends on nothing that might differ in billing-ktx.
 */
class PlayProductDetailsSource(private val client: BillingClient) : ProductDetailsSource {

    override suspend fun query(
        type: String,
        productIds: List<String>,
    ): Pair<BillingResult, RawQueryResult> {
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(
                productIds.map {
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(it)
                        .setProductType(type)
                        .build()
                },
            )
            .build()

        return suspendCancellableCoroutine { cont ->
            client.queryProductDetailsAsync(params) { result, details ->
                // Snapshot on the callback thread: cheap getter calls, no parsing.
                val raw = RawQueryResult(
                    products = details?.productDetailsList.orEmpty().map { it.toRaw() },
                    unfetched = details?.unfetchedProductList.orEmpty().map { it.toRaw() },
                )
                if (cont.isActive) cont.resume(result to raw)
            }
        }
    }
}
