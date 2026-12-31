package com.example.trailmark.billing.play

import com.android.billingclient.api.BillingClient.BillingResponseCode as Code
import com.android.billingclient.api.BillingClient.OnPurchasesUpdatedSubResponseCode as SubCode
import com.android.billingclient.api.BillingResult
import com.example.trailmark.billing.BillingError
import com.example.trailmark.billing.Handling
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf

class BillingResultMapperTest : FunSpec({
    fun map(code: Int, sub: Int = SubCode.NO_APPLICABLE_SUB_RESPONSE_CODE) =
        BillingResultMapper.map(BillingResult.newBuilder().setResponseCode(code)
            .setOnPurchasesUpdatedSubResponseCode(sub).build())

    test("Table 3.1: every response code has its handling") {
        val expected = mapOf(
            Code.USER_CANCELED to Handling.TERMINAL,
            Code.SERVICE_UNAVAILABLE to Handling.RETRY,
            Code.BILLING_UNAVAILABLE to Handling.USER_ACTION,
            Code.ITEM_UNAVAILABLE to Handling.RESYNC,
            Code.DEVELOPER_ERROR to Handling.DEVELOPER_BUG,
            Code.ERROR to Handling.RETRY,
            Code.ITEM_ALREADY_OWNED to Handling.RESYNC,
            Code.ITEM_NOT_OWNED to Handling.RESYNC,
            Code.NETWORK_ERROR to Handling.RETRY,
            Code.SERVICE_DISCONNECTED to Handling.RETRY,
            Code.FEATURE_NOT_SUPPORTED to Handling.TERMINAL,
        )
        expected.keys.associateWith { map(it)?.handling } shouldBe expected
        map(Code.OK) shouldBe null
        map(999)?.handling shouldBe Handling.DEVELOPER_BUG
    }

    test("a sub-response code wins over the code it qualifies") {
        map(Code.ERROR, SubCode.PAYMENT_DECLINED_DUE_TO_INSUFFICIENT_FUNDS)
            .shouldBeInstanceOf<BillingError.InsufficientFunds>()
        map(Code.ERROR, SubCode.USER_INELIGIBLE)
            .shouldBeInstanceOf<BillingError.OfferIneligible>()
    }
})
