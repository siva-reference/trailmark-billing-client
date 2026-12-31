package com.example.trailmark.backend

import com.example.trailmark.billing.ProductKind
import com.example.trailmark.billing.pipeline.PurchaseBackend
import com.example.trailmark.billing.pipeline.RejectionReason
import com.example.trailmark.billing.pipeline.VerificationRequest
import com.example.trailmark.billing.pipeline.VerificationResult
import com.example.trailmark.entitlements.api.VerifyPurchaseBody
import com.example.trailmark.entitlements.api.VerifyPurchaseResponse
import com.example.trailmark.entitlements.api.VerifyStatus
import com.example.trailmark.entitlements.cache.EntitlementSnapshot
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** The signed-in (or anonymous) session's bearer token. Chapter 13 implements it. */
fun interface SessionTokenProvider {
    suspend fun bearerToken(): String?
}

/**
 * POST /v1/purchases/verify and GET /v1/entitlements over plain HttpURLConnection, so
 * this chapter adds no HTTP library. Business answers come in a 200 body; any other
 * status is transport trouble and maps to Unavailable, so the worker keeps trying.
 */
class HttpPurchaseBackend(
    private val baseUrl: String,
    private val session: SessionTokenProvider,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : PurchaseBackend {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun verify(request: VerificationRequest): VerificationResult {
        val body = VerifyPurchaseBody(
            purchaseToken = request.purchaseToken,
            productIds = request.productIds,
            productType = if (request.kind == ProductKind.SUBSCRIPTION) "subs" else "inapp",
            obfuscatedAccountId = request.obfuscatedAccountId,
            obfuscatedProfileId = request.obfuscatedProfileId,
            purchaseTimeMillis = request.purchasedAt.toEpochMilli(),
            appVersion = request.appVersion,
        )
        val response = exchange("POST", "/v1/purchases/verify",
            json.encodeToString(VerifyPurchaseBody.serializer(), body))
        if (response.code != HttpURLConnection.HTTP_OK)
            return VerificationResult.Unavailable("http ${response.code}")
        val parsed = try {
            json.decodeFromString(VerifyPurchaseResponse.serializer(), response.body)
        } catch (e: SerializationException) {
            // a newer server; try again later
            return VerificationResult.Unavailable("unreadable response")
        }
        return when (parsed.status) {
            VerifyStatus.VERIFIED ->
                    parsed.entitlements?.let { VerificationResult.Verified(it) }
                ?: VerificationResult.Unavailable("verified without entitlements")
            VerifyStatus.PENDING -> VerificationResult.StillPending
            VerifyStatus.REJECTED -> VerificationResult.Rejected(
                RejectionReason.entries.firstOrNull { it.name == parsed.rejection }
                    ?: RejectionReason.UNKNOWN,
            )
        }
    }

    override suspend fun fetchEntitlements(): EntitlementSnapshot? {
        val response = exchange("GET", "/v1/entitlements", body = null)
        if (response.code != HttpURLConnection.HTTP_OK) return null
        return try {
            json.decodeFromString(EntitlementSnapshot.serializer(), response.body)
        } catch (e: SerializationException) {
            null
        }
    }

    /** Code 0 means there was no HTTP answer at all. */
    private class Response(val code: Int, val body: String)

    private suspend fun exchange(method: String, path: String, body: String?): Response {
        val token = session.bearerToken()
            ?: return Response(HttpURLConnection.HTTP_UNAUTHORIZED, "")
        return withContext(io) {
            try {
                val connection = URL(baseUrl + path).openConnection() as HttpURLConnection
                try {
                    connection.requestMethod = method
                    connection.connectTimeout = TIMEOUT_MILLIS
                    connection.readTimeout = TIMEOUT_MILLIS
                    connection.setRequestProperty("Authorization", "Bearer $token")
                    connection.setRequestProperty("Accept", "application/json")
                    if (body != null) {
                        connection.doOutput = true
                        connection.setRequestProperty("Content-Type", "application/json")
                        connection.outputStream.use { it.write(body.toByteArray()) }
                    }
                    val code = connection.responseCode
                    // an error body is never an answer, so it isn't read
                    val text = if (code == HttpURLConnection.HTTP_OK)
                        connection.inputStream.bufferedReader().use { it.readText() } else ""
                    Response(code, text)
                } finally {
                    connection.disconnect()
                }
            } catch (e: IOException) {
                Response(0, "")
            }
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000
    }
}
