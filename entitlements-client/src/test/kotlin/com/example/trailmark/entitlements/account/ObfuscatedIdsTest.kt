package com.example.trailmark.entitlements.account

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

class ObfuscatedIdsTest : FunSpec({
    val ids = ObfuscatedIds("k1", ByteArray(32) { it.toByte() })

    test("account and profile IDs never collide") {
        ids.profileId("user-8f3a", "default") shouldNotBe ids.accountId("user-8f3a")
    }

    test("an ID fits Play's 64-character limit and matches only its own user") {
        val id = ids.accountId("user-8f3a")
        id.length shouldBe 46
        ids.matchesAccount(id, "user-8f3a") shouldBe true
        ids.matchesAccount(id, "user-8f3b") shouldBe false
        ids.matchesAccount(null, "user-8f3a") shouldBe false
    }
})
