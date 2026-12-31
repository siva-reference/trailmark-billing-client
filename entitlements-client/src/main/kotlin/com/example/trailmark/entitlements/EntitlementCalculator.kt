package com.example.trailmark.entitlements

import java.time.Instant

enum class EntitlementKind { PRO, LIFETIME, AD_FREE }

/** A purchase as recorded by the backend after verifying it with Google Play. */
sealed interface PurchaseRecord {
    val productId: String

    data class Subscription(
        override val productId: String,
        /** End of access, already including any grace period (derived in Chapter 7). */
        val accessEndsAt: Instant,
        val revoked: Boolean,
    ) : PurchaseRecord

    data class OneTime(
        override val productId: String,
        val quantity: Int,
        val refunded: Boolean,
    ) : PurchaseRecord
}

class EntitlementCalculator(
    /** Product ID → entitlements it grants. Versioned server-side (Chapter 2). */
    private val grants: Map<String, Set<EntitlementKind>>,
    /** Product ID → credits per unit, for consumable credit packs. */
    private val creditsPerUnit: Map<String, Long>,
) {
    fun entitlementsAt(now: Instant, purchases: List<PurchaseRecord>): Set<Entitlement> {
        val kinds = mutableSetOf<EntitlementKind>()
        var credits = 0L

        for (record in purchases) {
            when (record) {
                is PurchaseRecord.Subscription ->
                    if (!record.revoked && now < record.accessEndsAt) {
                        kinds += grants[record.productId].orEmpty()
                    }
                is PurchaseRecord.OneTime ->
                    if (!record.refunded) {
                        kinds += grants[record.productId].orEmpty()
                        credits += record.quantity * (
                            creditsPerUnit[record.productId]
                            ?: 0L)
                    }
            }
        }

        return buildSet {
            if (EntitlementKind.PRO in kinds) add(Entitlement.Pro)
            if (EntitlementKind.LIFETIME in kinds) add(Entitlement.Lifetime)
            if (EntitlementKind.AD_FREE in kinds) add(Entitlement.AdFree)
            if (credits > 0) add(Entitlement.MapCredits(credits))
        }
    }
}
