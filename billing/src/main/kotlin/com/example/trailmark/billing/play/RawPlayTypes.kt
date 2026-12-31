package com.example.trailmark.billing.play

import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.UnfetchedProduct

/** One pricing phase, field for field as Play returned it. */
data class RawPhase(
    val formattedPrice: String,
    val priceMicros: Long,
    val currencyCode: String,
    val billingPeriod: String,
    val billingCycleCount: Int,
    val recurrenceMode: Int,
)

data class RawInstallment(val commitmentPayments: Int, val subsequentCommitmentPayments: Int)

data class RawTransition(
    val toProductId: String, val toBasePlanId: String, val phase: RawPhase)

data class RawSubscriptionOffer(
    val basePlanId: String,
    val offerId: String?,
    val offerToken: String,
    val tags: List<String>,
    val phases: List<RawPhase>,
    val installment: RawInstallment? = null,
    val transition: RawTransition? = null,
)

data class RawOneTimeOffer(
    val purchaseOptionId: String,
    val offerId: String?,
    val offerToken: String,
    val tags: List<String>,
    val formattedPrice: String,
    val priceMicros: Long,
    val currencyCode: String,
    val fullPriceMicros: Long? = null,
    val preorderReleaseMillis: Long? = null,
)

data class RawProduct(
    val productId: String,
    val productType: String,
    val subscriptionOffers: List<RawSubscriptionOffer>,
    val oneTimeOffers: List<RawOneTimeOffer>,
    /** The Play object itself, which BillingFlowParams needs. Null in tests. */
    val details: ProductDetails? = null,
)

data class RawPurchase(
    val purchaseToken: String,
    val orderId: String?,
    val purchaseState: Int,
    val purchaseTimeMillis: Long,
    val isAcknowledged: Boolean,
    val isSuspended: Boolean,
    val items: List<RawPurchaseItem>,
    val obfuscatedAccountId: String?,
    val obfuscatedProfileId: String?,
)

/** What one product query returned, copied out of Play's objects. */
data class RawQueryResult(val products: List<RawProduct>, val unfetched: List<RawUnfetched>)

data class RawUnfetched(val productId: String, val productType: String, val statusCode: Int)

data class RawPurchaseItem(
    val productId: String, val quantity: Int, val autoRenewing: Boolean?)

// ---- Play adapters: the only code in this file that touches Play types ----

internal fun ProductDetails.toRaw(): RawProduct = RawProduct(
    productId = productId,
    productType = productType,
    subscriptionOffers = subscriptionOfferDetails.orEmpty().map { it.toRaw() },
    // The list is set only when a product has several options or offers (8.0+);
    // otherwise fall back to the single-offer getter.
    oneTimeOffers = (oneTimePurchaseOfferDetailsList
            ?: listOfNotNull(oneTimePurchaseOfferDetails))
        .map { it.toRaw() },
    details = this,
)

internal fun UnfetchedProduct.toRaw() = RawUnfetched(productId, productType, statusCode)

internal fun Purchase.toRaw() = RawPurchase(
    purchaseToken = purchaseToken,
    orderId = orderId,
    purchaseState = purchaseState,
    purchaseTimeMillis = purchaseTime,
    isAcknowledged = isAcknowledged,
    isSuspended = isSuspended,
    // Item-level details (9.2.1) replace the deprecated getProducts() and getQuantity().
    items = productsList.map {
        RawPurchaseItem(it.productId, it.quantity, it.isAutoRenewing) },
    obfuscatedAccountId = accountIdentifiers?.obfuscatedAccountId,
    obfuscatedProfileId = accountIdentifiers?.obfuscatedProfileId,
)

private fun ProductDetails.SubscriptionOfferDetails.toRaw() = RawSubscriptionOffer(
    basePlanId = basePlanId,
    offerId = offerId,
    offerToken = offerToken,
    tags = offerTags,
    phases = pricingPhases.pricingPhaseList.map { it.toRaw() },
    installment = installmentPlanDetails?.let {
        RawInstallment(it.installmentPlanCommitmentPaymentsCount,
            it.subsequentInstallmentPlanCommitmentPaymentsCount) },
    // Without a price there is nothing to tell the user about, so it is left out.
    transition = transitionPlanDetails?.let { plan ->
        plan.pricingPhase?.let {
            RawTransition(plan.productId, plan.basePlanId, it.toRaw()) } },
)

private fun ProductDetails.PricingPhase.toRaw() = RawPhase(
    formattedPrice = formattedPrice,
    priceMicros = priceAmountMicros,
    currencyCode = priceCurrencyCode,
    billingPeriod = billingPeriod,
    billingCycleCount = billingCycleCount,
    recurrenceMode = recurrenceMode,
)

private fun ProductDetails.OneTimePurchaseOfferDetails.toRaw() = RawOneTimeOffer(
    purchaseOptionId = purchaseOptionId.orEmpty(),
    offerId = offerId,
    offerToken = offerToken.orEmpty(),
    tags = offerTags.orEmpty(),
    formattedPrice = formattedPrice,
    priceMicros = priceAmountMicros,
    currencyCode = priceCurrencyCode,
    fullPriceMicros = fullPriceMicros,
    preorderReleaseMillis = preorderDetails?.preorderReleaseTimeMillis,
)
