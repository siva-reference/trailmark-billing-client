package com.example.trailmark.paywall.offers

import com.example.trailmark.billing.ProductKind
import com.example.trailmark.billing.ProductOffer
import com.example.trailmark.billing.catalog.PricingPhase
import com.example.trailmark.billing.catalog.Recurrence
import com.example.trailmark.billing.money.Money
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

private fun phase(rupees: Double, period: String, recurrence: Recurrence, cycles: Int = 0) =
    PricingPhase("₹$rupees", Money.of((rupees * 1_000_000).toLong(), "INR"), period, cycles,
        recurrence)

private val week = phase(0.0, "P1W", Recurrence.FINITE, 1)
private val month = phase(399.0, "P1M", Recurrence.INFINITE)
private val year = phase(2_999.0, "P1Y", Recurrence.INFINITE)

private fun offer(plan: String, id: String?, tags: List<String>, vararg phases: PricingPhase) =
    ProductOffer("trailmark_pro", ProductKind.SUBSCRIPTION, plan, id, "tok-$plan-$id", tags,
        phases.toList())

/** Trailmark Pro as Play returns it to a new user (Listing 4.8). */
private val pro = listOf(
    offer("monthly-autorenew", null, listOf("monthly"), month),
    offer("monthly-autorenew", "trial-7d", listOf("monthly", "trial"), week, month),
    offer("monthly-autorenew", "winback-3m", listOf("monthly", "winback"),
        phase(199.5, "P1M", Recurrence.FINITE, 3), month),
    offer("annual-autorenew", null, listOf("annual", "best-value"), year),
    offer("annual-autorenew", "trial-7d", listOf("annual", "trial"), week, year),
    offer("annual-autorenew", "intro-annual-50", listOf("annual", "intro"),
        phase(1_499.0, "P1Y", Recurrence.FINITE, 1), year),
)

private val onboarding = Placement("onboarding", setOf("trial", "intro"))
private val settings = Placement("settings", emptySet())

private fun shown(context: SelectionContext) =
    OfferSelector.select(pro, context).associate { it.planId to it.offerId }

class OfferSelectorTest : FunSpec({
    test("first-year cost counts twelve monthly charges, trial or not") {
        OfferSelector.firstYearCostMicros(pro[0]) shouldBe 12 * 399_000_000L
        OfferSelector.firstYearCostMicros(pro[1]) shouldBe 12 * 399_000_000L
        OfferSelector.firstYearCostMicros(pro[2]) shouldBe
            3 * 199_500_000L + 9 * 399_000_000L
        OfferSelector.firstYearCostMicros(pro[5]) shouldBe 1_499_000_000L
        OfferSelector.freeDays(pro[1]) shouldBe 7
    }

    test("onboarding shows the longest trial, never the win-back") {
        shown(SelectionContext(onboarding)) shouldBe
            mapOf("monthly-autorenew" to "trial-7d", "annual-autorenew" to "trial-7d")
    }

    test("the lowest-first-year rule picks the annual intro price") {
        shown(SelectionContext(onboarding, SelectionRule.LOWEST_FIRST_YEAR)) shouldBe
            mapOf("monthly-autorenew" to "trial-7d", "annual-autorenew" to "intro-annual-50")
    }

    test("a placement with no tags shows base plans only") {
        shown(SelectionContext(settings)) shouldBe
            mapOf("monthly-autorenew" to null, "annual-autorenew" to null)
    }

    test("the server can unlock the win-back, but only if Play returned it") {
        val choice = mapOf("monthly-autorenew" to "winback-3m", "annual-autorenew" to "gone")
        shown(SelectionContext(settings, serverChoice = choice)) shouldBe
            mapOf("monthly-autorenew" to "winback-3m", "annual-autorenew" to null)
    }
})
