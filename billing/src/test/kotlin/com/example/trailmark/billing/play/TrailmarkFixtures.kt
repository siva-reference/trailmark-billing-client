package com.example.trailmark.billing.play

import com.android.billingclient.api.BillingClient.ProductType
import com.android.billingclient.api.ProductDetails.RecurrenceMode

/**
 * Trailmark's catalog (Table 2.3) as Play would return it to a new user in India,
 * written by hand as snapshots. Replace these with values logged from real
 * ProductDetails on a license-tester device (Exercise 5); tokens are placeholders.
 */
object TrailmarkFixtures {
    val freeWeek = inr("Free", 0, "P1W", RecurrenceMode.FINITE_RECURRING, cycles = 1)
    val monthly = inr("₹399.00", 399, "P1M", RecurrenceMode.INFINITE_RECURRING)
    val annual = inr("₹2,999.00", 2_999, "P1Y", RecurrenceMode.INFINITE_RECURRING)

    val pro = RawProduct(
        productId = "trailmark_pro",
        productType = ProductType.SUBS,
        subscriptionOffers = listOf(
            RawSubscriptionOffer(
                "monthly-autorenew", null, "tok-m", listOf("monthly"), listOf(monthly)),
            RawSubscriptionOffer(
                "monthly-autorenew", "trial-7d", "tok-m-trial", listOf("monthly", "trial"),
                listOf(freeWeek, monthly),
            ),
            RawSubscriptionOffer(
                "monthly-autorenew", "winback-3m", "tok-m-wb", listOf("monthly", "winback"),
                // 50% off ₹399, as Play computes a relativeDiscount (Chapter 10).
                listOf(RawPhase("₹199.50", 199_500_000, "INR", "P1M", 3,
                    RecurrenceMode.FINITE_RECURRING), monthly),
            ),
            RawSubscriptionOffer("annual-autorenew", null, "tok-a",
                listOf("annual", "best-value"), listOf(annual)),
            RawSubscriptionOffer(
                "annual-autorenew", "trial-7d", "tok-a-trial",
                    listOf("annual", "best-value", "trial"),
                listOf(freeWeek, annual),
            ),
            RawSubscriptionOffer(
                "annual-autorenew", "intro-annual-50", "tok-a-intro",
                    listOf("annual", "best-value", "intro"),
                listOf(inr("₹1,499.00", 1_499, "P1Y", RecurrenceMode.FINITE_RECURRING,
                    cycles = 1), annual),
            ),
            RawSubscriptionOffer(
                "monthly-prepaid", null, "tok-p", listOf("monthly", "prepaid"),
                listOf(inr("₹449.00", 449, "P1M", RecurrenceMode.NON_RECURRING)),
            ),
        ),
        oneTimeOffers = emptyList(),
    )

    val lifetime = oneTime("trailmark_lifetime", "tok-life", "₹7,999.00", 7_999)
    val credits = oneTime("trailmark_credits_10", "tok-credits", "₹199.00", 199)

    private fun oneTime(id: String, token: String, formatted: String, rupees: Long) =
        RawProduct(
            productId = id,
            productType = ProductType.INAPP,
            subscriptionOffers = emptyList(),
            oneTimeOffers = listOf(RawOneTimeOffer("buy", null, token, emptyList(), formatted,
                rupees * 1_000_000, "INR")),
        )
}

private fun inr(formatted: String, rupees: Long, period: String, mode: Int, cycles: Int = 0) =
    RawPhase(formatted, rupees * 1_000_000, "INR", period, cycles, mode)
