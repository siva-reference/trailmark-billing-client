package com.example.trailmark.billing.play

import com.android.billingclient.api.BillingClient.BillingResponseCode as Code
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingResult
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

/** Plays back scripted setup results, asynchronously, like the real IPC. */
private class FakeServiceClient(
    private val scope: CoroutineScope,
    vararg setupCodes: Int,
) : BillingServiceClient {
    private val codes = ArrayDeque(setupCodes.toList())
    private var listener: BillingClientStateListener? = null
    var startCalls = 0
        private set
    override var isConnected = false
        private set

    override fun startConnection(listener: BillingClientStateListener) {
        startCalls++
        this.listener = listener
        val code = codes.removeFirst()
        scope.launch {
            isConnected = code == Code.OK
            listener.onBillingSetupFinished(
                BillingResult.newBuilder().setResponseCode(code).build())
        }
    }

    /** The Play Store went away: a mid-session update, for example. */
    fun dropConnection() {
        isConnected = false
        listener?.onBillingServiceDisconnected()
    }
}

class BillingConnectionTest : FunSpec({
    val retries = RetryPolicy(maxAttempts = 4, random = Random(7))

    test("without auto-reconnection, a dropped connection is re-established with backoff") {
        runTest {
            val fake = FakeServiceClient(
                this, Code.OK, Code.SERVICE_UNAVAILABLE, Code.NETWORK_ERROR, Code.OK)
            val gate = BillingConnection(fake, autoReconnect = false, retryPolicy = retries)
            gate.ensureConnected().responseCode shouldBe Code.OK

            fake.dropConnection()
            gate.status.value shouldBe ConnectionStatus.DISCONNECTED

            gate.ensureConnected().responseCode shouldBe Code.OK
            fake.startCalls shouldBe 4
        }
    }

    test("five callers at app start share one startConnection") {
        runTest {
            val fake = FakeServiceClient(this, Code.OK)
            val gate = BillingConnection(fake, autoReconnect = true, retryPolicy = retries)
            List(5) { async { gate.ensureConnected().responseCode } }.awaitAll()
                .shouldContainExactly(List(5) { Code.OK })
            fake.startCalls shouldBe 1
        }
    }

    test("BILLING_UNAVAILABLE is reported once, never retried") {
        runTest {
            val fake = FakeServiceClient(this, Code.BILLING_UNAVAILABLE)
            val gate = BillingConnection(fake, autoReconnect = true, retryPolicy = retries)
            gate.ensureConnected().responseCode shouldBe Code.BILLING_UNAVAILABLE
            gate.status.value shouldBe ConnectionStatus.UNAVAILABLE
            fake.startCalls shouldBe 1
        }
    }
})
