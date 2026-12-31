package com.example.trailmark.billing.testing

import com.example.trailmark.billing.ProductKind
import com.example.trailmark.billing.ProductOffer
import com.example.trailmark.billing.play.ProductDetailsParser
import com.example.trailmark.billing.play.RawProduct
import com.example.trailmark.billing.play.TrailmarkFixtures

/** A product as the fake sells it: its ID, its type and every offer Play would return. */
data class FakeProduct(
        val productId: String, val kind: ProductKind, val offers: List<ProductOffer>) {
    /**
     * The base plan or purchase option [planId], with [offerId] applied, or
     * the first offer.
     */
    fun offer(planId: String? = null, offerId: String? = null): ProductOffer =
        offers.firstOrNull { (planId == null || it.planId == planId) &&
                it.offerId == offerId }
            ?: offers.first()
}

/**
 * Trailmark's catalog for scenario tests, built from Chapter 4's hand-written Play
 * snapshots through the real parser, so a fake offer is exactly what production
 * code would have produced from ProductDetails.
 */
object FakeCatalog {
    val pro = product(TrailmarkFixtures.pro, ProductKind.SUBSCRIPTION)
    val lifetime = product(TrailmarkFixtures.lifetime, ProductKind.ONE_TIME)
    val credits = product(TrailmarkFixtures.credits, ProductKind.ONE_TIME)
    val proMonthly = pro.offer("monthly-autorenew")
    val proMonthlyTrial = pro.offer("monthly-autorenew", "trial-7d")
    val proAnnual = pro.offer("annual-autorenew")
    val proPrepaid = pro.offer("monthly-prepaid")

    val all = listOf(pro, lifetime, credits)

    private fun product(raw: RawProduct, kind: ProductKind) =
        FakeProduct(raw.productId, kind, ProductDetailsParser.parse(raw))
}
