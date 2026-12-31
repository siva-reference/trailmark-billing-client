package com.example.trailmark.billing.catalog

import com.example.trailmark.billing.money.Money

/** Mirrors ProductDetails.RecurrenceMode without exposing the Play type. */
enum class Recurrence { INFINITE, FINITE, NONE }

/**
 * One pricing phase of a subscription offer, as a domain type. Chapter 4's
 * ProductDetailsParser fills it from ProductDetails.PricingPhase.
 */
data class PricingPhase(
    /** Play's own formatted string, e.g. "₹399.00". Displayed as is, never rebuilt. */
    val formattedPrice: String,
    val price: Money,
    /** ISO 8601 period such as "P7D", "P1W", "P1M", "P3M", "P1Y". */
    val billingPeriod: String,
    /** Number of periods for FINITE phases; Play reports 0 for INFINITE and NONE. */
    val billingCycleCount: Int,
    val recurrence: Recurrence,
) {
    val isFree: Boolean get() = price.amount.value == 0L
}

/** Present only on installment base plans (ProductDetails.InstallmentPlanDetails). */
data class InstallmentTerms(
    val commitmentPayments: Int,
    /** 0 means the plan renews without a new commitment. */
    val subsequentCommitmentPayments: Int,
)
