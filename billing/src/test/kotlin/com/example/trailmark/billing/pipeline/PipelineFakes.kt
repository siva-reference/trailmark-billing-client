package com.example.trailmark.billing.pipeline

import com.example.trailmark.billing.DevicePurchase
import com.example.trailmark.billing.DevicePurchaseState
import com.example.trailmark.billing.PurchasedItem
import com.example.trailmark.entitlements.EntitlementKind
import com.example.trailmark.entitlements.cache.EntitlementSnapshot
import com.example.trailmark.entitlements.cache.SnapshotStore
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred

/** The pipeline's test doubles. Play itself is FakeBillingGateway, in billing/testing. */
val purchasedAt: Instant = Instant.parse("2026-12-20T10:00:00Z")

fun devicePurchase(
    token: String,
    productId: String = "trailmark_pro",
    state: DevicePurchaseState = DevicePurchaseState.PURCHASED,
    acknowledged: Boolean = false,
    suspended: Boolean = false,
    quantity: Int = 1,
) = DevicePurchase(
    purchaseToken = token,
    orderId = if (state == DevicePurchaseState.PENDING) null else "GPA.0000-$token",
    state = state,
    items = listOf(PurchasedItem(productId, quantity,
        autoRenewing = if (productId == "trailmark_pro") true else null)),
    purchasedAt = purchasedAt,
    isAcknowledged = acknowledged,
    isSuspended = suspended,
    obfuscatedAccountId = "k1.account",
    obfuscatedProfileId = null,
)

fun proSnapshot(serverTimeMillis: Long = 1) = EntitlementSnapshot(
    grants = listOf(EntitlementSnapshot.Grant(EntitlementKind.LIFETIME.name)),
    serverTimeMillis = serverTimeMillis,
)

val verified = VerificationResult.Verified(proSnapshot())

/** Plays back [answers] in order; the last one repeats. */
class FakePurchaseBackend(vararg answers: VerificationResult) : PurchaseBackend {
    private val answers = ArrayDeque(answers.toList())
    val verifyCalls = mutableListOf<VerificationRequest>()
    var entitlementCalls = 0
        private set
    var entitlements: EntitlementSnapshot? = null
    /** Holds every verify call open until completed. */
    var gate: CompletableDeferred<Unit>? = null
    /** Thrown by the next verify call instead of an answer. */
    var throws: Exception? = null

    override suspend fun verify(request: VerificationRequest): VerificationResult {
        verifyCalls += request
        gate?.await()
        throws?.let { throws = null; throw it }
        return if (answers.size > 1) answers.removeFirst() else answers.first()
    }

    override suspend fun fetchEntitlements(): EntitlementSnapshot? {
        entitlementCalls++
        return entitlements
    }
}

class RecordingScheduler : VerificationScheduler {
    val scheduled = mutableListOf<String>()
    val cancelled = mutableListOf<String>()
    override fun schedule(request: VerificationRequest) {
        scheduled += request.purchaseToken
    }
    override fun cancel(purchaseToken: String) {
        cancelled += purchaseToken
    }
}

class MemorySnapshotStore : SnapshotStore {
    private var bytes: ByteArray? = null
    override suspend fun read(): ByteArray? = bytes
    override suspend fun write(bytes: ByteArray) { this.bytes = bytes }
    override suspend fun clear() { bytes = null }
}
