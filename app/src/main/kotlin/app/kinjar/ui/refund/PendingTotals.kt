package app.kinjar.ui.refund

import app.kinjar.domain.Currency
import app.kinjar.domain.Money
import app.kinjar.domain.Rates

internal data class PendingTotals(val amounts: List<Money>, val estimateEur: Money? = null)

/** Keep the native breakdown if a missing exchange rate would make the total misleading. */
internal fun pendingTotals(outstanding: Collection<Money>, rates: Rates): PendingTotals {
    val native = outstanding.filter { it.amount.signum() > 0 }.groupBy { it.currency }
        .map { (_, amounts) -> amounts.reduce(Money::plus) }
    if (native.isEmpty()) return PendingTotals(emptyList())
    fun total(target: Currency): Money? = native.fold(Money.zero(target)) { sum, amount ->
        sum + (rates.convert(amount, target) ?: return null)
    }
    val rsd = total(Currency.RSD) ?: return PendingTotals(native)
    return PendingTotals(listOf(rsd), total(Currency.EUR))
}
