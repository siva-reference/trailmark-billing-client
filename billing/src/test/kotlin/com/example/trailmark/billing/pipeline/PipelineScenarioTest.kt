package com.example.trailmark.billing.pipeline

import com.example.trailmark.billing.BillingError
import com.example.trailmark.billing.DevicePurchaseState.PENDING
import com.example.trailmark.billing.DevicePurchaseState.PURCHASED
import com.example.trailmark.billing.ProductKind
import com.example.trailmark.billing.logging.BillingLogger
import com.example.trailmark.billing.testing.FakeBillingGateway
import com.example.trailmark.billing.testing.FakeCall
import com.example.trailmark.billing.testing.FakeCatalog
import com.example.trailmark.billing.testing.scenario
import com.example.trailmark.entitlements.Entitlement
import com.example.trailmark.entitlements.cache.EntitlementCache
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest

private val pro = FakeCatalog.pro

/** The pipeline with a fake Play on one side and a fake backend on the other. */
private class App(scope: TestScope, vararg answers: VerificationResult) {
    val gateway = FakeBillingGateway()
    val backend = FakePurchaseBackend(*answers)
    val cache = EntitlementCache(MemorySnapshotStore())
    private val processor = PurchaseProcessor(backend, gateway, cache, RecordingScheduler(),
        PurchaseCatalog.Trailmark, BillingLogger({ _, _ -> }), appVersion = "1.0")
    val sync = PurchaseSync(gateway, processor, backend, cache, scope.backgroundScope)
    val verifiedTokens get() = backend.verifyCalls.map { it.purchaseToken }
}

class PipelineScenarioTest : FunSpec({
    test("a connection that drops during the first sync loses nothing: " +
            "the next sync verifies") {
        runTest {
            val app = App(this, verified)
            app.gateway.scenario(backgroundScope) {
                connect()
                // bought with a promo code while the app was closed
                owns(pro, acknowledged = false)
                fails(FakeCall.QUERY_PURCHASES, BillingError.ServiceDisconnected(
                    "binder died"), kind = ProductKind.SUBSCRIPTION)
            }

            app.sync.sync(SyncReason.FOREGROUND).shouldNotBeNull().failures shouldHaveSize 1
            app.backend.verifyCalls.shouldBeEmpty()

            app.sync.sync(SyncReason.FOREGROUND).shouldNotBeNull().failures.shouldBeEmpty()
            app.verifiedTokens shouldHaveSize 1
        }
    }

    test("a slow card that approves after three minutes grants once, and only then") {
        runTest {
            val app = App(this, verified)
            app.sync.start(NoProcessLifecycle)
            app.gateway.scenario(backgroundScope) {
                connect()
                products(pro)
                purchase(pro, PENDING)
                later(PURCHASED, after = 3.minutes)
            }
            advanceTimeBy(2.minutes)
            app.verifiedTokens.shouldBeEmpty()
            app.cache.entitlements() shouldBe emptySet()

            advanceTimeBy(2.minutes)
            app.verifiedTokens shouldHaveSize 1
            app.cache.entitlements() shouldBe setOf(Entitlement.Lifetime)
        }
    }
})

private object NoProcessLifecycle : androidx.lifecycle.Lifecycle() {
    override val currentState: State get() = State.CREATED
    override fun addObserver(observer: androidx.lifecycle.LifecycleObserver) = Unit
    override fun removeObserver(observer: androidx.lifecycle.LifecycleObserver) = Unit
}
