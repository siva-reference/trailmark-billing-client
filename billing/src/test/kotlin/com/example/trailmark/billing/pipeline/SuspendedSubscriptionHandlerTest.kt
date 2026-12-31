package com.example.trailmark.billing.pipeline

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

class SuspendedSubscriptionHandlerTest : FunSpec({

    val handler = SuspendedSubscriptionHandler(packageName = "com.example.trailmark")

    test("the deep link names the subscription and the package") {
        handler.manageUrl("trailmark_pro") shouldBe
            "https://play.google.com/store/account/subscriptions?sku=trailmark_pro&" +
                "package=com.example.trailmark"
    }

    test("one notice per suspended subscription product") {
        val paused = devicePurchase("p1", acknowledged = true, suspended = true)
        handler.notices(listOf(paused, paused.copy(purchaseToken = "p2"))).map {
                it.productId } shouldContainExactly
            listOf("trailmark_pro")
    }
})
