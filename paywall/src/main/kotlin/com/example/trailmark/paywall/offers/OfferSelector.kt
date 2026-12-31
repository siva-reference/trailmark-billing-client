package com.example.trailmark.paywall.offers

import com.example.trailmark.billing.ProductKind
import com.example.trailmark.billing.ProductOffer
import com.example.trailmark.billing.catalog.Recurrence
import com.example.trailmark.paywall.price.Period

/** Where a paywall is shown, and which offer tags that place accepts. */
data class Placement(val name: String, val offerTags: Set<String>)

enum class SelectionRule { LONGEST_TRIAL, LOWEST_FIRST_YEAR }

data class SelectionContext(
    val placement: Placement,
    val rule: SelectionRule = SelectionRule.LONGEST_TRIAL,
    /** Plan ID to offer ID, chosen by the server for this user. */
    val serverChoice: Map<String, String> = emptyMap(),
    /** Tags of offers only the server may unlock, such as win-back offers. */
    val serverOnlyTags: Set<String> = setOf("winback"),
)

/**
 * Picks one offer per plan from the offers Play returned. Play decides who is
 * eligible; this decides what Trailmark shows. Pure, so every rule is a unit test.
 */
object OfferSelector {
    fun select(
        offers: List<ProductOffer>,
        context: SelectionContext,
    ): List<ProductOffer> =
        offers.groupBy { it.productId to it.planId }.values.mapNotNull { plan ->
            choose(plan, context) }

    /**
     * What the first year costs, in micros, on a 360-day year of 30-day months. The
     * convention keeps monthly plans at exactly 12 charges; it is only used for ranking
     * offers of one product, which share a currency, never shown to anyone.
     */
    fun firstYearCostMicros(offer: ProductOffer): Long {
        if (offer.kind == ProductKind.ONE_TIME) return checkNotNull(offer.oneTime)
            .price.amount.value
        var remainingDays = YEAR_DAYS
        var total = 0L
        for (phase in offer.phases) {
            if (remainingDays <= 0) break
            val periodDays = Period.parse(phase.billingPeriod).days
            val fits = ceilDiv(remainingDays, periodDays)
            val charges = when (phase.recurrence) {
                Recurrence.FINITE -> minOf(phase.billingCycleCount, fits)
                Recurrence.NONE -> 1
                Recurrence.INFINITE -> fits
            }
            total = Math.addExact(
                total, Math.multiplyExact(phase.price.amount.value, charges.toLong()))
            remainingDays -= charges * periodDays
        }
        return total
    }

    private fun ceilDiv(a: Int, b: Int) = (a + b - 1) / b

    /** Days a user pays nothing at the start of the offer. */
    fun freeDays(offer: ProductOffer): Int = offer.phases.takeWhile { it.isFree }
        .sumOf { Period.parse(it.billingPeriod).days * it.billingCycleCount.coerceAtLeast(1) }

    private fun choose(plan: List<ProductOffer>, context: SelectionContext): ProductOffer? {
        // 1. The server's choice wins, if Play still returns that offer to this user.
        context.serverChoice[plan.first().planId]
            ?.let { chosen -> plan.firstOrNull { it.offerId == chosen } }
            ?.let { return it }

        // 2. Base plans always qualify; offers need a placement tag and no server-only tag.
        val candidates = plan.filter { offer ->
            offer.isBasePlan || (
                offer.tags.any { it in context.placement.offerTags } &&
                    offer.tags.none { it in context.serverOnlyTags })
        }

        // 3. Rank by the business rule; equal offers fall back to the base plan, then ID.
        val rule = when (context.rule) {
            SelectionRule.LONGEST_TRIAL -> compareByDescending(::freeDays)
                .thenBy(::firstYearCostMicros)
            SelectionRule.LOWEST_FIRST_YEAR -> compareBy(::firstYearCostMicros)
                .thenByDescending(::freeDays)
        }
        return candidates.minWithOrNull(
            rule.thenByDescending { it.isBasePlan }.thenBy { it.offerId.orEmpty() })
    }

    private const val YEAR_DAYS = 360
}
