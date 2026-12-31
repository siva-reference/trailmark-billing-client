package com.example.trailmark.backend

import com.example.trailmark.billing.ProductKind
import com.example.trailmark.billing.pipeline.RejectionReason
import com.example.trailmark.billing.pipeline.VerificationRequest
import com.example.trailmark.billing.pipeline.VerificationResult
import com.example.trailmark.entitlements.EntitlementKind
import com.sun.net.httpserver.HttpServer
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.net.InetSocketAddress
import java.time.Instant

/** Against the JDK's own HTTP server: only a 200 that says so is an answer. */
class HttpPurchaseBackendTest : FunSpec({
    val request = VerificationRequest("t1", listOf("trailmark_pro"), ProductKind.SUBSCRIPTION,
        "k1.account", null, Instant.parse("2026-12-20T10:00:00Z"), "1.0")

    suspend fun verifyAgainst(code: Int, body: String, token: String? = "session"):
        VerificationResult {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/purchases/verify") { exchange ->
            exchange.requestBody.readBytes()
            val bytes = body.ifEmpty { " " }.toByteArray()
            exchange.sendResponseHeaders(code, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            return HttpPurchaseBackend("http://127.0.0.1:${server.address.port}", { token })
                .verify(request)
        } finally {
            server.stop(0)
        }
    }

    test("VERIFIED carries the entitlements; unknown fields and kinds are tolerated") {
        val result = verifyAgainst(200, """{"status":"VERIFIED","new":1,"entitlements":
            {"grants":[{"kind":"PRO"},{"kind":"SATELLITE"}],"serverTimeMillis":5}}""")
        result.shouldBeInstanceOf<VerificationResult.Verified>()
            .snapshot.grants.mapNotNull { it.entitlementKind } shouldBe
            listOf(EntitlementKind.PRO)
    }

    test("a rejection this app doesn't know is UNKNOWN, still a rejection") {
        verifyAgainst(200, """{"status":"REJECTED","rejection":"NEW_REASON"}""") shouldBe
            VerificationResult.Rejected(RejectionReason.UNKNOWN)
    }

    test("everything else is Unavailable: 4xx, 5xx, an unknown status, no session") {
        verifyAgainst(400, "") shouldBe VerificationResult.Unavailable("http 400")
        verifyAgainst(503, "") shouldBe VerificationResult.Unavailable("http 503")
        verifyAgainst(200, """{"status":"MAYBE"}""") shouldBe
            VerificationResult.Unavailable("unreadable response")
        verifyAgainst(200, "", token = null) shouldBe
            VerificationResult.Unavailable("http 401")
    }
})
