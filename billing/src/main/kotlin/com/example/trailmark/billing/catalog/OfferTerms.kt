package com.example.trailmark.billing.catalog

import com.example.trailmark.billing.money.Money
import java.time.Instant

/** The price of a one-time purchase option or offer. */
data class OneTimeTerms(
    /** Play's own formatted string. Displayed as is, never rebuilt. */
    val formattedPrice: String,
    val price: Money,
    /** The undiscounted price, when the offer is a discount; null otherwise. */
    val fullPrice: Money? = null,
    /** Set for pre-order offers: the purchase stays PENDING until this instant (8.1). */
    val preorderReleaseAt: Instant? = null,
)

/**
 * The plan a subscription offer moves to later, e.g. a student plan to the
 * standard plan (9.2.1).
 */
data class TransitionTerms(
    val toProductId: String,
    val toPlanId: String,
    val phase: PricingPhase,
)
