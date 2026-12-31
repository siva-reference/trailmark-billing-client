package com.example.trailmark.entitlements.cache

import com.example.trailmark.entitlements.Entitlement
import com.example.trailmark.entitlements.EntitlementKind
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant

private val received = Instant.parse("2026-12-01T10:00:00Z")
private val periodEnd = received.plus(Duration.ofDays(5))

private fun pro(willRenew: Boolean) = EntitlementSnapshot.Grant(
    EntitlementKind.PRO.name, periodEnd.toEpochMilli(), willRenew)

private val lifetime = EntitlementSnapshot.Grant(EntitlementKind.LIFETIME.name)

private fun cached(vararg grants: EntitlementSnapshot.Grant) = CachedEntitlements(
    EntitlementSnapshot(grants.toList(), serverTimeMillis = received.toEpochMilli()),
    receivedAtMillis = received.toEpochMilli(),
)

class OfflinePolicyTest : FunSpec({
    val policy =
        OfflinePolicy(renewalAllowance = Duration.ofDays(7), maxAge = Duration.ofDays(30))

    test("a clock set back before the snapshot arrived grants nothing time-limited") {
        policy.entitlementsAt(
                received.minus(Duration.ofDays(2)), cached(pro(true), lifetime)) shouldBe
            setOf(Entitlement.Lifetime)
    }

    test("a renewing grant is honoured for the renewal allowance, a cancelled one is not") {
        val sixDaysPast = periodEnd.plus(Duration.ofDays(6))
        policy.entitlementsAt(sixDaysPast, cached(pro(true))) shouldBe setOf(Entitlement.Pro)
        policy.entitlementsAt(sixDaysPast, cached(pro(false))) shouldBe emptySet()
        policy.entitlementsAt(
            periodEnd.plus(Duration.ofDays(8)), cached(pro(true))) shouldBe emptySet()
    }

    test("a snapshot older than maxAge keeps only what never expires") {
        val longGrant = EntitlementSnapshot.Grant(EntitlementKind.PRO.name,
            received.plus(Duration.ofDays(365)).toEpochMilli(), willRenew = true)
        policy.entitlementsAt(received.plus(Duration.ofDays(31)),
            cached(longGrant, lifetime)) shouldBe setOf(Entitlement.Lifetime)
    }

    test("a kind this version doesn't know is skipped, not fatal") {
        policy.entitlementsAt(received,
            cached(EntitlementSnapshot.Grant("SATELLITE"), lifetime)) shouldBe
            setOf(Entitlement.Lifetime)
    }
})
