package app.kinjar.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import app.kinjar.data.BudgetRepository
import app.kinjar.data.EventStore
import app.kinjar.data.FixedClock
import app.kinjar.data.Projector
import app.kinjar.data.testDb
import app.kinjar.domain.Account
import app.kinjar.domain.AccountKind
import app.kinjar.domain.Currency
import app.kinjar.domain.Money
import app.kinjar.domain.Reimbursement
import app.kinjar.domain.Transaction
import app.kinjar.domain.TransactionSource
import app.kinjar.domain.TransactionType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val clock = FixedClock(Instant.parse("2026-10-14T10:00:00Z"), ZoneId.of("Europe/Belgrade"))
    private val db = testDb()
    private val repo = BudgetRepository(db, EventStore(db, "dev-1", clock, Projector(db)), clock, "dev-1")

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    private val models = mutableListOf<ViewModel>()
    @After fun tearDown() {
        runTest(dispatcher) { models.forEach { it.viewModelScope.coroutineContext[Job]?.cancelAndJoin() } }
        Dispatchers.resetMain()
    }

    @Test
    fun `state reflects repository`() = runTest(dispatcher) {
        repo.setUp("S", listOf(Account("cash", "Cash", Currency.RSD, AccountKind.SPENDING), Account("card", "Card", Currency.RSD), Account("old", "Old", Currency.RSD)))
        val m = repo.currentMember()!!.id
        repo.add(Transaction("t1", TransactionType.INCOME, Money.of("1000", Currency.RSD), "cash", null, null, LocalDate.of(2026, 10, 1), "", "", m, TransactionSource.MANUAL))
        repo.add(Transaction("t2", TransactionType.EXPENSE, Money.of("250", Currency.RSD), "cash", null, "cat-fun", LocalDate.of(2026, 10, 14), "", "Cinema", m, TransactionSource.MANUAL))
        repo.reorderAccounts(listOf("card", "old", "cash"))
        repo.archiveAccount("old")
        val vm = HomeViewModel(repo, clock).also { models += it }
        val s = vm.state.filterNotNull().first()
        assertEquals(Money.of("750", Currency.RSD), s.summary.savingsRsd)
        assertEquals(Money.of("750", Currency.RSD), s.summary.difference)
        assertEquals(listOf("card" to Money.of("0", Currency.RSD), "cash" to Money.of("750", Currency.RSD)), s.accounts.map { it.account.id to it.balance })
        assertEquals("Old", s.accountNames["old"])
        assertEquals("Cinema", s.recent.first().transaction.merchant)
        assertEquals(m, s.currentMemberId)
    }

    @Test
    fun `home includes older claims and ignores repayments dated after today`() = runTest(dispatcher) {
        repo.setUp("S", listOf(Account("cash", "Cash", Currency.RSD)))
        val member = repo.currentMember()!!.id
        val full = Money.of("500", Currency.RSD)
        val expense = Transaction("claim", TransactionType.EXPENSE, full, "cash", null, "cat-fun",
            LocalDate.of(2026, 9, 30), "", "Office", member, TransactionSource.MANUAL,
            reimbursement = Reimbursement("Firma", full))
        repo.add(expense)
        val payment = Transaction("payment", TransactionType.INCOME, Money.of("200", Currency.RSD), "cash",
            null, null, LocalDate.of(2026, 10, 1), "", "Firma", member, TransactionSource.MANUAL,
            allocations = mapOf(expense.id to Money.of("200", Currency.RSD)))
        repo.add(payment)
        // A payment already recorded on another day can appear future-dated after a clock change.
        val now = clock.instant
        clock.instant = now.plusSeconds(86400)
        repo.add(payment.copy(id = "future", date = clock.today()))
        clock.instant = now
        repeat(5) { repo.add(expense.copy(id = "other$it", date = LocalDate.of(2026, 10, 2), reimbursement = null)) }
        val vm = HomeViewModel(repo, clock).also { models += it }
        val state = vm.state.filterNotNull().first()
        assertEquals(false, state.recent.any { it.transaction.id == expense.id })
        assertEquals(mapOf("claim" to Money.of("300", Currency.RSD)), state.outstanding)
        assertEquals(emptyList<Money>(), state.monthlyOutstanding)
        assertEquals(Money.zero(Currency.RSD), state.summary.income)
        assertEquals(Money.of("-2500", Currency.RSD), state.summary.difference)
        assertEquals(Money.of("-2800", Currency.RSD), state.summary.savingsRsd)
    }

    @Test
    fun `card includes only the unpaid share of purchases this month`() = runTest(dispatcher) {
        repo.setUp("S", listOf(Account("cash", "Cash", Currency.RSD)))
        val member = repo.currentMember()!!.id
        val full = Money.of("500", Currency.RSD)
        val current = Transaction("current", TransactionType.EXPENSE, full, "cash", null, "cat-fun",
            LocalDate.of(2026, 10, 1), "", "Office", member, TransactionSource.MANUAL,
            reimbursement = Reimbursement("Firma", full))
        repo.add(current.copy(id = "old", date = current.date.minusDays(1)))
        repo.add(current)
        val part = Money.of("200", Currency.RSD)
        repo.add(Transaction("paid", TransactionType.INCOME, part, "cash", null, null, current.date, "", "Firma",
            member, TransactionSource.MANUAL, allocations = mapOf(current.id to part)))
        val vm = HomeViewModel(repo, clock).also { models += it }
        val state = vm.state.filterNotNull().first()
        assertEquals(listOf(full - part), state.monthlyOutstanding)
        assertEquals(mapOf("old" to full, "current" to full - part), state.outstanding)
        assertEquals(full - part, state.summary.spent)
    }
}
