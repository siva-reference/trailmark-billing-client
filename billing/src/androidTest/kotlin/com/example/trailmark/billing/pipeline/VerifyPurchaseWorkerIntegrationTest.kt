package com.example.trailmark.billing.pipeline

import android.app.Activity
import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.example.trailmark.billing.BillingError
import com.example.trailmark.billing.BillingFeature
import com.example.trailmark.billing.BillingGateway
import com.example.trailmark.billing.BillingOutcome
import com.example.trailmark.billing.ObfuscatedAccount
import com.example.trailmark.billing.ProductKind
import com.example.trailmark.billing.ProductOffer
import com.example.trailmark.billing.ProductRequest
import com.example.trailmark.billing.PurchaseEvent
import com.example.trailmark.billing.logging.BillingLogger
import com.example.trailmark.billing.play.ConnectionStatus
import com.example.trailmark.entitlements.Entitlement
import com.example.trailmark.entitlements.cache.EntitlementCache
import com.example.trailmark.entitlements.cache.EntitlementSnapshot
import com.example.trailmark.entitlements.cache.SnapshotStore
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The worker inside a real (test-mode) WorkManager: constraints, initial delay and
 * the retry state. Runs on a device or emulator, or under Robolectric.
 */
@RunWith(AndroidJUnit4::class)
class VerifyPurchaseWorkerIntegrationTest {
    private lateinit var context: Context
    private val answers = ArrayDeque<VerificationResult>()
    private val cache = EntitlementCache(MemoryStore())

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val backend = object : PurchaseBackend {
            override suspend fun verify(request: VerificationRequest) =
                answers.removeFirst()
            override suspend fun fetchEntitlements(): EntitlementSnapshot? = null
        }
        val processor = PurchaseProcessor(
            backend, InertGateway, cache, NoScheduler, PurchaseCatalog.Trailmark,
                BillingLogger({ _, _ -> }), "test",
        )
        val factory = object : WorkerFactory() {
            override fun createWorker(
                appContext: Context,
                workerClassName: String,
                workerParameters: WorkerParameters,
            ): ListenableWorker? =
                if (workerClassName == VerifyPurchaseWorker::class.java.name) {
                    VerifyPurchaseWorker(appContext, workerParameters, processor)
                } else {
                    null
                }
        }
        val config = Configuration.Builder()
            .setMinimumLoggingLevel(Log.DEBUG)
            .setExecutor(SynchronousExecutor())
            .setWorkerFactory(factory)
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
    }

    @Test
    fun aFailedVerificationIsRetriedAndThenSucceeds() {
        val snapshot = EntitlementSnapshot(
            listOf(EntitlementSnapshot.Grant("LIFETIME")), serverTimeMillis = 1)
        answers += VerificationResult.Unavailable("http 503")
        answers += VerificationResult.Verified(snapshot)

        val workManager = WorkManager.getInstance(context)
        WorkManagerVerificationScheduler(workManager).schedule(VerificationRequest(
            "t1", listOf("trailmark_lifetime"), ProductKind.ONE_TIME, null, null,
            Instant.now(), "test"))
        val name = WorkManagerVerificationScheduler.uniqueName("t1")
        fun info() = workManager.getWorkInfosForUniqueWork(name).get().single()
        val driver = checkNotNull(WorkManagerTestInitHelper.getTestDriver(context))

        assertEquals(WorkInfo.State.ENQUEUED, info().state) // waits for delay and network
        driver.setInitialDelayMet(info().id)
        driver.setAllConstraintsMet(info().id)
        waitUntil { answers.size == 1 && info().state == WorkInfo.State.ENQUEUED }

        driver.setAllConstraintsMet(info().id)
        waitUntil { info().state == WorkInfo.State.SUCCEEDED }
        assertEquals(setOf(Entitlement.Lifetime), runBlocking { cache.entitlements() })
    }

    private fun waitUntil(condition: () -> Boolean) {
        repeat(100) { if (condition()) return; Thread.sleep(50) }
        throw AssertionError("Condition not met within 5 seconds")
    }
}

private class MemoryStore : SnapshotStore {
    private var bytes: ByteArray? = null
    override suspend fun read(): ByteArray? = bytes
    override suspend fun write(bytes: ByteArray) { this.bytes = bytes }
    override suspend fun clear() { bytes = null }
}

private object NoScheduler : VerificationScheduler {
    override fun schedule(request: VerificationRequest) = Unit
    override fun cancel(purchaseToken: String) = Unit
}

/** The worker path touches the gateway only to drop cached products. */
private object InertGateway : BillingGateway {
    override val connection = MutableStateFlow(ConnectionStatus.CONNECTED)
    override val purchaseEvents = emptyFlow<PurchaseEvent>()
    override val purchaseInFlight = MutableStateFlow(false)
    override suspend fun isSupported(feature: BillingFeature) = unused()
    override suspend fun queryProducts(requests: List<ProductRequest>) = unused()
    override suspend fun queryPurchases(kind: ProductKind, includeSuspended: Boolean) = unused()
    override suspend fun launchPurchase(activity: Activity, offer: ProductOffer,
        account: ObfuscatedAccount, personalized: Boolean) = unused()
    override suspend fun invalidateProducts() = Unit
    private fun unused() =
        BillingOutcome.Failure(BillingError.FeatureNotSupported("not used by the worker"))
}
