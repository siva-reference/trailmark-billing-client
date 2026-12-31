package com.example.trailmark.billing.pipeline

import com.example.trailmark.billing.ProductKind
import com.example.trailmark.entitlements.cache.EntitlementSnapshot
import java.time.Instant

/** What the app sends to POST /v1/purchases/verify (Chapter 11, section 11.4). */
data class VerificationRequest(
    val purchaseToken: String,
    val productIds: List<String>,
    val kind: ProductKind,
    val obfuscatedAccountId: String?,
    val obfuscatedProfileId: String?,
    val purchasedAt: Instant,
    val appVersion: String,
)

sealed interface VerificationResult {
    /**
     * The server confirmed the purchase with Play, recorded the grant, and
     * owns the acknowledgement.
     */
    data class Verified(val snapshot: EntitlementSnapshot) : VerificationResult

    /**
     * Play still reports PENDING. Nothing granted; the PURCHASED transition
     * arrives later.
     */
    data object StillPending : VerificationResult

    /** A permanent answer: retrying can't change it. */
    data class Rejected(val reason: RejectionReason) : VerificationResult

    /** No answer: network, timeout, 5xx, 429, an expired session. Retry later. */
    data class Unavailable(val cause: String) : VerificationResult
}

enum class RejectionReason {
    /** Play doesn't know the token, or it belongs to another app. */
    INVALID_TOKEN,
    /** The token is already linked to another Trailmark account (Chapter 13). */
    OWNED_BY_ANOTHER_ACCOUNT,
    /** Refunded, revoked or expired before we could verify it. */
    NO_LONGER_VALID,
    /** A reason this version of the app doesn't know. */
    UNKNOWN,
}

/**
 * The two backend calls the pipeline makes. Implemented over HTTP in :app
 * (HttpPurchaseBackend).
 */
interface PurchaseBackend {
    suspend fun verify(request: VerificationRequest): VerificationResult

    /** GET /v1/entitlements. Null when the server couldn't be reached. */
    suspend fun fetchEntitlements(): EntitlementSnapshot?
}
