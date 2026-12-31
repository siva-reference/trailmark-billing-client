package com.example.trailmark.billing.play

import com.android.billingclient.api.BillingClient.BillingResponseCode as Code
import com.android.billingclient.api.BillingClient.ProductType
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.UnfetchedProduct.StatusCode
import com.example.trailmark.billing.MissingReason
import com.example.trailmark.billing.ProductKind
import com.example.trailmark.billing.ProductRequest
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.util.Locale
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource
import kotlinx.coroutines.test.runTest

private class FakeSource(var code: Int = Code.OK) : ProductDetailsSource {
    val calls = mutableListOf<Pair<String, List<String>>>()
    val catalog =
        listOf(TrailmarkFixtures.pro, TrailmarkFixtures.lifetime, TrailmarkFixtures.credits)

    override suspend fun query(
        type: String, productIds: List<String>): Pair<BillingResult, RawQueryResult> {
        calls += type to productIds
        val result = BillingResult.newBuilder().setResponseCode(code).build()
        if (code != Code.OK) return result to RawQueryResult(emptyList(), emptyList())
        val found = catalog.filter { it.productType == type && it.productId in productIds }
        val unknown = productIds - found.map { it.productId }.toSet()
        return result to RawQueryResult(found, unknown.map {
            RawUnfetched(it, type, StatusCode.PRODUCT_NOT_FOUND) })
    }
}

class ProductRepositoryTest : FunSpec({
    val pro = ProductRequest("trailmark_pro", ProductKind.SUBSCRIPTION)
    val lifetime = ProductRequest("trailmark_lifetime", ProductKind.ONE_TIME)

    test("one Play call per product type, then served from cache within the TTL") {
        runTest {
            val source = FakeSource()
            val clock = TestTimeSource()
            val repo = ProductRepository(source, ttl = 5.minutes, timeSource = clock)

            repo.query(listOf(pro, lifetime)).second.offers.size shouldBe 8
            repo.query(listOf(pro, lifetime))
            source.calls shouldContainExactly listOf(
                ProductType.SUBS to listOf("trailmark_pro"),
                ProductType.INAPP to listOf("trailmark_lifetime"),
            )

            clock += 6.minutes
            repo.query(listOf(pro))
            source.calls.size shouldBe 3
        }
    }

    test("a failed call caches nothing, and an unknown product is data, not an error") {
        runTest {
            val source = FakeSource(Code.NETWORK_ERROR)
            val repo = ProductRepository(source)
            repo.query(listOf(pro)).first.responseCode shouldBe Code.NETWORK_ERROR

            source.code = Code.OK
            val (result, query) =
                repo.query(listOf(pro, ProductRequest("typo", ProductKind.SUBSCRIPTION)))
            result.responseCode shouldBe Code.OK
            query.offersFor("trailmark_pro").size shouldBe 7
            query.missing.single().reason shouldBe MissingReason.NOT_FOUND
        }
    }

    test("another locale makes the cached prices stale") {
        runTest {
            val source = FakeSource()
            var locale = Locale.forLanguageTag("en-IN")
            val repo = ProductRepository(source, locale = { locale })
            repo.query(listOf(pro))
            locale = Locale.forLanguageTag("hi-IN")
            repo.query(listOf(pro))
            source.calls.size shouldBe 2
        }
    }
})
