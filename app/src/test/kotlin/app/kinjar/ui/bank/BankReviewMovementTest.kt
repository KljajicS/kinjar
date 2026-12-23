package app.kinjar.ui.bank

import app.kinjar.domain.Account
import app.kinjar.domain.Currency
import app.kinjar.domain.Money
import app.kinjar.domain.Transaction
import app.kinjar.domain.TransactionSource
import app.kinjar.domain.TransactionType
import app.kinjar.domain.bankMovement
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BankReviewMovementTest {
    private val bank = Account("bank", "Bank", Currency.RSD)
    private val other = Account("other", "Other", Currency.EUR)
    private val rsd = Money.of("2350", Currency.RSD)
    private val eur = Money.of("20", Currency.EUR)

    @Test
    fun `manual edits survive changing accounts and returning to a currency including a cleared field`() {
        val edits = BankReviewAmounts().edit(null, "2350").select(Currency.RSD)
            .select(Currency.EUR).edit(Currency.EUR, "20.00").select(Currency.RSD)
        assertNull(edits[null])
        assertNull(edits[Currency.USD])
        assertEquals("2350", edits[Currency.RSD])
        assertEquals("20.00", edits[Currency.EUR])
        assertEquals("", edits.edit(Currency.RSD, "").select(Currency.RSD)[Currency.RSD])
    }

    @Test
    fun `returning to expense or income ignores the transfer direction and the second amount`() {
        for (type in listOf(TransactionType.EXPENSE, TransactionType.INCOME)) {
            val review = BankReviewMovement(type, true, bank, other, rsd, eur)
            assertEquals(bank, review.source)
            assertNull(review.destination)
            assertEquals(rsd, review.sent)
            assertNull(review.received)
            assertEquals(if (type == TransactionType.INCOME) rsd else -rsd, review.signed)
        }
    }

    @Test
    fun `reversing FX transfer keeps amounts with accounts and links against the correct bank movement`() {
        for (incoming in listOf(true, false)) {
            val review = BankReviewMovement(TransactionType.TRANSFER, incoming, bank, other, rsd, eur)
            val saved = Transaction("transfer", TransactionType.TRANSFER, requireNotNull(review.sent),
                requireNotNull(review.source).id, review.destination?.id, null, LocalDate.of(2026, 12, 5),
                "", "", "member", TransactionSource.MANUAL, review.received)
            assertEquals(if (incoming) rsd else -rsd, saved.bankMovement(bank.id))
            assertEquals(if (incoming) -eur else eur, saved.bankMovement(other.id))
            assertEquals(saved.bankMovement(bank.id), review.signed)
        }
    }

    @Test
    fun `incoming transfer can link before choosing the other account and same currency needs only one amount`() {
        val pending = BankReviewMovement(TransactionType.TRANSFER, true, bank, null, rsd, null)
        assertEquals(bank, pending.destination)
        assertEquals(rsd, pending.signed)
        val cash = Account("cash", "Cash", Currency.RSD)
        val review = BankReviewMovement(TransactionType.TRANSFER, true, bank, cash, rsd, null)
        assertEquals(cash, review.source)
        assertEquals(bank, review.destination)
        assertEquals(rsd, review.sent)
        assertNull(review.received)
    }
}
