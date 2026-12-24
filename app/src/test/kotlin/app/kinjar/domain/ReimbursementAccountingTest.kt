package app.kinjar.domain

import java.time.LocalDate
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class ReimbursementAccountingTest {
    @Test fun `split payments preserve every cent regardless of row order and currency`() {
        val random = Random(24122026)
        val day = LocalDate.of(2026, 12, 1)
        repeat(100) { trial ->
            val rows = mutableListOf<Transaction>()
            for (currency in listOf(Currency.EUR, Currency.RSD)) {
                fun money(cents: Int) = Money.of(cents.toBigDecimal().movePointLeft(2), currency)
                val id = currency.name
                val cost = random.nextInt(1, 500000)
                val claim = random.nextInt(1, cost + 1)
                val expense = Transaction(id, TransactionType.EXPENSE, money(cost), id, null, "food",
                    day, "", "", "member", TransactionSource.MANUAL, reimbursement = Reimbursement("Firma", money(claim)))
                rows += expense
                var left = claim
                var extraIncome = 0
                repeat(5) installment@{ index ->
                    if (left == 0) return@installment
                    val paid = if (index == 4 && trial % 2 == 0) left else random.nextInt(1, left + 1)
                    val extra = random.nextInt(0, 200)
                    extraIncome += extra
                    left -= paid
                    rows += Transaction("$id-$index", TransactionType.INCOME, money(paid + extra), id,
                        null, "salary", day.plusDays(index.toLong()), "", "", "member", TransactionSource.MANUAL,
                        allocations = mapOf(id to money(paid)))
                    val shuffled = rows.shuffled(random)
                    validateReimbursements(shuffled.associateBy { it.id })
                    assertEquals(money(left), outstandingByExpense(shuffled)[id])
                    val personal = shuffled.personalTransactions().filter { it.money.currency == currency }
                    fun sum(type: TransactionType) = personal.filter { it.type == type }.fold(money(0)) { a, b -> a + b.money }
                    assertEquals(money(cost - claim + left), sum(TransactionType.EXPENSE))
                    assertEquals(money(extraIncome), sum(TransactionType.INCOME))
                    assertEquals(money(extraIncome - cost + claim - left),
                        HomeCalculator.balances(listOf(Account(id, id, currency)), shuffled)[id])
                }
            }
        }
    }
}
