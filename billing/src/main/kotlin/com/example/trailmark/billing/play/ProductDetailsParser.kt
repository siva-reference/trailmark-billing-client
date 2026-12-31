package com.example.trailmark.billing.play

import com.android.billingclient.api.BillingClient.ProductType
import com.android.billingclient.api.ProductDetails.RecurrenceMode
import com.example.trailmark.billing.ProductKind
import com.example.trailmark.billing.ProductOffer
import com.example.trailmark.billing.catalog.InstallmentTerms
import com.example.trailmark.billing.catalog.OneTimeTerms
import com.example.trailmark.billing.catalog.PricingPhase
import com.example.trailmark.billing.catalog.Recurrence
import com.example.trailmark.billing.catalog.TransitionTerms
import com.example.trailmark.billing.money.Money
import java.time.Instant

/** Thrown when Play returns a shape the parser doesn't understand. */
class UnparseableProductException(productId: String, reason: String) :
    IllegalArgumentException("Product '$productId': $reason")

/**
 * Turns one product's snapshot into domain offers, one per base plan or offer
 * (subscriptions) or per purchase option or offer (one-time products).
 * Pure: no Play calls, no clock, no I/O.
 */
object ProductDetailsParser {
    fun parse(raw: RawProduct): List<ProductOffer> = when (raw.productType) {
        ProductType.SUBS -> raw.subscriptionOffers.map { subscription(raw.productId, it) }
        ProductType.INAPP -> raw.oneTimeOffers.map { oneTime(raw.productId, it) }
        else -> throw UnparseableProductException(
            raw.productId, "unknown product type '${raw.productType}'")
    }

    private fun oneTime(productId: String, offer: RawOneTimeOffer): ProductOffer =
            ProductOffer(
        productId = productId,
        kind = ProductKind.ONE_TIME,
        planId = offer.purchaseOptionId,
        offerId = offer.offerId,
        offerToken = offer.offerToken,
        tags = offer.tags,
        phases = emptyList(),
        oneTime = OneTimeTerms(
            formattedPrice = offer.formattedPrice,
            price = money(productId, offer.priceMicros, offer.currencyCode),
            fullPrice = offer.fullPriceMicros?.let {
                money(productId, it, offer.currencyCode) },
            preorderReleaseAt = offer.preorderReleaseMillis?.let(Instant::ofEpochMilli),
        ),
    )

    private fun subscription(productId: String, offer: RawSubscriptionOffer): ProductOffer {
        if (offer.phases.isEmpty())
            throw UnparseableProductException(productId, "an offer with no pricing phases")
        return ProductOffer(
            productId = productId,
            kind = ProductKind.SUBSCRIPTION,
            planId = offer.basePlanId,
            offerId = offer.offerId,
            offerToken = offer.offerToken,
            tags = offer.tags,
            phases = offer.phases.map { phase(productId, it) },
            installment = offer.installment?.let {
                InstallmentTerms(it.commitmentPayments, it.subsequentCommitmentPayments) },
            transition = offer.transition?.let {
                TransitionTerms(
                    it.toProductId, it.toBasePlanId, phase(productId, it.phase)) },
        )
    }

    private fun phase(productId: String, raw: RawPhase) = PricingPhase(
        formattedPrice = raw.formattedPrice,
        price = money(productId, raw.priceMicros, raw.currencyCode),
        billingPeriod = raw.billingPeriod,
        billingCycleCount = raw.billingCycleCount,
        recurrence = when (raw.recurrenceMode) {
            RecurrenceMode.INFINITE_RECURRING -> Recurrence.INFINITE
            RecurrenceMode.FINITE_RECURRING -> Recurrence.FINITE
            RecurrenceMode.NON_RECURRING -> Recurrence.NONE
            else -> throw UnparseableProductException(
                productId, "unknown recurrence mode ${raw.recurrenceMode}")
        },
    )

    private fun money(productId: String, micros: Long, currencyCode: String): Money = try {
        Money.of(micros, currencyCode)
    } catch (e: IllegalArgumentException) {
        throw UnparseableProductException(productId, "unknown currency '$currencyCode'")
    }
}
