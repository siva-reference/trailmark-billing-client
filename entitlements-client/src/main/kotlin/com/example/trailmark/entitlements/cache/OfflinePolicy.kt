package com.example.trailmark.entitlements.cache

import com.example.trailmark.entitlements.Entitlement
import com.example.trailmark.entitlements.EntitlementKind
import java.time.Duration
import java.time.Instant

/** A snapshot as the device stored it, with the device time it arrived. */
data class CachedEntitlements(val snapshot: EntitlementSnapshot, val receivedAtMillis: Long)

/**
 * How far the device trusts a cached snapshot when it can't reach the server.
 * Trailmark is an offline maps app: a paying hiker two weeks into a trek must keep
 * Pro. The limits bound what a refunded or cancelled user keeps by staying offline.
 */
class OfflinePolicy(
    /** How long past its end an auto-renewing grant is honoured while offline. */
    val renewalAllowance: Duration = Duration.ofDays(7),
    /** A snapshot older than this grants nothing time-limited, however long it said. */
    val maxAge: Duration = Duration.ofDays(30),
    /** Clock jitter tolerated before a backwards clock counts as a rollback. */
    val clockSkew: Duration = Duration.ofMinutes(5),
) {
    fun entitlementsAt(now: Instant, cached: CachedEntitlements?): Set<Entitlement> {
        if (cached == null) return emptySet()
        val received = Instant.ofEpochMilli(cached.receivedAtMillis)
        // A clock earlier than the moment we stored the snapshot can only mean a
        // rollback or a badly wrong clock. Either way, nothing time-limited is granted
        // until the next server response. Chapter 13 hardens this.
        val clockWentBack = now.isBefore(received.minus(clockSkew))
        val tooOld = Duration.between(received, now) > maxAge

        val kinds = cached.snapshot.grants
            .filter { it.entitlementKind != null }
            .filter { grant ->
                val until = grant.validUntilMillis?.let(Instant::ofEpochMilli)
                    ?: return@filter true // lifetime: kept until the server says otherwise
                if (clockWentBack || tooOld) return@filter false
                val end = if (grant.willRenew) until.plus(renewalAllowance) else until
                now.isBefore(end)
            }
            .mapNotNull { it.entitlementKind }
            .toSet()

        return buildSet {
            if (EntitlementKind.PRO in kinds) add(Entitlement.Pro)
            if (EntitlementKind.LIFETIME in kinds) add(Entitlement.Lifetime)
            if (EntitlementKind.AD_FREE in kinds) add(Entitlement.AdFree)
            if (cached.snapshot.creditBalance > 0)
                add(Entitlement.MapCredits(cached.snapshot.creditBalance))
        }
    }
}
