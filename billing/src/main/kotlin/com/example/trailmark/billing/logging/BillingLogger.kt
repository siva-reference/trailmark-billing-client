package com.example.trailmark.billing.logging

import com.android.billingclient.api.BillingResult
import com.example.trailmark.billing.Handling
import com.example.trailmark.billing.play.BillingResultMapper
import java.security.MessageDigest
import kotlin.random.Random
import kotlin.time.Duration

enum class Level { INFO, WARN, ERROR }

/**
 * Sixteen hex characters of the token's SHA-256: enough to join log lines from the
 * device and the backend, useless for replaying the purchase.
 */
internal fun hashToken(token: String): String =
    MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8))
        .take(8).joinToString("") { "%02x".format(it) }

/** Where log lines go: Logcat in debug builds, your telemetry pipeline in release. */
fun interface LogSink {
    fun write(level: Level, fields: Map<String, Any>)
}

/**
 * Structured, sampled billing logs. Failures are always logged; successes are
 * sampled at [successSampleRate]. Purchase tokens are never logged, only hashed.
 */
class BillingLogger(
    private val sink: LogSink,
    private val successSampleRate: Double = 0.1,
    private val random: Random = Random.Default,
) {
    fun operation(
        operation: String,
        result: BillingResult,
        latency: Duration,
        attempts: Int,
        purchaseToken: String? = null,
    ) {
        val error = BillingResultMapper.map(result)
        if (error == null && random.nextDouble() >= successSampleRate) return
        val fields = buildMap {
            put("operation", operation)
            put("responseCode", result.responseCode)
            put("subResponseCode", result.onPurchasesUpdatedSubResponseCode)
            put("latencyMs", latency.inWholeMilliseconds)
            put("attempts", attempts)
            put("sampleRate", if (error == null) successSampleRate else 1.0)
            error?.let { put("handling", it.handling.name) }
            result.debugMessage?.takeIf { it.isNotEmpty() }?.let { put("debugMessage", it) }
            purchaseToken?.let { put("tokenHash", hashToken(it)) }
        }
        val level = when (error?.handling) {
            null, Handling.TERMINAL -> Level.INFO
            Handling.DEVELOPER_BUG -> Level.ERROR
            else -> Level.WARN
        }
        sink.write(level, fields)
    }

    /**
     * One stage of the purchase pipeline (Chapter 5). Not sampled: there are few of
     * these, and each one is about money.
     */
    fun pipeline(
        stage: String,
        outcome: String,
        source: String,
        purchaseToken: String,
        level: Level = Level.INFO,
    ) {
        sink.write(
            level,
            mapOf(
                "operation" to stage,
                "outcome" to outcome,
                "source" to source,
                "tokenHash" to hashToken(purchaseToken),
            ),
        )
    }
}
