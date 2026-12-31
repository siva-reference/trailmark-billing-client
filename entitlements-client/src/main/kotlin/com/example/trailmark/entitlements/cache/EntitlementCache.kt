package com.example.trailmark.entitlements.cache

import com.example.trailmark.entitlements.Entitlement
import java.io.IOException
import java.time.Clock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

/** Bytes at rest. On Android, encrypted with a Keystore key (section 5.7). */
interface SnapshotStore {
    suspend fun read(): ByteArray?
    suspend fun write(bytes: ByteArray)
    suspend fun clear()
}

/**
 * The last entitlement snapshot the server sent, kept across process death. It
 * never decides on its own: [OfflinePolicy] decides how much of it still counts.
 */
class EntitlementCache(
    private val store: SnapshotStore,
    private val policy: OfflinePolicy = OfflinePolicy(),
    private val clock: Clock = Clock.systemUTC(),
) {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private var loaded = false // guarded by mutex
    private var current: CachedEntitlements? = null // guarded by mutex

    /**
     * Keeps [snapshot] unless a newer one is already cached: two verify calls can
     * finish out of order, and the older answer must not overwrite the newer.
     * Returns whether the snapshot was kept.
     */
    suspend fun save(snapshot: EntitlementSnapshot): Boolean = mutex.withLock {
        loadLocked()
        val existing = current
        if (existing != null &&
                snapshot.serverTimeMillis < existing.snapshot.serverTimeMillis) {
            return@withLock false
        }
        val cached = CachedEntitlements(snapshot, receivedAtMillis = clock.millis())
        current = cached
        try {
            store.write(json.encodeToString(Stored.serializer(), Stored.of(cached))
                .encodeToByteArray())
        } catch (e: IOException) {
            // The in-memory copy still serves this process; the next save retries the
            // write.
        }
        true
    }

    suspend fun cached(): CachedEntitlements? = mutex.withLock { loadLocked(); current }
    suspend fun entitlements(): Set<Entitlement> =
        policy.entitlementsAt(clock.instant(), cached())

    /** Reads the store once per process. Anything unreadable is an empty cache. */
    private suspend fun loadLocked() {
        if (loaded) return
        current = try {
            store.read()?.let {
                json.decodeFromString(Stored.serializer(), it.decodeToString()).toCached() }
        } catch (e: IOException) {
            null
        } catch (e: IllegalArgumentException) {
            null // SerializationException is one: a damaged or incompatible file
        }
        loaded = true
    }

    @kotlinx.serialization.Serializable
    private data class Stored(
            val snapshot: EntitlementSnapshot, val receivedAtMillis: Long) {
        fun toCached() = CachedEntitlements(snapshot, receivedAtMillis)

        companion object {
            fun of(c: CachedEntitlements) = Stored(c.snapshot, c.receivedAtMillis)
        }
    }
}
