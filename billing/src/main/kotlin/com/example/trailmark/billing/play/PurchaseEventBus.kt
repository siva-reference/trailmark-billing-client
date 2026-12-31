package com.example.trailmark.billing.play

import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.Purchase.PurchaseState
import com.android.billingclient.api.PurchasesUpdatedListener
import com.example.trailmark.billing.BillingError
import com.example.trailmark.billing.DevicePurchase
import com.example.trailmark.billing.DevicePurchaseState
import com.example.trailmark.billing.PurchaseEvent
import com.example.trailmark.billing.PurchasedItem
import com.example.trailmark.billing.logging.BillingLogger
import java.time.Instant
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/**
 * The app's one PurchasesUpdatedListener. The callback only enqueues; a single
 * consumer on [scope] maps and emits, so events keep their order and no work runs
 * on the callback's thread.
 */
class PurchaseEventBus(
    scope: CoroutineScope,
    private val logger: BillingLogger,
) : PurchasesUpdatedListener {
    private val _events = MutableSharedFlow<PurchaseEvent>(extraBufferCapacity = 64)

    private class Update(val result: BillingResult, val purchases: () -> List<RawPurchase>)
    private val inbox = Channel<Update>(Channel.UNLIMITED)

    val events: SharedFlow<PurchaseEvent> = _events.asSharedFlow()

    init {
        scope.launch {
            for (update in inbox) {
                logger.operation(
                    "onPurchasesUpdated", update.result, Duration.ZERO, attempts = 1)
                PurchaseMapper.events(update.result, update.purchases())
                    .forEach { _events.emit(it) }
            }
        }
    }

    override fun onPurchasesUpdated(
        billingResult: BillingResult,
        purchases: List<Purchase>?,
    ) {
        // Snapshotting Purchase objects is deferred to the consumer via the lambda.
        inbox.trySend(Update(billingResult) { purchases.orEmpty().map { it.toRaw() } })
    }

    /**
     * Test entry point: the same path as the callback, with snapshots instead
     * of Play objects.
     */
    internal fun deliver(result: BillingResult, purchases: List<RawPurchase>) {
        inbox.trySend(Update(result) { purchases })
    }
}

/** Pure mapping from one listener call to domain events. */
object PurchaseMapper {
    fun events(result: BillingResult, purchases: List<RawPurchase>): List<PurchaseEvent> {
        // The result first: a purchase list means nothing unless the call succeeded.
        when (val error = BillingResultMapper.map(result)) {
            null -> Unit
            is BillingError.UserCanceled -> return listOf(PurchaseEvent.Canceled)
            else -> return listOf(PurchaseEvent.Failed(error))
        }
        if (purchases.isEmpty()) return listOf(PurchaseEvent.Failed(
            BillingError.Unknown(result.responseCode, "OK without purchases")))
        return purchases.mapNotNull(::toDevicePurchase).map {
            when (it.state) {
                DevicePurchaseState.PURCHASED -> PurchaseEvent.Purchased(it)
                DevicePurchaseState.PENDING -> PurchaseEvent.Pending(it)
            }
        }
    }

    /** Null for UNSPECIFIED_STATE, which says nothing we could act on. */
    fun toDevicePurchase(raw: RawPurchase): DevicePurchase? {
        val state = when (raw.purchaseState) {
            PurchaseState.PURCHASED -> DevicePurchaseState.PURCHASED
            PurchaseState.PENDING -> DevicePurchaseState.PENDING
            else -> return null
        }
        return DevicePurchase(
            purchaseToken = raw.purchaseToken,
            orderId = raw.orderId,
            state = state,
            items = raw.items.map {
                PurchasedItem(it.productId, it.quantity, it.autoRenewing) },
            purchasedAt = Instant.ofEpochMilli(raw.purchaseTimeMillis),
            isAcknowledged = raw.isAcknowledged,
            isSuspended = raw.isSuspended,
            obfuscatedAccountId = raw.obfuscatedAccountId,
            obfuscatedProfileId = raw.obfuscatedProfileId,
        )
    }
}
