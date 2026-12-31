package com.example.trailmark.billing.play

import kotlin.math.pow
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay

/**
 * Exponential backoff with jitter. The base delay grows by [factor] per retry up to
 * [maxDelay]; jitter then removes a random share of up to [jitter] so that many
 * devices recovering from the same outage don't retry in lockstep.
 */
class RetryPolicy(
    val maxAttempts: Int = 4,
    private val initialDelay: Duration = 500.milliseconds,
    private val maxDelay: Duration = 8.seconds,
    private val factor: Double = 2.0,
    private val jitter: Double = 0.5,
    private val random: Random = Random.Default,
) {
    init {
        require(maxAttempts >= 1) { "maxAttempts must be at least 1" }
        require(jitter in 0.0..1.0) { "jitter must be between 0 and 1" }
    }

    /** Delay before retry number [retry], where 1 is the first retry. */
    fun delayBefore(retry: Int): Duration {
        val base = minOf(initialDelay * factor.pow(retry - 1), maxDelay)
        return base * (1.0 - jitter * random.nextDouble())
    }

    /**
     * Runs [block] until [shouldRetry] returns false or attempts run out;
     * returns the last result.
     */
    suspend fun <T> run(
        shouldRetry: (T) -> Boolean,
        block: suspend (attempt: Int) -> T,
    ): T {
        var attempt = 1
        while (true) {
            val result = block(attempt)
            if (attempt >= maxAttempts || !shouldRetry(result)) return result
            delay(delayBefore(attempt))
            attempt++
        }
    }

    companion object {
        /** A user is waiting: a few short retries. */
        val InSession = RetryPolicy(
            maxAttempts = 3, initialDelay = 300.milliseconds, maxDelay = 2.seconds)

        /** Background work such as startup sync: longer, capped at a minute. */
        val Background =
            RetryPolicy(maxAttempts = 6, initialDelay = 1.seconds, maxDelay = 60.seconds)
    }
}
