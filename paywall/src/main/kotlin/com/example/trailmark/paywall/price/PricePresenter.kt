package com.example.trailmark.paywall.price

import com.example.trailmark.billing.catalog.InstallmentTerms
import com.example.trailmark.billing.catalog.PricingPhase
import com.example.trailmark.billing.catalog.Recurrence

/** Days per unit on a 360-day year, used only to compare plans, never shown. */
enum class PeriodUnit(internal val days: Int) { DAY(1), WEEK(7), MONTH(30), YEAR(360) }

data class Period(val count: Int, val unit: PeriodUnit) {
    val days: Int get() = count * unit.days

    operator fun times(n: Int) = Period(count * n, unit)

    companion object {
        private val ISO = Regex("^P([1-9][0-9]*)([DWMY])$")

        /** Play's billing periods have one unit: "P7D", "P1W", "P3M", "P1Y". */
        fun parse(iso: String): Period {
            val (count, unit) = requireNotNull(ISO.matchEntire(iso)) {
                "Not a billing period: '$iso'" }.destructured
            return Period(count.toInt(), when (unit) {
                "D" -> PeriodUnit.DAY
                "W" -> PeriodUnit.WEEK
                "M" -> PeriodUnit.MONTH
                else -> PeriodUnit.YEAR
            })
        }
    }
}

/**
 * The words around prices. The app implements this with string resources and
 * plurals so every language reads naturally; tests use EnglishPriceStrings.
 */
interface PriceStrings {
    fun free(length: Period): String                            // "7 days free"
    fun recurring(price: String, every: Period): String         // "₹399/month"
    fun forLength(price: String, length: Period): String        // "₹1,499 for 1 year"
    // "₹199/month for 3 months"
    fun recurringFor(price: String, every: Period, length: Period): String
    fun noRenewal(text: String): String                         // "…, doesn't renew"
    fun commitment(text: String, payments: Int, renewsWithCommitment: Boolean): String
    fun then(first: String, next: String): String               // "A, then B"
}

class PricePresenter(private val strings: PriceStrings) {
    /** Describes an offer's phases in order, e.g. "7 days free, then ₹399/month". */
    fun describe(
        phases: List<PricingPhase>,
        installment: InstallmentTerms? = null,
    ): String {
        require(phases.isNotEmpty()) { "An offer has at least one pricing phase" }
        val parts = phases.map(::describePhase)
        var text = parts.reduce(strings::then)

        val last = phases.last()
        // prepaid plans
        if (last.recurrence == Recurrence.NONE) text = strings.noRenewal(text)
        if (installment != null) {
            text = strings.commitment(
                text, installment.commitmentPayments,
                    installment.subsequentCommitmentPayments > 0,
            )
        }
        return text
    }

    private fun describePhase(phase: PricingPhase): String {
        val period = Period.parse(phase.billingPeriod)
        val length = period * phase.billingCycleCount.coerceAtLeast(1)
        return when {
            phase.isFree -> strings.free(length)
            phase.recurrence == Recurrence.INFINITE ->
                strings.recurring(phase.formattedPrice, period)
            phase.recurrence == Recurrence.FINITE && phase.billingCycleCount > 1 ->
                strings.recurringFor(phase.formattedPrice, period, length)
            else -> strings.forLength(phase.formattedPrice, length)
        }
    }
}

object EnglishPriceStrings : PriceStrings {
    override fun free(length: Period) = "${length(length)} free"
    override fun recurring(price: String, every: Period) = "$price/${every(every)}"
    override fun forLength(price: String, length: Period) = "$price for ${length(length)}"
    override fun recurringFor(price: String, every: Period, length: Period) =
        "$price/${every(every)} for ${length(length)}"
    override fun noRenewal(text: String) = "$text, doesn't renew"

    override fun commitment(text: String, payments: Int, renewsWithCommitment: Boolean) =
        "$text, $payments-payment commitment" +
            if (renewsWithCommitment) " that renews" else ""

    /** "1 week", "3 months" */
    private fun length(period: Period): String =
        "${period.count} ${name(period.unit)}${if (period.count == 1) "" else "s"}"

    /** "month" in "₹399/month", "3 months" in "₹999/3 months" */
    private fun every(period: Period): String =
        if (period.count == 1) name(period.unit) else length(period)

    private fun name(unit: PeriodUnit): String = when (unit) {
        PeriodUnit.DAY -> "day"
        PeriodUnit.WEEK -> "week"
        PeriodUnit.MONTH -> "month"
        PeriodUnit.YEAR -> "year"
    }

    override fun then(first: String, next: String) = "$first, then $next"
}
