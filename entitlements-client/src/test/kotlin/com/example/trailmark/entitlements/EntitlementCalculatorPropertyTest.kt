package com.example.trailmark.entitlements

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import java.time.Instant
import kotlin.random.Random

private val calculator = EntitlementCalculator(
    grants = mapOf(
        "trailmark_pro" to setOf(EntitlementKind.PRO, EntitlementKind.AD_FREE),
        "trailmark_lifetime" to setOf(EntitlementKind.LIFETIME, EntitlementKind.AD_FREE),
    ),
    creditsPerUnit = mapOf("trailmark_credits_10" to 10L),
)

private val products =
    Arb.element("trailmark_pro", "trailmark_lifetime", "trailmark_credits_10", "unknown")

private val arbSubscription = Arb.bind(
    products, Arb.long(0L, 4_000_000_000_000L), Arb.boolean(),
) { id, end, revoked ->
    PurchaseRecord.Subscription(id, Instant.ofEpochMilli(end), revoked)
}

private val arbOneTime = Arb.bind(
    products, Arb.int(1..5), Arb.boolean(),
) { id, quantity, refunded -> PurchaseRecord.OneTime(id, quantity, refunded) }

class EntitlementCalculatorPropertyTest : FunSpec({
    val arbInstant = Arb.long(0L, 4_000_000_000_000L).map(Instant::ofEpochMilli)

    val arbRecords =
        Arb.list(Arb.choice<PurchaseRecord>(arbSubscription, arbOneTime), 0..20)

    test("the order of records never changes the result") {
        checkAll(arbRecords, arbInstant, Arb.long()) { records, now, seed ->
            calculator.entitlementsAt(now, records.shuffled(Random(seed))) shouldBe
                calculator.entitlementsAt(now, records)
        }
    }

    test("a refunded or revoked purchase grants nothing") {
        calculator.entitlementsAt(Instant.EPOCH, listOf(
            PurchaseRecord.OneTime("trailmark_lifetime", 1, refunded = true),
            PurchaseRecord.Subscription("trailmark_pro", Instant.MAX, revoked = true),
        )) shouldBe emptySet()
    }
})
