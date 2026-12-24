package app.kinjar.data

import app.kinjar.domain.*
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class ReimbursementRepositoryTest {
    private val db = testDb()
    private val clock = FixedClock(Instant.parse("2026-11-22T12:00:00Z"), ZoneId.of("Europe/Belgrade"))
    private val store = EventStore(db, "local", clock, Projector(db))
    private val repo = BudgetRepository(db, store, clock)
    private fun rsd(amount: Int) = Money.of(amount.toString(), Currency.RSD)
    private fun expense(id: String, payer: String = "Firma") = Transaction(
        id, TransactionType.EXPENSE, rsd(100), "cash", null, "cat-groceries", clock.today(), "", "", "me",
        TransactionSource.MANUAL, reimbursement = Reimbursement(payer, rsd(80)),
    )
    private fun income(id: String, vararg parts: Pair<String, Int>) = Transaction(
        id, TransactionType.INCOME, rsd(100), "cash", null, null, clock.today(), "", "", "me",
        TransactionSource.MANUAL, allocations = parts.associate { it.first to rsd(it.second) },
    )

    @Test fun `grouped partial payment and existing income affect balances once and survive replay`() = runTest {
        repo.setUp("Test", listOf(Account("cash", "Cash", Currency.RSD)))
        repo.add(expense("a"))
        repo.add(expense("b"))
        assertEquals(rsd(200), repo.home.first().spent)
        repo.add(income("p", "a" to 70, "b" to 30))
        assertEquals(rsd(100), repo.home.first().spent)
        assertEquals(rsd(0), repo.home.first().income)
        val original = income("q")
        repo.add(original)
        repo.edit(income("q", "a" to 10, "b" to 50), original)
        store.rebuild()
        val summary = repo.home.first()
        assertEquals(rsd(0), summary.balances["cash"])
        assertEquals(rsd(40), summary.income)
        assertEquals(rsd(40), summary.spent)
        assertEquals(mapOf("a" to rsd(0), "b" to rsd(0)), outstandingByExpense(repo.transactions.first()))
        repo.delete("q")
        assertEquals(rsd(10), outstanding(expense("a"), repo.transactions.first()))
        assertEquals(rsd(50), outstanding(expense("b"), repo.transactions.first()))
        assertEquals(rsd(100), repo.home.first().spent)
    }

    @Test fun `invalid links and stale or destructive changes roll back atomically`() = runTest {
        repo.setUp("Test", listOf(Account("cash", "Cash", Currency.RSD)))
        repo.add(expense("a"))
        repo.add(expense("b", "Tata"))
        repo.add(income("p", "a" to 60))
        val digest = store.currentDigest()
        assertTrue(runCatching { repo.add(income("q", "a" to 21)) }.isFailure)
        assertTrue(runCatching { repo.add(income("q", "a" to 10, "b" to 20)) }.isFailure)
        assertTrue(runCatching { repo.add(income("q", "missing" to 10)) }.isFailure)
        assertTrue(runCatching { repo.add(income("q", "b" to 10).copy(date = clock.today().minusDays(1))) }.isFailure)
        assertTrue(runCatching { repo.delete("a") }.isFailure)
        assertTrue(runCatching { repo.edit(expense("a").copy(reimbursement = null)) }.isFailure)
        assertTrue(runCatching { repo.edit(expense("a").copy(reimbursement = Reimbursement("Firma", rsd(59)))) }.isFailure)
        assertTrue(runCatching { repo.edit(income("p"), income("p")) }.isFailure)
        assertEquals(digest, store.currentDigest())
        repo.edit(income("p"), income("p", "a" to 60))
        repo.delete("a")
        assertNull(repo.transaction("a"))
    }

    @Test fun `new sync operations protect both sides and history restores their links`() = runTest {
        repo.setUp("Test", listOf(Account("cash", "Cash", Currency.RSD)))
        val initial = store.snapshot()
        store.activate("user", "family", "dataset", repo.currentMember()!!.id, 1, initial, HistoryCodec.digest(HistoryCodec.encode(initial)), true)
        repo.add(expense("a"))
        repo.add(income("p", "a" to 40))
        val history = store.snapshot()
        store.validateHistory(history)
        val operation = history.decodedOperations().last()
        assertEquals(15, operation.version)
        assertEquals(operation, OperationCodec.decode(OperationCodec.encode(operation)))
        assertEquals(ResourceAccess.WRITE, operation.resources["transaction:a"])
        assertEquals(ResourceAccess.WRITE, operation.resources["transaction:p"])
        val anotherPayment = TransactionAdded(income("other", "a" to 70))
        val concurrent = SyncOperation("family", "dataset", "user", "other", 1, emptySet(),
            operationResources(listOf(anotherPayment), db), listOf(OperationEvent("other-event", "other", 1, clock.now().toEpochMilli(), anotherPayment)))
        assertTrue(ConflictResolver.collides(operation, concurrent))
        assertEquals(ResourceAccess.WRITE, operationResources(listOf(TransactionDeleted("p")), db)["transaction:a"])
        val other = testDb()
        val restore = EventStore(other, "fresh", clock, Projector(other))
        restore.restoreLocal(history, restore.currentDigest())
        assertEquals(rsd(40), outstanding(expense("a"), BudgetRepository(other, restore, clock).transactions.first()))
    }

    @Test fun `payment sheet detects concurrent partial return and changed payer before saving`() = runTest {
        repo.setUp("Test", listOf(Account("cash", "Cash", Currency.RSD)))
        val a = expense("a")
        repo.add(a)
        val payment = income("p", "a" to 10).copy(money = rsd(10), paidBy = repo.currentMember()!!.id)
        repo.edit(expense("a", "Tata"), a)
        assertTrue(runCatching { repo.recordReimbursement(payment, listOf(a), mapOf("a" to rsd(80))) }.exceptionOrNull() is StaleTransaction)
        repo.edit(a)
        repo.recordReimbursement(payment, listOf(a), mapOf("a" to rsd(80)))
        val existing = income("q")
        repo.add(existing)
        val linked = income("q", "a" to 20)
        assertTrue(runCatching { repo.recordReimbursement(linked, listOf(a), mapOf("a" to rsd(80)), existing) }.exceptionOrNull() is StaleTransaction)
        repo.recordReimbursement(linked, listOf(a), mapOf("a" to rsd(70)), existing)
        assertEquals(rsd(50), outstanding(a, repo.transactions.first()))
    }

    @Test fun `an editor opened before payment cannot silently reassign or resize a paid claim`() = runTest {
        repo.setUp("Test", listOf(Account("cash", "Cash", Currency.RSD)))
        val original = expense("a")
        repo.add(original)
        repo.add(income("p", "a" to 10))
        val digest = store.currentDigest()
        for (claim in listOf(Reimbursement("Tata", rsd(80)), Reimbursement("Firma", rsd(60)))) {
            val failure = runCatching { repo.edit(original.copy(reimbursement = claim), original) }.exceptionOrNull()
            assertTrue(failure is StaleTransaction)
        }
        assertEquals(digest, store.currentDigest())
        repo.edit(original.copy(note = "corrected"), original)
        assertEquals(rsd(70), outstanding(original, repo.transactions.first()))
    }

    @Test fun `a payment cannot move into the future and reserve a balance hidden from the sheet`() = runTest {
        repo.setUp("Test", listOf(Account("cash", "Cash", Currency.RSD)))
        repo.add(expense("a"))
        val payment = income("p", "a" to 40)
        repo.add(payment)
        val future = payment.copy(date = clock.today().plusDays(1))
        assertTrue(runCatching { repo.edit(future, payment) }.isFailure)
        assertEquals(payment, repo.transaction("p"))
        repo.edit(future.copy(allocations = emptyMap()), payment)
        assertEquals(rsd(80), outstanding(expense("a"), repo.transactions.first()))
    }

    @Test fun `two simultaneous partial payments from the same snapshot cannot double book`() = runTest {
        repo.setUp("Test", listOf(Account("cash", "Cash", Currency.RSD)))
        val original = expense("a")
        repo.add(original)
        val member = repo.currentMember()!!.id
        val attempts = listOf("p", "q").map { id ->
            async {
                val payment = income(id, "a" to 10).copy(money = rsd(10), paidBy = member)
                runCatching { repo.recordReimbursement(payment, listOf(original), mapOf("a" to rsd(80))) }
            }
        }.awaitAll()
        assertEquals(1, attempts.count { it.isSuccess })
        assertEquals(1, attempts.count { it.exceptionOrNull() is StaleTransaction })
        store.rebuild()
        assertEquals(rsd(70), outstanding(original, repo.transactions.first()))
        assertEquals(rsd(90), repo.home.first().spent)
    }

    @Test fun `a euro claim rejects dinars and one cent overpayment and closes exactly on the last cent`() = runTest {
        repo.setUp("Test", listOf(Account("cash", "Cash", Currency.RSD), Account("eur", "Euro", Currency.EUR)))
        fun eur(value: String) = Money.of(value, Currency.EUR)
        val claim = expense("a").copy(accountId = "eur", money = eur("10.01"),
            reimbursement = Reimbursement("Firma", eur("10.01")))
        fun payment(id: String, value: String) = income(id).copy(accountId = "eur", money = eur(value),
            allocations = mapOf("a" to eur(value)))
        repo.add(claim)
        repo.add(payment("first", "10.00"))
        val digest = store.currentDigest()
        assertTrue(runCatching { repo.add(income("dinars", "a" to 1)) }.isFailure)
        assertTrue(runCatching { repo.add(payment("last", "0.02")) }.isFailure)
        assertEquals(digest, store.currentDigest())
        repo.add(payment("last", "0.01"))
        store.rebuild()
        assertEquals(eur("0"), outstanding(claim, repo.transactions.first()))
        assertEquals(eur("0"), repo.home.first().balances["eur"])
    }

    @Test fun `one expense cannot be tracked for both project and personal reimbursement in either order`() = runTest {
        repo.setUp("Test", listOf(Account("cash", "Cash", Currency.RSD)))
        val projects = ProjectRepository(db, store, clock)
        projects.save(Project("work", "Work", Currency.RSD, sourceCategoryIds = setOf("cat-groceries")))
        fun cost(id: String) = ProjectCost("cost-$id", "work", null, rsd(100), rsd(100), clock.today(), "", id,
            unpaid = true, reimbursable = true)
        repo.add(expense("a").copy(reimbursement = null))
        projects.record(listOf(cost("a")))
        assertTrue(runCatching { repo.edit(expense("a")) }.exceptionOrNull() is ProjectReimbursementConflict)
        repo.add(expense("b"))
        assertTrue(runCatching { projects.record(listOf(cost("b"))) }.isFailure)
        store.validateHistory(store.snapshot())
    }

    @Test fun `nonpositive amounts wrong types and currencies are rejected`() {
        assertThrows(IllegalArgumentException::class.java) { income("p", "a" to 101) }
        assertThrows(IllegalArgumentException::class.java) { income("p", "a" to 0) }
        assertThrows(IllegalArgumentException::class.java) { expense("a").copy(allocations = mapOf("b" to rsd(1))) }
        assertThrows(IllegalArgumentException::class.java) { expense("a").copy(reimbursement = Reimbursement("Tata", rsd(101))) }
        assertThrows(IllegalArgumentException::class.java) { expense("a").copy(money = Money.of("100", Currency.EUR)) }
        assertThrows(IllegalArgumentException::class.java) { Reimbursement(" ", rsd(50)) }
    }
}
