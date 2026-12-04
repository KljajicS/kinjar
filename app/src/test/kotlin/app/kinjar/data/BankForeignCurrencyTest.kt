package app.kinjar.data

import app.kinjar.domain.Account
import app.kinjar.domain.BankApp
import app.kinjar.domain.CategoryKind
import app.kinjar.domain.Currency
import app.kinjar.domain.Money
import app.kinjar.domain.Transaction
import app.kinjar.domain.TransactionSource
import app.kinjar.domain.TransactionType
import app.kinjar.domain.amountFromBalance
import app.kinjar.ui.bank.BankInboxState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class BankForeignCurrencyTest {
    @Test
    fun `USD purchase suggests EUR account and saves balance difference as expense`() = runTest {
        val db = testDb()
        val clock = FixedClock(Instant.parse("2026-12-05T08:00:00Z"), ZoneOffset.UTC)
        val store = EventStore(db, "phone", clock, Projector(db))
        val repo = BudgetRepository(db, store, clock, "phone")
        val inbox = BankInbox(db, store)
        val accounts = listOf(Account("eur", "EUR", Currency.EUR), Account("rsd", "RSD", Currency.RSD))
        repo.setUp("Member", accounts)
        val member = requireNotNull(repo.currentMember()).id
        val day = LocalDate.of(2026, 12, 4)
        repo.addCategory("Subscriptions", "#888888")
        val category = repo.categories.first().first { it.kind == CategoryKind.EXPENSE }.id
        accounts.forEach { inbox.bind(it.id, BankApp.RAIFFEISEN) }
        repo.add(Transaction("opening", TransactionType.INCOME, Money.of("18605.23", Currency.EUR),
            "eur", null, null, day.minusDays(1), "", "", member, TransactionSource.MANUAL))
        inbox.capture(BankApp.RAIFFEISEN, "usd", 1L, "Bank", """
            Koriscenje kartice 4054**2758
            Datum: 04.12.2026 09:23:02
            Iznos: 200,00 USD
            Mesto: ANTHROPIC* CLAUDE SUB
            Stanje: 18.433,22978
        """.trimIndent())
        val draft = inbox.drafts.first().single()
        val state = BankInboxState(listOf(draft), inbox.bindings.first(), accounts)
        assertEquals("eur", state.suggestedAccount(draft)?.id)
        assertEquals(emptyList<BankDraft>(), state.forAccount("rsd"))
        val charge = requireNotNull(draft.parsed.amountFromBalance(repo.financial.first().home.balances.getValue("eur")))
        repo.saveBankDraft(draft.alert.id, Transaction("purchase", TransactionType.EXPENSE, charge, "eur", null,
            category, day, "", "ANTHROPIC", member, TransactionSource.MANUAL), "eur", null)
        assertEquals(Money.of("172", Currency.EUR), repo.transaction("purchase")?.money)
        assertEquals(Money.of("18433.23", Currency.EUR), repo.financial.first().home.balances.getValue("eur"))
        assertEquals(emptyList<BankDraft>(), inbox.drafts.first())
    }
}
