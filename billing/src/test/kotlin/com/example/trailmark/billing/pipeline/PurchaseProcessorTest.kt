package com.example.trailmark.billing.pipeline

import com.example.trailmark.billing.DevicePurchase
import com.example.trailmark.billing.DevicePurchaseState
import com.example.trailmark.billing.logging.BillingLogger
import com.example.trailmark.billing.testing.FakeBillingGateway
import com.example.trailmark.entitlements.Entitlement
import com.example.trailmark.entitlements.cache.EntitlementCache
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

private class Pipeline(vararg answers: VerificationResult) {
    val backend = FakePurchaseBackend(*answers)
    val gateway = FakeBillingGateway()
    val scheduler = RecordingScheduler()
    val cache = EntitlementCache(MemorySnapshotStore())
    val processor = PurchaseProcessor(backend, gateway, cache, scheduler,
        PurchaseCatalog.Trailmark, BillingLogger({ _, _ -> }), appVersion = "1.0")

    suspend fun outcome(
        purchase: DevicePurchase, source: PurchaseSource = PurchaseSource.SYNC) =
        processor.process(purchase, source)
}

class PurchaseProcessorTest : FunSpec({
    test("the same token from the listener and a sync at once is verified exactly once") {
        runTest {
            val p = Pipeline(verified)
            p.backend.gate = CompletableDeferred() // hold the first call open

            val fromListener =
                async { p.processor.process(devicePurchase("t1"), PurchaseSource.LISTENER) }
            val fromSync =
                async { p.processor.process(devicePurchase("t1"), PurchaseSource.SYNC) }
            runCurrent()
            p.backend.gate!!.complete(Unit)

            listOf(fromListener.await(), fromSync.await()).map {
                    it::class.simpleName } shouldContainExactlyInAnyOrder
                listOf("Granted", "AlreadyProcessed")
            p.backend.verifyCalls.size shouldBe 1
        }
    }

    test("a grant is cached, drops stale offers and cancels the write-ahead job") {
        runTest {
            val p = Pipeline(verified)
            p.outcome(devicePurchase("t1")) shouldBe ProcessingOutcome.Granted(proSnapshot())
            p.cache.entitlements() shouldBe setOf(Entitlement.Lifetime)
            p.gateway.invalidations shouldBe 1
            p.scheduler.scheduled shouldBe listOf("t1")
            p.scheduler.cancelled shouldBe listOf("t1")
        }
    }

    test("no answer, or a crash in the client, is a deferral and keeps the job queued") {
        runTest {
            val p = Pipeline(VerificationResult.Unavailable("http 503"))
            p.outcome(devicePurchase("t1")) shouldBe ProcessingOutcome.Deferred("http 503")
            p.backend.throws = IllegalStateException("bug")
            p.outcome(devicePurchase("t2")) shouldBe
                ProcessingOutcome.Deferred("IllegalStateException")
            p.scheduler.cancelled shouldBe emptyList()
        }
    }

    test("Table 5.2: what is asked, and what isn't") {
        runTest {
            val p = Pipeline(verified)
            p.outcome(devicePurchase("sub", acknowledged = true)) shouldBe
                ProcessingOutcome.AlreadyProcessed
            p.outcome(devicePurchase("pend", state = DevicePurchaseState.PENDING)) shouldBe
                ProcessingOutcome.AwaitingPayment
            p.outcome(devicePurchase("held", acknowledged = true, suspended = true)) shouldBe
                ProcessingOutcome.Suspended
            p.backend.verifyCalls.size shouldBe 0

            // still owned means not consumed: ask every time, without a new job
            val credits =
                devicePurchase("c", productId = "trailmark_credits_10", acknowledged = true)
            p.outcome(credits)
            p.outcome(credits)
            p.outcome(devicePurchase("sub", acknowledged = true), PurchaseSource.RESTORE)
            p.backend.verifyCalls.map { it.purchaseToken } shouldBe listOf("c", "c", "sub")
            p.scheduler.scheduled shouldBe emptyList()
        }
    }

    test("the worker never cancels the job it runs in") {
        runTest {
            val p = Pipeline(VerificationResult.Unavailable("offline"), verified)
            p.outcome(devicePurchase("t1"))
            p.processor.retry(p.backend.verifyCalls.single()) shouldBe
                ProcessingOutcome.Granted(proSnapshot())
            p.scheduler.cancelled shouldBe emptyList()
        }
    }
})
