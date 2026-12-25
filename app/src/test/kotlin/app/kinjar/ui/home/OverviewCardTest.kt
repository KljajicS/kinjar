package app.kinjar.ui.home

import app.kinjar.domain.Currency
import app.kinjar.domain.Money
import app.kinjar.domain.Rates
import app.kinjar.ui.refund.PendingTotals
import app.kinjar.ui.refund.pendingTotals
import org.junit.Assert.assertEquals
import org.junit.Test

class OverviewCardTest {
    private val rsd = Money.of("3510", Currency.RSD)
    private val eur = Money.of("20", Currency.EUR)
    private val paid = Money.zero(Currency.USD)

    @Test fun `pending amounts combine in both currencies without counting closed items`() {
        val rates = Rates.EMPTY.plus(Currency.EUR, "117".toBigDecimal())
        val totals = pendingTotals(listOf(rsd, eur, paid), rates)
        assertEquals(listOf(Money.of("5850", Currency.RSD)), totals.amounts)
        assertEquals(Money.of("50", Currency.EUR), totals.estimateEur)
    }

    @Test fun `missing rates keep all native totals without fabricating a partial sum`() {
        val expected = PendingTotals(listOf(rsd, eur + eur))
        assertEquals(expected, pendingTotals(listOf(rsd, eur, eur), Rates.EMPTY))
        assertEquals(PendingTotals(emptyList()), pendingTotals(listOf(paid), Rates.EMPTY))
    }
}
