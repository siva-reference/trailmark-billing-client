package com.example.trailmark.billing.play

import com.android.billingclient.api.BillingClient.BillingResponseCode as Code
import com.android.billingclient.api.BillingClient.ProductType
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.UnfetchedProduct.StatusCode
import com.example.trailmark.billing.MissingProduct
import com.example.trailmark.billing.MissingReason
import com.example.trailmark.billing.ProductKind
import com.example.trailmark.billing.ProductOffer
import com.example.trailmark.billing.ProductQuery
import com.example.trailmark.billing.ProductRequest
import java.util.Locale
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One Play product query for one product type. Faked in tests. */
fun interface ProductDetailsSource {
    suspend fun query(
        type: String, productIds: List<String>): Pair<BillingResult, RawQueryResult>
}

/**
 * Product details with a short in-memory cache. Prices are never persisted: Play
 * is the only source for what this user pays today, in this country and currency.
 */
class ProductRepository(
    private val source: ProductDetailsSource,
    private val ttl: Duration = 5.minutes,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val locale: () -> Locale = { Locale.getDefault() },
) {
    private val mutex = Mutex()
    private val cache = mutableMapOf<String, Entry>() // guarded by mutex

    private inner class Entry(
        val raw: RawProduct,
        val offers: List<ProductOffer>,
        val fetchedAt: TimeMark,
        val locale: Locale,
    ) {
        /** Formatted prices depend on the locale, so another locale makes it stale. */
        fun isFresh(maxAge: Duration = ttl): Boolean =
            fetchedAt.elapsedNow() < maxAge && locale == this@ProductRepository.locale()
    }

    /**
     * Serves fresh cache entries and queries Play for the rest, one call per product
     * type. Returns the first failed result, if any, with whatever was fetched.
     */
    suspend fun query(
        requests: List<ProductRequest>,
    ): Pair<BillingResult, ProductQuery> = mutex.withLock {
        val stale = requests.distinct().filter { cache[it.productId]?.isFresh() != true }
        val missing = mutableListOf<MissingProduct>()
        var failure: BillingResult? = null

        for ((kind, group) in stale.groupBy { it.kind }) {
            // One type per call: SUBS and INAPP products are queried
            // separately.
            val (result, fetched) = source.query(kind.playType, group.map { it.productId })
            if (result.responseCode != Code.OK) {
                failure = failure ?: result
                continue
            }
            for (raw in fetched.products) {
                try {
                    cache[raw.productId] = Entry(raw, ProductDetailsParser.parse(raw),
                        timeSource.markNow(), locale())
                } catch (e: UnparseableProductException) {
                    cache.remove(raw.productId)
                    missing += MissingProduct(
                        raw.productId, kind, MissingReason.UNPARSEABLE)
                }
            }
            fetched.unfetched.forEach {
                cache.remove(it.productId)
                missing += MissingProduct(it.productId, kind, it.statusCode.toReason())
            }
        }

        val offers = requests.distinct().flatMap { cache[it.productId]?.offers.orEmpty() }
        (failure ?: ok()) to ProductQuery(offers, missing)
    }

    /**
     * The Play snapshot of [offer]'s product, no older than [maxAge], with the same plan
     * and offer in it. Matched by ID, not token: a new query may bring a new token. Null
     * when Play no longer returns the offer to this user, or can't be asked.
     */
    suspend fun current(
        offer: ProductOffer, maxAge: Duration): Pair<RawProduct, ProductOffer>? {
        mutex.withLock {
            if (cache[offer.productId]?.isFresh(maxAge) != true) cache.remove(offer.productId)
        }
        query(listOf(ProductRequest(offer.productId, offer.kind)))
        return mutex.withLock {
            val entry = cache[offer.productId] ?: return@withLock null
            entry.offers
                .firstOrNull { it.planId == offer.planId && it.offerId == offer.offerId }
                ?.let { entry.raw to it }
        }
    }

    suspend fun invalidate() = mutex.withLock { cache.clear() }
}

private fun ok(): BillingResult = BillingResult.newBuilder().setResponseCode(Code.OK).build()

internal val ProductKind.playType: String
    get() = when (this) {
        ProductKind.SUBSCRIPTION -> ProductType.SUBS
        ProductKind.ONE_TIME -> ProductType.INAPP
    }

/** Table 4.1. */
private fun Int.toReason(): MissingReason = when (this) {
    StatusCode.INVALID_PRODUCT_ID_FORMAT -> MissingReason.INVALID_PRODUCT_ID
    StatusCode.PRODUCT_NOT_FOUND -> MissingReason.NOT_FOUND
    StatusCode.NO_ELIGIBLE_OFFER -> MissingReason.NO_ELIGIBLE_OFFER
    StatusCode.NOT_ELIGIBLE_FOR_CROSS_SELL -> MissingReason.NOT_ELIGIBLE_FOR_CROSS_SELL
    else -> MissingReason.UNKNOWN
}
