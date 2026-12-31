package com.example.trailmark.billing.testing

import com.example.trailmark.billing.BillingError
import com.example.trailmark.billing.BillingOutcome
import com.example.trailmark.billing.DevicePurchase
import com.example.trailmark.billing.ObfuscatedAccount
import com.example.trailmark.billing.ProductKind
import com.example.trailmark.billing.PurchaseEvent
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private val account = ObfuscatedAccount("k1.test-account")

/**
 * The fake is only useful if it behaves like PlayBillingGateway where the
 * pipeline depends on it.
 */
class FakeBillingGatewayTest : FunSpec({
    test("a scenario can wait for the app to launch the flow before the user buys") {
        runTest {
            val gateway = FakeBillingGateway()
            gateway.scenario(backgroundScope) {
                connect()
                products(FakeCatalog.pro)
                awaitLaunch()
                purchase(FakeCatalog.pro, offer = FakeCatalog.proAnnual)
            }
            val event = backgroundScope.launch { gateway.purchaseEvents.first() }
            runCurrent()
            // nothing until the tap
            gateway.owned(ProductKind.SUBSCRIPTION).shouldBeEmpty()

            gateway.launch(FakeCatalog.proAnnual, account)
            runCurrent()

            event.isCompleted shouldBe true
            val bought = gateway.owned(ProductKind.SUBSCRIPTION).single()
            bought.obfuscatedAccountId shouldBe "k1.test-account"
            bought.items.single().autoRenewing shouldBe true
            gateway.purchaseInFlight.value shouldBe false
        }
    }

    test("a second launch fails while the first is open, as in PurchaseLauncher") {
        runTest {
            val gateway = FakeBillingGateway()
            gateway.launch(FakeCatalog.proMonthly, account)
            gateway.launch(FakeCatalog.proMonthly, account) shouldBe
                BillingOutcome.Failure(BillingError.PurchaseInProgress)
            gateway.deliver(PurchaseEvent.Canceled)
            gateway.purchaseInFlight.value shouldBe false
        }
    }

    test("suspended subscriptions are returned only on request") {
        runTest {
            val gateway = FakeBillingGateway()
            gateway.scenario(backgroundScope) { owns(FakeCatalog.pro); suspend() }
            gateway.queryPurchases(ProductKind.SUBSCRIPTION) shouldBe
                BillingOutcome.Success(emptyList())
            gateway.queryPurchases(ProductKind.SUBSCRIPTION, includeSuspended = true)
                .shouldBeInstanceOf<BillingOutcome.Success<List<DevicePurchase>>>()
                .value.single().isSuspended shouldBe true
        }
    }
})
