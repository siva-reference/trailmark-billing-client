package com.example.trailmark.billing.pipeline

import com.example.trailmark.billing.BillingGateway
import com.example.trailmark.billing.DevicePurchase
import com.example.trailmark.billing.DevicePurchaseState
import com.example.trailmark.billing.ProductKind
import com.example.trailmark.billing.logging.BillingLogger
import com.example.trailmark.billing.logging.Level
import com.example.trailmark.entitlements.cache.EntitlementCache
import com.example.trailmark.entitlements.cache.EntitlementSnapshot
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class PurchaseSource { LISTENER, SYNC, RESTORE, WORKER }

/** What became of one purchase. */
sealed interface ProcessingOutcome {
    /** The server verified it and answered with fresh entitlements. */
    data class Granted(val snapshot: EntitlementSnapshot) : ProcessingOutcome
    data object AlreadyProcessed : ProcessingOutcome
    /** Not paid yet: show "payment pending" and grant nothing (section 4.6). */
    data object AwaitingPayment : ProcessingOutcome
    /** Bought, but paused or on hold: send the user to Play (section 5.5). */
    data object Suspended : ProcessingOutcome
    data class Rejected(val reason: RejectionReason) : ProcessingOutcome
    /** No answer yet. The worker keeps trying. */
    data class Deferred(val cause: String) : ProcessingOutcome
}

/** One line on [PurchaseProcessor.results], for the paywall. */
data class ProcessedPurchase(
    val purchaseToken: String,
    val productIds: List<String>,
    val source: PurchaseSource,
    val outcome: ProcessingOutcome,
)

/** What the pipeline has to know about Trailmark's products, and nothing more. */
data class PurchaseCatalog(val subscriptions: Set<String>, val consumables: Set<String>) {
    fun isConsumable(purchase: DevicePurchase): Boolean =
        purchase.productIds.any { it in consumables }

    companion object {
        val Trailmark = PurchaseCatalog(
            subscriptions = setOf("trailmark_pro"),
            consumables = setOf("trailmark_credits_10"),
        )
    }
}

/**
 * The one place a purchase is processed, whichever way it arrived. Idempotent by
 * purchase token: in this process through [settled] and a lock per token; across
 * processes and devices because the backend keys everything by token (Chapter 11).
 */
class PurchaseProcessor(
    private val backend: PurchaseBackend,
    private val gateway: BillingGateway,
    private val cache: EntitlementCache,
    private val scheduler: VerificationScheduler,
    private val catalog: PurchaseCatalog,
    private val logger: BillingLogger,
    private val appVersion: String,
) {
    /** INLINE: one try now. DURABLE: queue the worker first. WORKER: this is the worker. */
    private enum class Mode { INLINE, DURABLE, WORKER }

    private val settled: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val _results = MutableSharedFlow<ProcessedPurchase>(extraBufferCapacity = 64)
    val results: SharedFlow<ProcessedPurchase> = _results.asSharedFlow()

    suspend fun process(
        purchase: DevicePurchase,
        source: PurchaseSource,
    ): ProcessingOutcome {
        val outcome = lockFor(purchase.purchaseToken).withLock { decide(purchase, source) }
        report(purchase.purchaseToken, purchase.productIds, source, outcome)
        return outcome
    }

    /** The order of the checks is the design. Runs under the token's lock. */
    private suspend fun decide(
            purchase: DevicePurchase, source: PurchaseSource): ProcessingOutcome {
        val token = purchase.purchaseToken
        val purchased = purchase.state == DevicePurchaseState.PURCHASED
        // Still owned means not consumed yet: the server has to try again (Table 5.2).
        val ownedConsumable = purchased && catalog.isConsumable(purchase)
        val askAgain = source == PurchaseSource.RESTORE || ownedConsumable

        if (token in settled && !askAgain) return ProcessingOutcome.AlreadyProcessed
        if (!purchased) return ProcessingOutcome.AwaitingPayment
        if (purchase.isSuspended) return ProcessingOutcome.Suspended
        if (purchase.isAcknowledged && !askAgain) {
            // someone processed it already; the sync refreshes entitlements
            settled += token
            return ProcessingOutcome.AlreadyProcessed
        }

        val request = VerificationRequest(
            purchaseToken = token,
            productIds = purchase.productIds,
            kind = if (purchase.productIds.any { it in catalog.subscriptions })
                ProductKind.SUBSCRIPTION else ProductKind.ONE_TIME,
            obfuscatedAccountId = purchase.obfuscatedAccountId,
            obfuscatedProfileId = purchase.obfuscatedProfileId,
            purchasedAt = purchase.purchasedAt,
            appVersion = appVersion,
        )
        return verify(request, if (purchase.isAcknowledged) Mode.INLINE else Mode.DURABLE)
    }

    private suspend fun verify(
            request: VerificationRequest, mode: Mode): ProcessingOutcome {
        val token = request.purchaseToken
        // Write-ahead: if the process dies during the call, the job is already queued.
        if (mode == Mode.DURABLE) scheduler.schedule(request)

        val result = try {
            backend.verify(request)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            VerificationResult.Unavailable(e::class.simpleName ?: "exception")
        }
        // Any answer ends the job, except from inside it: cancelling the unique work
        // there would stop the worker itself.
        if (mode == Mode.DURABLE && result !is VerificationResult.Unavailable)
            scheduler.cancel(token)

        return when (result) {
            is VerificationResult.Verified -> {
                cache.save(result.snapshot)
                gateway.invalidateProducts()
                settled += token
                ProcessingOutcome.Granted(result.snapshot)
            }
            VerificationResult.StillPending -> ProcessingOutcome.AwaitingPayment
            is VerificationResult.Rejected -> {
                settled += token
                ProcessingOutcome.Rejected(result.reason)
            }
            is VerificationResult.Unavailable -> ProcessingOutcome.Deferred(result.cause)
        }
    }

    /** The worker's entry point: a saved request, perhaps in a new process. */
    suspend fun retry(request: VerificationRequest): ProcessingOutcome {
        val outcome = lockFor(request.purchaseToken).withLock {
            if (request.purchaseToken in settled) ProcessingOutcome.AlreadyProcessed
                else verify(request, Mode.WORKER)
        }
        report(request.purchaseToken, request.productIds, PurchaseSource.WORKER, outcome)
        return outcome
    }

    private fun lockFor(token: String): Mutex = locks.computeIfAbsent(token) { Mutex() }

    private fun report(
        token: String,
        productIds: List<String>,
        source: PurchaseSource,
        outcome: ProcessingOutcome,
    ) {
        // Names, not class names: R8 renames classes in release builds.
        val (name, level) = when (outcome) {
            is ProcessingOutcome.Granted -> "granted" to Level.INFO
            ProcessingOutcome.AlreadyProcessed -> "already_processed" to Level.INFO
            ProcessingOutcome.AwaitingPayment -> "awaiting_payment" to Level.INFO
            ProcessingOutcome.Suspended -> "suspended" to Level.INFO
            is ProcessingOutcome.Rejected -> "rejected:${outcome.reason}" to Level.WARN
            is ProcessingOutcome.Deferred -> "deferred:${outcome.cause}" to Level.WARN
        }
        logger.pipeline("processPurchase", name, source.name, token, level)
        // Never suspends: a paywall that misses one reads the cache instead.
        _results.tryEmit(ProcessedPurchase(token, productIds, source, outcome))
    }
}
