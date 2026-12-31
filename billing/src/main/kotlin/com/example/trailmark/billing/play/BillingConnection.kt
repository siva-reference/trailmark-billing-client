package com.example.trailmark.billing.play

import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode as Code
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingResult
import com.example.trailmark.billing.Handling
import com.example.trailmark.billing.logging.BillingLogger
import kotlin.coroutines.resume
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

enum class ConnectionStatus { DISCONNECTED, CONNECTING, CONNECTED, UNAVAILABLE }

/** The two members of BillingClient the gate needs, so tests can fake them. */
interface BillingServiceClient {
    val isConnected: Boolean
    fun startConnection(listener: BillingClientStateListener)
}

class PlayServiceClient(private val client: BillingClient) : BillingServiceClient {
    override val isConnected: Boolean get() = client.isReady
    override fun startConnection(listener: BillingClientStateListener) =
        client.startConnection(listener)
}

/**
 * One gate in front of the process's only BillingClient. Callers suspend in
 * [ensureConnected]; the mutex guarantees at most one startConnection at a time.
 */
class BillingConnection(
    private val client: BillingServiceClient,
    /** Must match whether the builder called enableAutoServiceReconnection(). */
    private val autoReconnect: Boolean,
    private val retryPolicy: RetryPolicy = RetryPolicy.Background,
    private val setupTimeout: Duration = 10.seconds,
    private val logger: BillingLogger? = null,
) {
    private val mutex = Mutex()
    private var setupSucceeded = false
    private val _status = MutableStateFlow(ConnectionStatus.DISCONNECTED)
    val status: StateFlow<ConnectionStatus> = _status.asStateFlow()

    /**
     * [retry] lets a caller with a user waiting use a shorter schedule than
     * the default.
     */
    suspend fun ensureConnected(
        retry: RetryPolicy = retryPolicy,
    ): BillingResult = mutex.withLock {
        if (client.isConnected) return@withLock result(Code.OK, "")
        // With auto-reconnection the library reconnects inside the next API call,
        // so after the first successful setup there is nothing for us to do.
        if (autoReconnect && setupSucceeded) return@withLock result(Code.OK, "")

        val started = TimeSource.Monotonic.markNow()
        var attempts = 0
        val outcome = retry.run(
            shouldRetry = { BillingResultMapper.map(it)?.handling == Handling.RETRY },
        ) { attempt ->
            attempts = attempt
            connectOnce()
        }
        if (outcome.responseCode == Code.OK) setupSucceeded = true
        _status.value = when (outcome.responseCode) {
            Code.OK -> ConnectionStatus.CONNECTED
            Code.BILLING_UNAVAILABLE -> ConnectionStatus.UNAVAILABLE
            else -> ConnectionStatus.DISCONNECTED
        }
        logger?.operation("startConnection", outcome, started.elapsedNow(), attempts)
        outcome
    }

    /**
     * Every Play call reports its result here, so [status] follows what calls see: the
     * library reconnects inside a call, without telling the listener.
     */
    fun onCallResult(result: BillingResult) {
        when (result.responseCode) {
            Code.OK -> _status.value = ConnectionStatus.CONNECTED
            Code.SERVICE_DISCONNECTED -> _status.value = ConnectionStatus.DISCONNECTED
            else -> Unit // says nothing about the connection
        }
    }

    /** One startConnection, as a suspend function. A callback may never come. */
    private suspend fun connectOnce(): BillingResult {
        _status.value = ConnectionStatus.CONNECTING
        return withTimeoutOrNull(setupTimeout) {
            suspendCancellableCoroutine { cont ->
                client.startConnection(object : BillingClientStateListener {
                    override fun onBillingSetupFinished(billingResult: BillingResult) {
                        if (cont.isActive) cont.resume(billingResult)
                    }

                    override fun onBillingServiceDisconnected() {
                        // Often long after setup, when nobody is waiting. Never reconnect
                        // from here: the next ensureConnected() does it, under the mutex.
                        _status.value = ConnectionStatus.DISCONNECTED
                        if (cont.isActive) cont.resume(result(
                            Code.SERVICE_DISCONNECTED, "Disconnected during setup"))
                    }
                })
            }
        } ?: result(Code.SERVICE_UNAVAILABLE, "Billing setup timed out")
    }

    private fun result(code: Int, message: String): BillingResult =
        BillingResult.newBuilder().setResponseCode(code).setDebugMessage(message).build()
}
