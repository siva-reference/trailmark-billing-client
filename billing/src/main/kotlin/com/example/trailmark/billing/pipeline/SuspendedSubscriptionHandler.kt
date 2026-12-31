package com.example.trailmark.billing.pipeline

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import com.example.trailmark.billing.DevicePurchase
import java.net.URLEncoder

/** What the UI shows for one suspended subscription. */
data class SuspendedNotice(val productId: String, val manageUrl: String)

/**
 * A suspended subscription grants nothing; the only useful thing the app can do
 * is send the user to Play, where they fix the payment method or resume.
 */
class SuspendedSubscriptionHandler(
    private val packageName: String,
    private val subscriptionProductIds: Set<String> =
        PurchaseCatalog.Trailmark.subscriptions,
) {
    fun notices(suspended: List<DevicePurchase>): List<SuspendedNotice> =
        suspended
            .flatMap { it.productIds }
            .filter { it in subscriptionProductIds }
            .distinct()
            .map { SuspendedNotice(it, manageUrl(it)) }

    /** The management page for one subscription, in the format Play documents. */
    fun manageUrl(productId: String): String =
        "$SUBSCRIPTIONS_CENTER?sku=${encode(productId)}&package=${encode(packageName)}"

    fun open(activity: Activity, notice: SuspendedNotice) {
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(notice.manageUrl)))
        } catch (e: ActivityNotFoundException) {
            // No Play Store and no browser: nothing else can fix a Play payment either.
        }
    }

    private fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8.name())

    companion object {
        const val SUBSCRIPTIONS_CENTER =
            "https://play.google.com/store/account/subscriptions"
    }
}
