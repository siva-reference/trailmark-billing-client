package com.example.trailmark.paywall.price

import com.example.trailmark.billing.catalog.InstallmentTerms
import com.example.trailmark.billing.catalog.PricingPhase
import com.example.trailmark.billing.catalog.Recurrence
import com.example.trailmark.billing.money.Money
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class PricePresenterTest : FunSpec({
    val presenter = PricePresenter(EnglishPriceStrings)
    val monthly = inr("₹399", 399_000_000, "P1M", Recurrence.INFINITE)

    test("free trial, introductory price, then recurring") {
        val trial = inr("Free", 0, "P1W", Recurrence.FINITE, cycles = 1)
        val intro = inr("₹199", 199_000_000, "P1M", Recurrence.FINITE, cycles = 3)
        presenter.describe(listOf(trial, intro, monthly)) shouldBe
            "1 week free, then ₹199/month for 3 months, then ₹399/month"
    }

    test("each shape in Trailmark's catalog") {
        presenter.describe(listOf(monthly)) shouldBe "₹399/month"
        presenter.describe(listOf(
            inr("₹1,499", 1_499_000_000, "P1Y", Recurrence.FINITE, cycles = 1),
            inr("₹2,999", 2_999_000_000, "P1Y", Recurrence.INFINITE))) shouldBe
            "₹1,499 for 1 year, then ₹2,999/year"
        presenter.describe(listOf(
            inr("₹449", 449_000_000, "P1M", Recurrence.NONE))) shouldBe
            "₹449 for 1 month, doesn't renew"
        presenter.describe(listOf(monthly), InstallmentTerms(12, 0)) shouldBe
            "₹399/month, 12-payment commitment"
    }

    test("a period Play doesn't document is refused, not guessed") {
        shouldThrow<IllegalArgumentException> { Period.parse("P1Y6M") }
        shouldThrow<IllegalArgumentException> { Period.parse("") }
    }
})

private fun inr(
    formatted: String, micros: Long, period: String, recurrence: Recurrence, cycles: Int = 0,
) = PricingPhase(formatted, Money.of(micros, "INR"), period, cycles, recurrence)
