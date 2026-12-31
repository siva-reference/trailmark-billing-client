package com.example.trailmark.billing.play

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class ProductDetailsParserTest : FunSpec({
    test("installment and transition details are mapped") {
        val brl = RawPhase("R$ 29,90", 29_900_000, "BRL", "P1M", 0, 1)
        val raw = TrailmarkFixtures.pro.copy(
            subscriptionOffers = listOf(
                RawSubscriptionOffer(
                    "annual-installments", null, "tok-i", emptyList(), listOf(brl),
                    installment = RawInstallment(12, 0),
                    transition = RawTransition("trailmark_pro", "monthly-autorenew", brl),
                ),
            ),
        )
        val offer = ProductDetailsParser.parse(raw).single()

        offer.installment?.commitmentPayments shouldBe 12
        offer.transition?.toPlanId shouldBe "monthly-autorenew"
    }

    test("Trailmark Pro becomes one offer per base plan and offer, prices as Play sent them") {
        val offers = ProductDetailsParser.parse(TrailmarkFixtures.pro)
        offers.size shouldBe 7
        offers.count { it.isBasePlan } shouldBe 3
        offers.single { it.offerToken == "tok-m-trial" }.phases.map { it.formattedPrice } shouldBe
            listOf("Free", "₹399.00")
        ProductDetailsParser.parse(TrailmarkFixtures.lifetime).single()
            .oneTime?.formattedPrice shouldBe "₹7,999.00"
    }

    test("a recurrence mode or currency the parser doesn't know is refused") {
        fun pro(phase: RawPhase) = TrailmarkFixtures.pro.copy(subscriptionOffers = listOf(
            RawSubscriptionOffer("p", null, "t", emptyList(), listOf(phase))))
        shouldThrow<UnparseableProductException> {
            ProductDetailsParser.parse(pro(TrailmarkFixtures.monthly.copy(recurrenceMode = 9))) }
        shouldThrow<UnparseableProductException> {
            ProductDetailsParser.parse(pro(TrailmarkFixtures.monthly.copy(currencyCode = "??"))) }
    }
})
