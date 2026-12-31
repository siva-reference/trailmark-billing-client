package com.example.trailmark.entitlements

/** What a user may access. Contains no Play Billing types on purpose. */
sealed interface Entitlement {
    /** Pro subscription features (offline regions, topo layers, route export). */
    data object Pro : Entitlement

    /** Lifetime unlock, a non-consumable one-time purchase. */
    data object Lifetime : Entitlement

    /** No ads. Granted by Pro and by Lifetime, never bought on its own. */
    data object AdFree : Entitlement

    /** Spendable credits for premium topo downloads. */
    data class MapCredits(val balance: Long) : Entitlement {
        init { require(balance > 0) { "Zero balance means no MapCredits entitlement" } }
    }
}
