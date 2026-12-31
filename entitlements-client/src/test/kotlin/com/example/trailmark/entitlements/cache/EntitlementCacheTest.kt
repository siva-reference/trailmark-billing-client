package com.example.trailmark.entitlements.cache

import com.example.trailmark.entitlements.Entitlement
import com.example.trailmark.entitlements.EntitlementKind
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest

private class BytesStore : SnapshotStore {
    var bytes: ByteArray? = null
    override suspend fun read() = bytes
    override suspend fun write(bytes: ByteArray) { this.bytes = bytes }
    override suspend fun clear() { bytes = null }
}

private val clock = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC)

private fun snapshot(serverTime: Long, kind: EntitlementKind = EntitlementKind.LIFETIME) =
    EntitlementSnapshot(listOf(EntitlementSnapshot.Grant(kind.name)),
        serverTimeMillis = serverTime)

class EntitlementCacheTest : FunSpec({
    test("unreadable bytes are an empty cache, not a crash") {
        runTest {
            val store = BytesStore().apply { bytes = "{not json".encodeToByteArray() }
            EntitlementCache(store, clock = clock).cached().shouldBeNull()
        }
    }

    test("a saved snapshot survives in a new instance") {
        runTest {
            val store = BytesStore()
            EntitlementCache(store, clock = clock).save(snapshot(1)) shouldBe true
            EntitlementCache(store, clock = clock).entitlements() shouldBe
                setOf(Entitlement.Lifetime)
        }
    }

    test("an older answer that arrives late doesn't replace a newer one") {
        runTest {
            val cache = EntitlementCache(BytesStore(), clock = clock)
            cache.save(snapshot(2, EntitlementKind.LIFETIME)) shouldBe true
            cache.save(snapshot(1, EntitlementKind.AD_FREE)) shouldBe false
            cache.entitlements() shouldBe setOf(Entitlement.Lifetime)
        }
    }
})
