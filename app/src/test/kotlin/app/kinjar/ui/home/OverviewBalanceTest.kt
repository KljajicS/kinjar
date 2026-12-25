package app.kinjar.ui.home

import app.kinjar.domain.Account
import app.kinjar.domain.Currency
import app.kinjar.domain.HomeCalculator
import app.kinjar.domain.InsightsCalculator
import app.kinjar.domain.Money
import app.kinjar.domain.Rates
import app.kinjar.domain.Reimbursement
import app.kinjar.domain.Transaction
import app.kinjar.domain.TransactionSource
import app.kinjar.domain.TransactionType
import app.kinjar.domain.outstandingByExpense
import app.kinjar.ui.refund.PendingTotals
import app.kinjar.ui.refund.pendingTotals
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OverviewBalanceTest {
    private val day = LocalDate.of(2026, 12, 31)
    private val rates = Rates.EMPTY.plus(Currency.EUR, "117".toBigDecimal())
    private val accounts = listOf(Account("card", "Card", Currency.RSD), Account("fx", "EUR", Currency.EUR))

    private fun rsd(value: String) = Money.of(value, Currency.RSD)
    private fun eur(value: String) = Money.of(value, Currency.EUR)
    private fun entry(id: String, money: Money, date: LocalDate = day, expected: Money? = null) = Transaction(
        id, if (expected == null) TransactionType.INCOME else TransactionType.EXPENSE,
        money, if (money.currency == Currency.EUR) "fx" else "card", null, null, date, "", "", "me",
        TransactionSource.MANUAL, reimbursement = expected?.let { Reimbursement("Firma", it) },
    )

    @Test fun `total balance includes prior savings while monthly savings deduct all pending expenses`() {
        val history = listOf(
            entry("opening", eur("1600"), day.minusMonths(1)),
            entry("pay", rsd("140400")),
            entry("fuel", rsd("11100"), expected = rsd("11100")),
            entry("food", rsd("4800"), expected = rsd("4000")),
            entry("hotel", eur("100"), expected = eur("100")),
        )
        val home = HomeCalculator.summarize(day, accounts, history, rates)
        assertEquals(eur("1500"), home.nativeBalance(Currency.EUR))
        assertEquals(rsd("124500"), home.nativeBalance(Currency.RSD))
        assertEquals(eur("2564.10"), home.savingsEur)
        assertEquals(rsd("300000"), home.savingsRsd)
        assertEquals(rsd("27600"), home.spent)
        assertEquals(rsd("112800"), home.difference)
        assertEquals(eur("964.10"), rates.convert(home.difference, Currency.EUR))
        val pending = pendingTotals(outstandingByExpense(history).values, rates)
        assertEquals(listOf(rsd("26800")), pending.amounts)
        assertEquals(eur("229.06"), pending.estimateEur)
    }

    @Test fun `later repayment changes the balance and purchase month without inflating January savings`() {
        val jan = day.plusDays(1)
        val history = listOf(
            entry("hotel", eur("100"), expected = eur("80")),
            entry("first", eur("30")).copy(allocations = mapOf("hotel" to eur("30"))),
            entry("last", eur("50"), jan).copy(allocations = mapOf("hotel" to eur("50"))),
        )
        val december = HomeCalculator.summarize(day, accounts, history, rates)
        assertEquals(rsd("-8190"), december.difference)
        assertEquals(eur("-70"), december.savingsEur)
        val january = HomeCalculator.summarize(jan, accounts, history, rates)
        assertEquals(eur("-20"), january.savingsEur)
        assertEquals(rsd("-2340"), january.savingsRsd)
        assertEquals(rsd("0"), january.income)
        assertEquals(rsd("0"), january.difference)
        assertTrue(pendingTotals(outstandingByExpense(history).values, rates).amounts.isEmpty())
        val revised = InsightsCalculator.summarize(jan, YearMonth.from(day), history, rates)
        assertEquals(rsd("-2340"), revised.months.last().difference)
    }

    @Test fun `missing exchange rate preserves native totals and never invents a euro estimate`() {
        val dinars = listOf(entry("pay", rsd("10000")), entry("fuel", rsd("3510"), expected = rsd("3510")))
        val home = HomeCalculator.summarize(day, accounts, dinars, Rates.EMPTY)
        assertNull(home.savingsEur)
        assertEquals(rsd("6490"), home.savingsRsd)
        assertFalse(home.monthPartial)
        assertEquals(PendingTotals(listOf(rsd("3510"))), pendingTotals(outstandingByExpense(dinars).values, Rates.EMPTY))

        val mixed = HomeCalculator.summarize(day, accounts, dinars + entry("other", eur("25")), Rates.EMPTY)
        assertTrue(mixed.monthPartial)
        assertNull(mixed.savingsRsd)
        assertNull(mixed.savingsEur)
        assertEquals(rsd("6490"), mixed.nativeBalance(Currency.RSD))
        assertEquals(eur("25"), mixed.nativeBalance(Currency.EUR))
    }
}
