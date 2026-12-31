package com.example.trailmark.billing.play

import com.android.billingclient.api.Purchase
import org.json.JSONObject

/**
 * Debug builds only (src/debug): turns a real Purchase from a license-tester device
 * into a test fixture. Evaluate it at a breakpoint in the purchases-updated listener;
 * no release code calls it. Identifiers are replaced by the values Play reported for
 * them, wherever they appear in the JSON, so the capture doesn't depend on knowing
 * Play's field names. The signature isn't kept: Purchase doesn't check it.
 */
object PurchaseCapture {
    fun fixture(purchase: Purchase, name: String): String {
        var json = purchase.originalJson
        val secrets = listOfNotNull(
            purchase.purchaseToken to "SANITIZED-TOKEN-$name",
            purchase.orderId?.let { it to "GPA.SANITIZED-$name" },
            purchase.accountIdentifiers?.obfuscatedAccountId?.let {
                it to "k1.SANITIZED-ACCOUNT" },
            purchase.accountIdentifiers?.obfuscatedProfileId?.let {
                it to "k1.SANITIZED-PROFILE" },
        )
        for ((real, placeholder) in secrets) json = json.replace(real, placeholder)
        return JSONObject()
            .put("name", name)
            .put("originalJson", json)
            .put("signature", "SANITIZED")
            .toString(2)
    }
}
