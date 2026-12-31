package com.example.trailmark.billing.money

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

/** An amount in micros: 1_000_000 micros = 1 unit of the currency. */
@JvmInline
value class Micros(val value: Long) {
    operator fun plus(other: Micros) = Micros(Math.addExact(value, other.value))
    operator fun times(quantity: Int) = Micros(Math.multiplyExact(value, quantity.toLong()))
}

data class Money(val amount: Micros, val currency: Currency) {
    operator fun plus(other: Money): Money {
        require(currency == other.currency) { "Cannot add $currency to ${other.currency}" }
        return Money(amount + other.amount, currency)
    }

    /**
     * Formats for display in the user's locale. Use only for amounts you computed
     * yourself (receipts, reports). Prices from Play are shown with Play's own
     * formatted price string, never re-formatted (Chapter 2).
     */
    fun format(locale: Locale): String {
        val digits = currency.defaultFractionDigits.coerceAtLeast(0)
        val formatter = NumberFormat.getCurrencyInstance(locale).apply {
            currency = this@Money.currency
            minimumFractionDigits = digits
            maximumFractionDigits = digits
            roundingMode = RoundingMode.HALF_EVEN
        }
        return formatter.format(BigDecimal.valueOf(amount.value, 6))
    }

    companion object {
        fun of(micros: Long, currencyCode: String) =
            Money(Micros(micros), Currency.getInstance(currencyCode))
    }
}
