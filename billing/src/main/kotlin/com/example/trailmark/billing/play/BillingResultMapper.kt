package com.example.trailmark.billing.play

import com.android.billingclient.api.BillingClient.BillingResponseCode as Code
import com.android.billingclient.api.BillingClient.OnPurchasesUpdatedSubResponseCode as SubCode
import com.android.billingclient.api.BillingResult
import com.example.trailmark.billing.BillingError

object BillingResultMapper {

    /**
     * Null means success. Every constant is listed, so a new one lands in
     * [BillingError.Unknown].
     */
    fun map(result: BillingResult): BillingError? {
        val msg = result.debugMessage.orEmpty()
        if (result.responseCode == Code.OK) return null

        // Sub-response codes are more specific than the code they qualify.
        when (result.onPurchasesUpdatedSubResponseCode) {
            SubCode.PAYMENT_DECLINED_DUE_TO_INSUFFICIENT_FUNDS ->
                return BillingError.InsufficientFunds(msg)
            SubCode.USER_INELIGIBLE -> return BillingError.OfferIneligible(msg)
            SubCode.NO_APPLICABLE_SUB_RESPONSE_CODE -> Unit
        }

        @Suppress("DEPRECATION")
        return when (result.responseCode) {
            Code.SERVICE_DISCONNECTED -> BillingError.ServiceDisconnected(msg)
            Code.SERVICE_UNAVAILABLE,
            // TIMEOUT: libraries before 6.0
            Code.SERVICE_TIMEOUT -> BillingError.ServiceUnavailable(msg)
            Code.NETWORK_ERROR -> BillingError.NetworkError(msg)
            Code.ERROR -> BillingError.PlayError(msg)
            Code.ITEM_ALREADY_OWNED -> BillingError.ItemAlreadyOwned(msg)
            Code.ITEM_NOT_OWNED -> BillingError.ItemNotOwned(msg)
            Code.ITEM_UNAVAILABLE -> BillingError.ItemUnavailable(msg)
            Code.BILLING_UNAVAILABLE -> BillingError.BillingUnavailable(msg)
            Code.DEVELOPER_ERROR -> BillingError.DeveloperError(msg)
            Code.FEATURE_NOT_SUPPORTED -> BillingError.FeatureNotSupported(msg)
            Code.USER_CANCELED -> BillingError.UserCanceled(msg)
            else -> BillingError.Unknown(result.responseCode, msg)
        }
    }
}
