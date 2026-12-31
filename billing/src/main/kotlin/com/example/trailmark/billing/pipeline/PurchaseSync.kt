package com.example.trailmark.billing.pipeline

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.example.trailmark.billing.BillingError
import com.example.trailmark.billing.BillingFeature
import com.example.trailmark.billing.BillingGateway
import com.example.trailmark.billing.BillingOutcome
import com.example.trailmark.billing.DevicePurchase
import com.example.trailmark.billing.Handling
import com.example.trailmark.billing.ProductKind
import com.example.trailmark.billing.PurchaseEvent
import com.example.trailmark.entitlements.cache.EntitlementCache
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class SyncReason {
    /** The app came to the foreground. The only reason that is rate-limited. */
    FOREGROUND,
    /** Play's answer and ours differ, e.g. ITEM_ALREADY_OWNED. */
    RESYNC,
    /** The backend said something changed (FCM). */
    SERVER_PUSH,
    /** The user tapped "Restore purchases": re-verify everything this account owns. */
    RESTORE,
}

/** What one sync did. A failed query is recorded, never read as "nothing owned". */
data class SyncReport(
    val outcomes: Map<DevicePurchase, ProcessingOutcome>,
    val failures: List<BillingError>,
) {
    val complete: Boolean get() = failures.isEmpty()
}

/**
 * Feeds every owned purchase through [PurchaseProcessor]: on start, on every return
 * to the foreground, on a server push and on restore. The listener alone is not
 * enough: it never hears about purchases that completed while the app wasn't running.
 */
class PurchaseSync(
    private val gateway: BillingGateway,
    private val processor: PurchaseProcessor,
    private val backend: PurchaseBackend,
    private val cache: EntitlementCache,
    private val scope: CoroutineScope,
    private val minInterval: Duration = 30.seconds,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) : DefaultLifecycleObserver {
    private val mutex = Mutex()
    private var lastComplete: TimeMark? = null // guarded by mutex
    private val _suspended = MutableStateFlow<List<DevicePurchase>>(emptyList())

    /** Subscriptions that are bought but paused or on hold, for the UI. */
    val suspended: StateFlow<List<DevicePurchase>> = _suspended.asStateFlow()

    /** Call once, from Application.onCreate, before any screen can start a purchase. */
    fun start(processLifecycle: Lifecycle) {
        // UNDISPATCHED: the collector subscribes before start() returns. The bus has no
        // replay, so an event emitted before the subscription would be lost.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            gateway.purchaseEvents.collect { event ->
                when (event) {
                    is PurchaseEvent.Purchased -> scope.launch {
                        processor.process(event.purchase, PurchaseSource.LISTENER) }
                    is PurchaseEvent.Pending -> scope.launch {
                        processor.process(event.purchase, PurchaseSource.LISTENER) }
                    is PurchaseEvent.Failed ->
                        if (event.error.handling == Handling.RESYNC)
                            requestSync(SyncReason.RESYNC)
                    PurchaseEvent.Canceled -> Unit
                }
            }
        }
        processLifecycle.addObserver(this)
    }

    override fun onStart(owner: LifecycleOwner) { requestSync(SyncReason.FOREGROUND) }
    fun requestSync(reason: SyncReason): Job = scope.launch { sync(reason) }
    /** One sync at a time. Null when a foreground sync is skipped by the rate limit. */
    suspend fun sync(reason: SyncReason): SyncReport? {
        mutex.withLock {
            val recent = lastComplete?.let { it.elapsedNow() < minInterval } ?: false
            if (reason == SyncReason.FOREGROUND && recent) return null

            val supported =
                gateway.isSupported(BillingFeature.INCLUDE_SUSPENDED_SUBSCRIPTIONS)
            val includeSuspended = (supported as? BillingOutcome.Success)?.value == true
            val subscriptions =
                gateway.queryPurchases(ProductKind.SUBSCRIPTION, includeSuspended)
            val oneTime = gateway.queryPurchases(ProductKind.ONE_TIME)

            val source = if (reason == SyncReason.RESTORE) PurchaseSource.RESTORE
                else PurchaseSource.SYNC
            val owned = subscriptions.orEmpty() + oneTime.orEmpty()
            val outcomes = owned.associateWith { processor.process(it, source) }

            // A failed query says nothing: keep what the UI already shows.
            if (subscriptions is BillingOutcome.Success) _suspended.value =
                owned.filter { it.isSuspended }
            // A verified purchase brought fresh entitlements with it. Otherwise ask: the
            // server knows about other devices, refunds and holds.
            if (outcomes.values.none { it is ProcessingOutcome.Granted }) {
                backend.fetchEntitlements()?.let { cache.save(it) }
            }

            val report = SyncReport(outcomes, listOf(subscriptions, oneTime).mapNotNull {
                (it as? BillingOutcome.Failure)?.error })
            if (report.complete) lastComplete = timeSource.markNow()
            return report
        }
    }

    private fun BillingOutcome<List<DevicePurchase>>.orEmpty(): List<DevicePurchase> =
        (this as? BillingOutcome.Success)?.value.orEmpty()
}
