package com.example.trailmark.billing.testing

import com.android.billingclient.api.Purchase
import org.json.JSONArray
import org.json.JSONObject

/**
 * Real Purchase objects for JVM tests, built with the public constructor
 * Purchase(jsonPurchaseInfo, signature). Two sources:
 *
 *  - captured(): a fixture saved by PurchaseCapture from a license-tester device.
 *    This is the source of truth for the JSON's shape.
 *  - json(): a hand-built JSON for variations a capture doesn't cover. The field
 *    names and values are the ones
 *    observed in captures.
 *
 * Purchase parses with org.json, so the test classpath needs a real org.json
 * (testImplementation("org.json:json:...")); Android's stub jar throws.
 */
object PurchaseFixtures {
    const val PACKAGE = "com.example.trailmark"

    fun json(
        token: String,
        productIds: List<String>,
        pending: Boolean,
        quantity: Int,
        acknowledged: Boolean,
        autoRenewing: Boolean,
        purchaseTimeMillis: Long,
        orderId: String?,
        obfuscatedAccountId: String?,
    ): String = JSONObject().apply {
        orderId?.let { put("orderId", it) }
        put("packageName", PACKAGE)
        put("productIds", JSONArray(productIds))
        put("purchaseTime", purchaseTimeMillis)
        put("purchaseState", if (pending) 4 else 0) // observed: 0 purchased, 4 pending
        put("purchaseToken", token)
        put("quantity", quantity)
        put("autoRenewing", autoRenewing)
        put("acknowledged", acknowledged)
        obfuscatedAccountId?.let { put("obfuscatedAccountId", it) }
    }.toString()

    /** A hand-built purchase. Prefer [captured] for anything a real capture can show. */
    fun purchase(
        token: String,
        productIds: List<String>,
        pending: Boolean = false,
        quantity: Int = 1,
        acknowledged: Boolean = false,
        autoRenewing: Boolean = false,
        purchaseTimeMillis: Long = 1_796_000_000_000,
        orderId: String? = if (pending) null else "GPA.SANITIZED-$token",
        obfuscatedAccountId: String? = "k1.SANITIZED-ACCOUNT",
    ): Purchase = Purchase(json(token, productIds, pending, quantity, acknowledged,
        autoRenewing, purchaseTimeMillis, orderId, obfuscatedAccountId), "SANITIZED")

    /** src/test/resources/purchases/[name].json, saved by PurchaseCapture. */
    fun captured(name: String): Purchase {
        val file = checkNotNull(javaClass.getResource("/purchases/$name.json")) {
            "No capture named '$name'" }
        val fixture = JSONObject(file.readText())
        return Purchase(fixture.getString("originalJson"), fixture.getString("signature"))
    }
}
