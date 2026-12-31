package com.example.trailmark.billing

import android.app.Activity
import com.example.trailmark.billing.catalog.InstallmentTerms
import com.example.trailmark.billing.catalog.OneTimeTerms
import com.example.trailmark.billing.catalog.PricingPhase
import com.example.trailmark.billing.catalog.TransitionTerms
import com.example.trailmark.billing.play.ConnectionStatus
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** The only billing API the rest of Trailmark sees. No Play Billing type crosses it. */
interface BillingGateway {
    val connection: StateFlow<ConnectionStatus>

    /** Every purchase update, whichever screen started it, or none. */
    val purchaseEvents: Flow<PurchaseEvent>

    /**
     * True from the tap until Play reports an outcome; buy buttons are
     * disabled meanwhile.
     */
    val purchaseInFlight: StateFlow<Boolean>

    suspend fun isSupported(feature: BillingFeature): BillingOutcome<Boolean>
    suspend fun queryProducts(requests: List<ProductRequest>): BillingOutcome<ProductQuery>
    /**
     * What Play says this user owns right now: active subscriptions (including those in a
     * grace period) and one-time purchases that haven't been consumed. Suspended
     * subscriptions, paused or after a declined renewal, are included only when
     * [includeSuspended] is set and the device supports it (8.1).
     */
    suspend fun queryPurchases(
        kind: ProductKind,
        includeSuspended: Boolean = false,
    ): BillingOutcome<List<DevicePurchase>>

    suspend fun launchPurchase(
        activity: Activity,
        offer: ProductOffer,
        account: ObfuscatedAccount,
        personalized: Boolean = false,
    ): BillingOutcome<Unit>

    /** Drops cached product details, for example after a purchase or a price change. */
    suspend fun invalidateProducts()
}

/**
 * What a product query returned: offers Play says this user may buy, and what it
 * couldn't return.
 */
data class ProductQuery(val offers: List<ProductOffer>, val missing: List<MissingProduct>) {
    fun offersFor(productId: String): List<ProductOffer> =
        offers.filter { it.productId == productId }
}

data class MissingProduct(
    val productId: String, val kind: ProductKind, val reason: MissingReason)

enum class MissingReason(val handling: Handling) {
    /** The ID breaks Play's format rules: our bug. */
    INVALID_PRODUCT_ID(Handling.DEVELOPER_BUG),
    /** Deleted, wrong product type, or created minutes ago and not yet propagated. */
    NOT_FOUND(Handling.RESYNC),
    /** The product exists but this user can buy none of its plans or options. */
    NO_ELIGIBLE_OFFER(Handling.TERMINAL),
    /** Cross-sell only (9.2.1); Trailmark doesn't use it. */
    NOT_ELIGIBLE_FOR_CROSS_SELL(Handling.TERMINAL),
    /** Play returned it, but our parser rejected it: our bug or a new Play shape. */
    UNPARSEABLE(Handling.DEVELOPER_BUG),
    UNKNOWN(Handling.DEVELOPER_BUG),
}

enum class ProductKind { SUBSCRIPTION, ONE_TIME }

/** One product to ask Play about. */
data class ProductRequest(val productId: String, val kind: ProductKind)

/** The Play Store features Trailmark checks before it depends on them (Table 3.2). */
enum class BillingFeature {
    SUBSCRIPTIONS,
    SUBSCRIPTIONS_UPDATE,
    PRODUCT_DETAILS,
    IN_APP_MESSAGING,
    INCLUDE_SUSPENDED_SUBSCRIPTIONS,
}

/**
 * One thing a user can buy: a base plan or offer, or a one-time purchase option
 * or offer.
 */
data class ProductOffer(
    val productId: String,
    val kind: ProductKind,
    /** Base plan ID, or purchase option ID for a one-time product. */
    val planId: String,
    /** Null for a base plan or purchase option with no offer applied. */
    val offerId: String?,
    /** Opaque; passed back to Play unchanged when launching the purchase. */
    val offerToken: String,
    val tags: List<String>,
    /** Subscription pricing phases in order. Empty for one-time products. */
    val phases: List<PricingPhase>,
    /** Price terms of a one-time product. Null for subscriptions. */
    val oneTime: OneTimeTerms? = null,
    val installment: InstallmentTerms? = null,
    /**
     * Set when the plan later moves to another plan, e.g. student to standard
     * (9.2.1).
     */
    val transition: TransitionTerms? = null,
) {
    init {
        when (kind) {
            ProductKind.SUBSCRIPTION -> require(phases.isNotEmpty() && oneTime == null) {
                "A subscription offer needs pricing phases and no one-time terms"
            }
            ProductKind.ONE_TIME -> require(phases.isEmpty() && oneTime != null) {
                "A one-time offer needs one-time terms and no pricing phases"
            }
        }
    }

    val isBasePlan: Boolean get() = offerId == null
}

