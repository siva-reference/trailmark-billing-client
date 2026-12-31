package com.example.trailmark.billing.pipeline

import androidx.work.Data
import com.example.trailmark.billing.ProductKind
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import java.time.Duration

class VerifyPurchaseWorkerTest : FunSpec({
    test("a deferral inside the three-day window retries; after it, the worker gives up") {
        val deferred = ProcessingOutcome.Deferred("http 503")
        WorkDecision.after(deferred, purchasedAt,
            purchasedAt.plus(Duration.ofHours(71))) shouldBe WorkDecision.RETRY
        WorkDecision.after(deferred, purchasedAt,
            purchasedAt.plus(Duration.ofHours(73))) shouldBe WorkDecision.GIVE_UP
    }

    test("any answer ends the job, a rejection included") {
        listOf(ProcessingOutcome.Granted(proSnapshot()), ProcessingOutcome.AlreadyProcessed,
            ProcessingOutcome.AwaitingPayment,
            ProcessingOutcome.Rejected(RejectionReason.INVALID_TOKEN)).forEach {
            WorkDecision.after(it, purchasedAt, purchasedAt) shouldBe WorkDecision.DONE }
    }

    test("the request survives the trip through WorkManager's Data") {
        val request = VerificationRequest("t1", listOf("trailmark_pro"),
            ProductKind.SUBSCRIPTION, "k1.account", null, purchasedAt, "1.0")
        VerificationInput.fromData(VerificationInput.toData(request)) shouldBe request
        VerificationInput.fromData(Data.EMPTY) shouldBe null
    }

    test("the unique work name never contains the token") {
        WorkManagerVerificationScheduler.uniqueName("secret-token") shouldNotContain "secret"
    }
})
