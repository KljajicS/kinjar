package app.kinjar.ui.home

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import app.kinjar.domain.Currency
import app.kinjar.domain.Money
import app.kinjar.domain.Reimbursement
import app.kinjar.domain.Transaction
import app.kinjar.domain.TransactionSource
import app.kinjar.domain.TransactionType
import java.time.LocalDate

class ActivityFiltersTest {
    private val day = LocalDate.of(2026, 10, 18)
    private val expense = Transaction("tx", TransactionType.EXPENSE, Money.of("10", Currency.RSD),
        "cash", null, "food", day, "", "", "member", TransactionSource.MANUAL)

    @Test fun `dates include both endpoints and combine with category and type`() {
        assertTrue(matchesActivity(expense, day, day, "food", "EXPENSE"))
        assertFalse(matchesActivity(expense, day.plusDays(1), null, null, null))
        assertFalse(matchesActivity(expense, null, day.minusDays(1), null, null))
        assertFalse(matchesActivity(expense, day, day, "other", "EXPENSE"))
        assertFalse(matchesActivity(expense, day, day, "food", "INCOME"))
    }

    @Test fun `unfiltered history includes every transaction type and uncategorized entries`() {
        TransactionType.entries.forEach { type ->
            val tx = expense.copy(type = type, categoryId = null, toAccountId = if (type == TransactionType.TRANSFER) "bank" else null)
            assertTrue(matchesActivity(tx, null, null, null, null))
            assertTrue(matchesActivity(tx, null, null, null, type.name))
            assertFalse(matchesActivity(tx, null, null, "food", null))
        }
    }

    @Test fun `partially repaid expense is pending until the last payment`() {
        val claim = expense.copy(reimbursement = Reimbursement("Firma", expense.money))
        val left = Money.of("4", Currency.RSD)
        val settled = Money.zero(Currency.RSD)
        assertTrue(matchesActivity(claim, day, day, "food", PENDING_REFUND, left))
        assertFalse(matchesActivity(claim, day, day, "food", REIMBURSED, left))
        assertFalse(matchesActivity(claim, day, day, "other", PENDING_REFUND, left))
        assertTrue(matchesActivity(claim, day, day, null, REIMBURSED, settled))
        assertFalse(matchesActivity(claim, day, day, null, PENDING_REFUND, settled))
        assertFalse(matchesActivity(expense, null, null, null, REIMBURSED))
    }

    @Test fun `only deposits with a personal share appear as income`() {
        val payment = expense.copy(id = "repayment", type = TransactionType.INCOME,
            allocations = mapOf(expense.id to expense.money))
        val mixed = payment.copy(money = Money.of("100", Currency.RSD))
        assertTrue(matchesActivity(payment, null, null, null, REFUND_PAYMENT))
        assertFalse(matchesActivity(payment, null, null, null, "INCOME"))
        assertTrue(matchesActivity(mixed, null, null, null, REFUND_PAYMENT))
        assertTrue(matchesActivity(mixed, null, null, null, "INCOME"))
        assertFalse(matchesActivity(expense, null, null, null, REFUND_PAYMENT))
    }
}