enum class DevicePurchaseState { PURCHASED, PENDING }

/**
 * A purchase as the device reports it. Nothing here is verified: the backend asks
 * Play before granting anything (Chapter 11).
 */
data class DevicePurchase(
    val purchaseToken: String,
    /** Null while pending, and for some purchases that never get an order. */
    val orderId: String?,
    val state: DevicePurchaseState,
    val items: List<PurchasedItem>,
    val purchasedAt: Instant,
    val isAcknowledged: Boolean,
    /** A paused or on-hold subscription: bought, but grants no access (8.1). */
    val isSuspended: Boolean,
    val obfuscatedAccountId: String?,
    val obfuscatedProfileId: String?,
) {
    val productIds: List<String> get() = items.map { it.productId }
}

/** One line item of a purchase (Purchase.Product, 9.2.1). */
data class PurchasedItem(
    val productId: String, val quantity: Int, val autoRenewing: Boolean?)

sealed interface PurchaseEvent {
    data class Purchased(val purchase: DevicePurchase) : PurchaseEvent
    data class Pending(val purchase: DevicePurchase) : PurchaseEvent
    data object Canceled : PurchaseEvent
    data class Failed(val error: BillingError) : PurchaseEvent
}

/**
 * The obfuscated identifiers sent with a purchase. Computed by the backend from the
 * internal user ID; never an email or a raw user ID.
 */
data class ObfuscatedAccount(val accountId: String, val profileId: String? = null) {
    init {
        require(isValid(accountId)) {
            "Obfuscated account ID must be 1..$MAX_LENGTH URL-safe characters" }
        require(profileId == null || isValid(profileId)) {
            "Obfuscated profile ID must be 1..$MAX_LENGTH URL-safe characters"
        }
    }

    companion object {
        /** Play's documented limit for both identifiers. */
        const val MAX_LENGTH = 64
        private val SAFE = Regex("^[A-Za-z0-9._-]+$") // no '@', so no email gets through

        private fun isValid(id: String) = id.length in 1..MAX_LENGTH && SAFE.matches(id)
    }
}

/** What to do about a failed billing call (section 3.5). */
enum class Handling { RETRY, RESYNC, USER_ACTION, DEVELOPER_BUG, TERMINAL }

sealed interface BillingOutcome<out T> {
    data class Success<T>(val value: T) : BillingOutcome<T>
    data class Failure(val error: BillingError) : BillingOutcome<Nothing>
}

/**
 * A failed billing call in Trailmark's terms. [debugMessage] is for logs, never
 * for UI.
 */
sealed class BillingError(val handling: Handling) {
    abstract val debugMessage: String

    data class ServiceDisconnected(
        override val debugMessage: String) : BillingError(
        Handling.RETRY)
    data class ServiceUnavailable(override val debugMessage: String) :
        BillingError(Handling.RETRY)
    data class NetworkError(override val debugMessage: String) :
        BillingError(Handling.RETRY)
    data class PlayError(override val debugMessage: String) : BillingError(Handling.RETRY)
    data class ItemAlreadyOwned(override val debugMessage: String) :
        BillingError(Handling.RESYNC)
    data class ItemNotOwned(override val debugMessage: String) :
        BillingError(Handling.RESYNC)
    data class ItemUnavailable(override val debugMessage: String) :
        BillingError(Handling.RESYNC)
    data class OfferIneligible(override val debugMessage: String) :
        BillingError(Handling.RESYNC)
    data class BillingUnavailable(override val debugMessage: String) :
        BillingError(Handling.USER_ACTION)
    data class InsufficientFunds(override val debugMessage: String) :
        BillingError(Handling.USER_ACTION)
    data class DeveloperError(override val debugMessage: String) :
        BillingError(Handling.DEVELOPER_BUG)
    data class Unknown(val responseCode: Int, override val debugMessage: String) :
        BillingError(Handling.DEVELOPER_BUG)
    data class FeatureNotSupported(
        override val debugMessage: String) : BillingError(
        Handling.TERMINAL)
    /** Not a failure: the user chose not to buy. Keep it out of error rates. */
    data class UserCanceled(override val debugMessage: String) :
        BillingError(Handling.TERMINAL)
    /**
     * A second tap while a purchase sheet is already open or launching. Not
     * sent to Play.
     */
    data object PurchaseInProgress : BillingError(Handling.TERMINAL) {
        override val debugMessage = "A purchase flow is already in progress"
    }
}
