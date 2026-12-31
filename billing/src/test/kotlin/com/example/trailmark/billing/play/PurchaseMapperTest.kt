package com.example.trailmark.billing.play

import com.android.billingclient.api.BillingClient.BillingResponseCode as Code
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.Purchase.PurchaseState
import com.example.trailmark.billing.BillingError
import com.example.trailmark.billing.PurchaseEvent
import com.example.trailmark.billing.logging.BillingLogger
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private fun result(code: Int) = BillingResult.newBuilder().setResponseCode(code).build()

private fun purchase(state: Int, token: String, orderId: String? = "GPA.$token") =
    RawPurchase(token, orderId, state, 1_796_000_000_000, isAcknowledged = false,
        isSuspended = false, items = listOf(RawPurchaseItem("trailmark_credits_10", 3, null)),
        obfuscatedAccountId = null, obfuscatedProfileId = null)

class PurchaseMapperTest : FunSpec({
    test("PURCHASED and PENDING become separate events; UNSPECIFIED is dropped") {
        val events = PurchaseMapper.events(
            result(Code.OK),
            listOf(
                purchase(PurchaseState.PURCHASED, "a"),
                purchase(PurchaseState.PENDING, "b", orderId = null),
                purchase(PurchaseState.UNSPECIFIED_STATE, "c"),
            ),
        )

        events.map { it::class.simpleName } shouldContainExactly
            listOf("Purchased", "Pending")
        val pending = events[1].shouldBeInstanceOf<PurchaseEvent.Pending>().purchase
        pending.orderId shouldBe null
        pending.items.single().quantity shouldBe 3
    }

    test("the result is read before the list") {
        val bought = listOf(purchase(PurchaseState.PURCHASED, "a"))
        PurchaseMapper.events(result(Code.USER_CANCELED), bought) shouldBe
            listOf(PurchaseEvent.Canceled)
        PurchaseMapper.events(result(Code.ITEM_ALREADY_OWNED), bought).single()
            .shouldBeInstanceOf<PurchaseEvent.Failed>()
            .error.shouldBeInstanceOf<BillingError.ItemAlreadyOwned>()
        PurchaseMapper.events(result(Code.OK), emptyList()).single()
            .shouldBeInstanceOf<PurchaseEvent.Failed>()
            .error.shouldBeInstanceOf<BillingError.Unknown>()
    }

    test("the bus keeps Play's order and never replays to a late subscriber") {
        runTest {
            val bus = PurchaseEventBus(backgroundScope, BillingLogger({ _, _ -> }))
            val seen = mutableListOf<String>()
            backgroundScope.launch {
                bus.events.collect { seen += it::class.simpleName.orEmpty() } }
            runCurrent()
            bus.deliver(result(Code.OK), listOf(purchase(PurchaseState.PENDING, "a", null)))
            bus.deliver(result(Code.OK), listOf(purchase(PurchaseState.PURCHASED, "a")))
            runCurrent()
            seen shouldContainExactly listOf("Pending", "Purchased")

            val late = mutableListOf<PurchaseEvent>()
            backgroundScope.launch { bus.events.toList(late) }
            runCurrent()
            late shouldBe emptyList()
        }
    }
})
