package com.example.trailmark.billing.pipeline

import com.example.trailmark.billing.BillingError
import com.example.trailmark.billing.DevicePurchaseState
import com.example.trailmark.billing.ProductKind
import com.example.trailmark.billing.PurchaseEvent
import com.example.trailmark.billing.logging.BillingLogger
import com.example.trailmark.billing.testing.FakeBillingGateway
import com.example.trailmark.billing.testing.FakeCall
import com.example.trailmark.entitlements.cache.EntitlementCache
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private class SyncHarness(scope: CoroutineScope, vararg answers: VerificationResult) {
    val clock = TestTimeSource()
    val gateway = FakeBillingGateway()
    val backend = FakePurchaseBackend(*answers)
    val cache = EntitlementCache(MemorySnapshotStore())
    private val processor = PurchaseProcessor(backend, gateway, cache, RecordingScheduler(),
        PurchaseCatalog.Trailmark, BillingLogger({ _, _ -> }), appVersion = "1.0")
    val sync = PurchaseSync(gateway, processor, backend, cache, scope, timeSource = clock)
}

private fun TestScope.harness(vararg answers: VerificationResult) =
    SyncHarness(backgroundScope, *answers)

class PurchaseSyncTest : FunSpec({
    test("listener events reach the processor from the moment start() returns") {
        runTest {
            val h = harness(VerificationResult.Verified(proSnapshot()))
            h.sync.start(NoLifecycle)
            // Emitted with no runCurrent() in between: the collector must already be
            // there.
            h.gateway.deliver(PurchaseEvent.Purchased(devicePurchase("t1")))
            h.gateway.deliver(PurchaseEvent.Pending(
                devicePurchase("t2", state = DevicePurchaseState.PENDING)))
            runCurrent()

            h.backend.verifyCalls.map { it.purchaseToken } shouldContainExactly listOf("t1")
        }
    }

    test("a purchase made outside the app is found by the sync") {
        runTest {
            val h = harness(verified)
            h.gateway.owns(devicePurchase("promo"), ProductKind.SUBSCRIPTION)
            h.sync.sync(SyncReason.FOREGROUND)
            h.backend.verifyCalls.map { it.purchaseToken } shouldContainExactly listOf("promo")
        }
    }

    test("foreground syncs are rate-limited, unless the last one failed") {
        runTest {
            val h = harness(verified)
            h.gateway.fails(FakeCall.QUERY_PURCHASES,
                BillingError.ServiceUnavailable("timeout"), kind = ProductKind.ONE_TIME)
            h.sync.sync(SyncReason.FOREGROUND)?.complete shouldBe false
            h.sync.sync(SyncReason.FOREGROUND)?.complete shouldBe true
            h.sync.sync(SyncReason.FOREGROUND) shouldBe null
            h.sync.sync(SyncReason.SERVER_PUSH)?.complete shouldBe true
            h.clock += 31.seconds
            h.sync.sync(SyncReason.FOREGROUND)?.complete shouldBe true
        }
    }

    test("suspended subscriptions are asked for and published, never verified") {
        runTest {
            val h = harness(verified)
            val paused = devicePurchase("p1", acknowledged = true, suspended = true)
            h.gateway.owns(paused, ProductKind.SUBSCRIPTION)
            h.sync.sync(SyncReason.FOREGROUND)

            h.sync.suspended.value shouldContainExactly listOf(paused)
            h.backend.verifyCalls.size shouldBe 0
            h.gateway.purchaseQueries.filter { it.kind == ProductKind.SUBSCRIPTION }
                .map { it.includeSuspended } shouldContainExactly listOf(true)
        }
    }
})

private object NoLifecycle : androidx.lifecycle.Lifecycle() {
    override val currentState: State get() = State.CREATED
    override fun addObserver(observer: androidx.lifecycle.LifecycleObserver) = Unit
    override fun removeObserver(observer: androidx.lifecycle.LifecycleObserver) = Unit
}
