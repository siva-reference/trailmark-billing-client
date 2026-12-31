package com.example.trailmark.billing.play

import com.android.billingclient.api.BillingClient.BillingResponseCode as Code
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingResult
import com.example.trailmark.billing.BillingError
import com.example.trailmark.billing.BillingOutcome
import com.example.trailmark.billing.ObfuscatedAccount
import com.example.trailmark.billing.ProductKind
import com.example.trailmark.billing.ProductOffer
import com.example.trailmark.billing.ProductRequest
import com.example.trailmark.billing.PurchaseEvent
import com.example.trailmark.billing.logging.BillingLogger
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** Stands in for the Activity, which a JVM test can't construct. */
private object Screen

private object Connected : BillingServiceClient {
    override val isConnected = true
    override fun startConnection(listener: BillingClientStateListener) = Unit
}

private class CountingStarter(var code: Int = Code.OK) : BillingFlowStarter<Screen> {
    var launches = 0
    var lastToken: String? = null

    override fun start(host: Screen, product: RawProduct, offer: ProductOffer,
        account: ObfuscatedAccount, personalized: Boolean): BillingResult {
        launches++
        lastToken = offer.offerToken
        return BillingResult.newBuilder().setResponseCode(code).build()
    }
}

/** Returns Trailmark Pro, with the offer tokens a later query would bring. */
private class FakeCatalogSource : ProductDetailsSource {
    var tokenSuffix = ""
    var withoutTrial = false

    override suspend fun query(
        type: String, productIds: List<String>): Pair<BillingResult, RawQueryResult> {
        val offers = TrailmarkFixtures.pro.subscriptionOffers
            .filterNot { withoutTrial && it.offerId == "trial-7d" }
            .map { it.copy(offerToken = it.offerToken + tokenSuffix) }
        return BillingResult.newBuilder().setResponseCode(Code.OK).build() to RawQueryResult(
            listOf(TrailmarkFixtures.pro.copy(subscriptionOffers = offers)), emptyList())
    }
}

private class Harness(scope: TestScope, starterCode: Int = Code.OK) {
    val clock = TestTimeSource()
    val source = FakeCatalogSource()
    val starter = CountingStarter(starterCode)
    val events = MutableSharedFlow<PurchaseEvent>()
    val products = ProductRepository(source, timeSource = clock)
    val launcher = PurchaseLauncher(
        gate = BillingConnection(Connected, autoReconnect = true),
        products = products,
        starter = starter,
        logger = BillingLogger({ _, _ -> }),
        events = events,
        scope = scope.backgroundScope,
        main = StandardTestDispatcher(scope.testScheduler),
    )
}

class PurchaseLauncherTest : FunSpec({
    val account = ObfuscatedAccount("k1.2bL0x9yQe3mV7pT1sK4wN8cR6dF5gH0jZ2aU9iO1yB")
    val proRequest = ProductRequest("trailmark_pro", ProductKind.SUBSCRIPTION)
    suspend fun Harness.trialOffer() =
        products.query(listOf(proRequest)).second.offers.single {
            it.offerToken == "tok-m-trial" }

    test("a failed launch releases the guard and is never retried") {
        runTest {
            val h = Harness(this, starterCode = Code.SERVICE_UNAVAILABLE)

            val outcome = h.launcher.launch(Screen, h.trialOffer(), account, false)

            outcome.shouldBeInstanceOf<BillingOutcome.Failure>()
                .error.shouldBeInstanceOf<BillingError.ServiceUnavailable>()
            h.starter.launches shouldBe 1
            h.launcher.inFlight.value shouldBe false
        }
    }

    test("a double tap opens one sheet, and the outcome releases the guard") {
        runTest {
            val h = Harness(this)
            val offer = h.trialOffer()
            val taps = List(2) { async { h.launcher.launch(Screen, offer, account, false) } }
                .awaitAll()

            h.starter.launches shouldBe 1
            taps.count { it == BillingOutcome.Failure(BillingError.PurchaseInProgress) } shouldBe 1
            h.launcher.inFlight.value shouldBe true

            h.events.emit(PurchaseEvent.Canceled)
            runCurrent()
            h.launcher.inFlight.value shouldBe false
        }
    }

    test("old details are re-queried and the new token is the one launched") {
        runTest {
            val h = Harness(this)
            val offer = h.trialOffer()
            h.source.tokenSuffix = "-new"
            h.clock += 3.minutes

            h.launcher.launch(Screen, offer, account, false)
            h.starter.lastToken shouldBe "tok-m-trial-new"
        }
    }

    test("an offer Play no longer returns is never launched") {
        runTest {
            val h = Harness(this)
            val offer = h.trialOffer()
            h.source.withoutTrial = true
            h.clock += 3.minutes

            h.launcher.launch(Screen, offer, account, false)
                .shouldBeInstanceOf<BillingOutcome.Failure>()
                .error.shouldBeInstanceOf<BillingError.ItemUnavailable>()
            h.starter.launches shouldBe 0
        }
    }

    test("closing the paywall before the sheet opens doesn't leave the button disabled") {
        runTest {
            val h = Harness(this)
            val offer = h.trialOffer()
            val tap = launch { h.launcher.launch(Screen, offer, account, false) }
            testScheduler.runCurrent() // may have opened the sheet already; cancel either way
            tap.cancel()
            tap.join()
            val second = launch(start = CoroutineStart.UNDISPATCHED) {
                h.events.emit(PurchaseEvent.Canceled) }
            second.join()
            runCurrent()

            val early = launch(start = CoroutineStart.UNDISPATCHED) {
                h.launcher.launch(Screen, offer, account, false) }
            early.cancel() // suspended on the way to the main thread: no sheet yet
            early.join()
            h.launcher.inFlight.value shouldBe false
        }
    }

    test("the watchdog releases the guard when Play never answers") {
        runTest {
            val h = Harness(this)
            h.launcher.launch(Screen, h.trialOffer(), account, false)
            advanceTimeBy(11.minutes)
            h.launcher.inFlight.value shouldBe false
        }
    }
})
