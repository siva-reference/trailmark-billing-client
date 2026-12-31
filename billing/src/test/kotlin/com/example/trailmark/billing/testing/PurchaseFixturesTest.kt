package com.example.trailmark.billing.testing

import com.android.billingclient.api.Purchase.PurchaseState
import com.example.trailmark.billing.DevicePurchaseState
import com.example.trailmark.billing.play.PurchaseMapper
import com.example.trailmark.billing.play.toRaw
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe

/**
 * Runs against the real Play Billing Library: these tests check Chapter 4's adapter
 * (Purchase.toRaw) and mapper against Purchase objects the library itself parsed.
 */
class PurchaseFixturesTest : FunSpec({
    test("a pending purchase built from JSON reaches the app as PENDING with no order ID") {
        val raw = PurchaseFixtures.purchase("t-pending", listOf("trailmark_credits_10"),
            pending = true, quantity = 3).toRaw()

        raw.purchaseState shouldBe PurchaseState.PENDING
        val device = PurchaseMapper.toDevicePurchase(raw).shouldNotBeNull()
        device.state shouldBe DevicePurchaseState.PENDING
        device.orderId shouldBe null
        device.items.single().quantity shouldBe 3
    }

    test("a purchased, acknowledged subscription keeps its identifiers") {
        val raw = PurchaseFixtures.purchase("t-pro", listOf("trailmark_pro"),
            acknowledged = true, autoRenewing = true).toRaw()

        val device = PurchaseMapper.toDevicePurchase(raw).shouldNotBeNull()
        device.state shouldBe DevicePurchaseState.PURCHASED
        device.isAcknowledged shouldBe true
        device.orderId shouldBe "GPA.SANITIZED-t-pro"
        device.obfuscatedAccountId shouldBe "k1.SANITIZED-ACCOUNT"
        device.productIds shouldBe listOf("trailmark_pro")
    }
})
