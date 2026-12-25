package app.kinjar.ui.refund

import app.kinjar.domain.*
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RefundFlowTest {
    private val day = LocalDate.of(2026, 12, 24)
    private fun rsd(s: String) = Money.of(s, Currency.RSD)
    private fun expense(id: String, total: String, expected: String) = Transaction(
        id, TransactionType.EXPENSE, rsd(total), "cash", null, "food", day, "", "", "m",
        TransactionSource.MANUAL, reimbursement = Reimbursement("Firma", rsd(expected)),
    )
    private val first = expense("a", "4800", "4000")
    private val second = expense("b", "1200", "1200").copy(date = day.plusDays(1))
    private val rows = listOf(second, first)
    private val later = day.plusMonths(1)
    private val group = refundGroups(rows, later).single()
    private val payment = Transaction(
        "p", TransactionType.INCOME, rsd("5000"), "bank", null, null, later, "", "", "m",
        TransactionSource.MANUAL, allocations = group.allocate(rsd("4500")),
    )

    @Test fun partialPaymentUsesOldestFirstAndNeverOverpays() {
        assertEquals(mapOf("a" to rsd("4000"), "b" to rsd("500")), payment.allocations)
        assertEquals(rsd("700"), refundGroups(rows + payment, later).single().total)
        assertEquals(rsd("4000"), refundGroups(rows + payment, day).single().total)
        assertThrows(IllegalArgumentException::class.java) { group.allocate(rsd("5200.01")) }
        assertThrows(IllegalArgumentException::class.java) { group.allocate(rsd("0")) }
    }

    @Test fun onlyPostedRepaymentsReduceThePurchaseMonthAndBudget() {
        val history = rows + payment
        val month = YearMonth.from(day)
        val before = InsightsCalculator.summarize(day.plusDays(2), month, history, Rates.EMPTY)
        val after = InsightsCalculator.summarize(later, month, history, Rates.EMPTY)
        assertEquals(rsd("6000"), before.spent)
        assertEquals(rsd("1500"), after.spent)
        assertEquals(listOf(rsd("700"), rsd("800")),
            InsightsCalculator.drilldown(later, after, after.slices.single(), history).map { it.money })
        val budget = WeeklyBudget("food", weekStart(day), rsd("8000"))
        assertEquals(after.spent, WeeklyBudgetCalculator.progress(later, day, listOf(budget), history, Rates.EMPTY).single().spent)
        val summary = HomeCalculator.summarize(later, listOf(Account("cash", "Cash", Currency.RSD),
            Account("bank", "Card", Currency.RSD)), history, Rates.EMPTY)
        assertEquals(rsd("500"), summary.income)
        assertEquals(rsd("-6000"), summary.balances["cash"])
        assertEquals(rsd("5000"), summary.balances["bank"])
    }

    @Test fun linkingExcludesUnsupportedDepositsAndUsesSelectedPurchaseDate() {
        val deposit = payment.copy(allocations = emptyMap())
        val candidates = listOf(
            deposit, deposit.copy(id = "receipt", source = TransactionSource.RECEIPT),
            deposit.copy(id = "recurring", source = TransactionSource.RECURRING),
            deposit.copy(id = "loan"), deposit.copy(id = "project"),
            deposit.copy(id = "usd", money = Money.of("40", Currency.USD)),
            deposit.copy(id = "early", date = day), deposit.copy(id = "future", date = later.plusDays(1)),
            deposit.copy(id = "archived", accountId = "old"), payment.copy(id = "allocated"), first,
        )
        val subset = group.copy(claims = group.claims.drop(1))
        assertEquals(listOf(deposit), subset.linkCandidates(candidates, later, setOf("bank"), setOf("loan", "project")))
        assertEquals(emptyList<Transaction>(), group.copy(claims = emptyList()).linkCandidates(candidates, later, setOf("bank"), emptySet()))
    }

    @Test fun partialAmountIsNeverIncreasedOrSilentlyClampedToSelection() {
        val subset = group.copy(claims = group.claims.drop(1))
        assertEquals(rsd("1200"), subset.repayment(null, subset.total))
        assertEquals(rsd("250.01"), subset.repayment("250,01", subset.total))
        assertEquals(rsd("250.01"), group.repayment("250,01", group.total))
        assertEquals(null, subset.repayment("250.01", rsd("250")))
        for (invalid in listOf("", "-1", "0", "0,00", "1,333", "1200.01", "1e3")) {
            assertEquals(null, subset.repayment(invalid, subset.total))
        }
    }

    @Test fun payerTotalsCombineRemainingClaimsInBothCurrencies() {
        val euros = Money.of("25", Currency.EUR)
        val foreign = first.copy(id = "e", money = euros, reimbursement = Reimbursement("FIRMA", euros))
        val other = first.copy(id = "z", reimbursement = Reimbursement("Tabby", rsd("50")))
        val groups = refundGroups(rows + payment + foreign + other, later)
        val payers = refundsByPayer(groups, Rates.EMPTY.plus(Currency.EUR, "100".toBigDecimal()))
        assertEquals(2, payers.size)
        val firm = payers.single { it.payer.equals("Firma", ignoreCase = true) }
        assertEquals(2, firm.count)
        assertEquals(listOf(Currency.EUR, Currency.RSD), firm.groups.map { it.currency })
        assertEquals(PendingTotals(listOf(rsd("3200")), Money.of("32", Currency.EUR)), firm.totals)
        assertEquals(listOf(rsd("50")), payers.single { it.payer == "Tabby" }.totals.amounts)
        val native = refundsByPayer(firm.groups, Rates.EMPTY).single().totals
        assertEquals(setOf(rsd("700"), euros), native.amounts.toSet())
        assertEquals(null, native.estimateEur)
    }

    @Test fun mixedCurrenciesStaySeparateEvenForSamePayer() {
        val euros = Money.of("25", Currency.EUR)
        val other = first.copy(id = "e", money = euros, reimbursement = Reimbursement("Firma", euros))
        val groups = refundGroups(rows + other, later)
        assertEquals(setOf(euros, group.total), groups.map { it.total }.toSet())
        assertThrows(IllegalArgumentException::class.java) { group.allocate(euros) }
        assertEquals(null, group.repayment("25", euros))
    }
}
