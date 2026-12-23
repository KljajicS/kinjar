package app.kinjar.data

import app.kinjar.domain.Account
import app.kinjar.domain.AccountCreated
import app.kinjar.domain.BankApp
import app.kinjar.domain.Currency
import app.kinjar.domain.Member
import app.kinjar.domain.MemberCreated
import app.kinjar.domain.Money
import app.kinjar.domain.Transaction
import app.kinjar.domain.TransactionSource
import app.kinjar.domain.TransactionType
import app.kinjar.ui.bank.BankInboxState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class BankInboxTest {
    @Test
    fun `active Yettel card notifications recover once while respecting opt in and skipped alerts`() = runTest {
        val db = testDb()
        val store = EventStore(db, "phone", FixedClock(Instant.EPOCH, ZoneOffset.UTC), Projector(db))
        val inbox = BankInbox(db, store)
        val bank = BankApp.YETTEL
        store.append(AccountCreated(Account("card", "Card", Currency.RSD)))
        val body = "Karticom 0000****0000, iznos: 4,237.46 RSD, 26.11.2026, TEST."
        fun replay(time: Long) = inbox.capture(bank, "key", time, "Transakcija je izvršena", body, replay = true)
        assertEquals(BankCapture.DISABLED, replay(1))
        inbox.bind("card", bank)
        val start = db.bankInboxQueries.bindings().executeAsOne().enabled_at
        assertEquals(BankCapture.DISABLED, replay(start - 1))
        assertEquals(BankCapture.SAVED, replay(start))
        assertEquals(BankCapture.DUPLICATE, replay(start))
        val draft = inbox.drafts.first().single()
        assertEquals(TransactionType.EXPENSE, draft.parsed.direction)
        assertEquals(Money.of("4237.46", Currency.RSD), draft.parsed.money)
        inbox.skip(draft.alert.id)
        assertEquals(BankCapture.DUPLICATE, replay(start))
        inbox.bind("card", null)
        assertEquals(BankCapture.DISABLED, replay(start + 1))
        assertEquals(emptyList<BankDraft>(), inbox.drafts.first())
        assertEquals(0, db.txQueries.all().executeAsList().size)
    }

    @Test
    fun `diagnostics distinguish empty and filtered content without saving either`() {
        val db = testDb()
        val inbox = BankInbox(db, EventStore(db, "phone", FixedClock(Instant.EPOCH, ZoneOffset.UTC), Projector(db)))
        assertEquals(BankCapture.UNREADABLE, inbox.capture(BankApp.YETTEL, "key", 1, "Bank", " "))
        assertEquals(BankCapture.FILTERED, inbox.capture(BankApp.YETTEL, "key", 2, "OTP", "Iznos: 10,00 RSD"))
        assertEquals(0, db.bankInboxQueries.pending().executeAsList().size)
    }

    @Test
    fun `older scan results cannot overwrite a newer observation for the same bank`() {
        val latest = BankObservation(3, BankCapture.SAVED)
        val status = ListenerStatus().record(BankApp.YETTEL, latest)
            .record(BankApp.YETTEL, BankObservation(1, BankCapture.FILTERED))
            .record(BankApp.RAIFFEISEN, BankObservation(2, BankCapture.UNREADABLE))
        assertEquals(latest, status.last[BankApp.YETTEL])
        assertEquals(BankCapture.UNREADABLE, status.last[BankApp.RAIFFEISEN]?.outcome)
    }

    @Test
    fun `business payment request and matching Yettel credit can be reviewed as one transfer`() = runTest {
        val db = testDb()
        val clock = FixedClock(Instant.parse("2026-12-21T15:57:00Z"), ZoneOffset.UTC)
        val store = EventStore(db, "phone", clock, Projector(db))
        val inbox = BankInbox(db, store)
        val repo = BudgetRepository(db, store, clock, "phone")
        val accounts = listOf(Account("from", "Business", Currency.RSD), Account("to", "Personal", Currency.RSD))
        repo.setUp("Member", accounts)
        inbox.bind("from", BankApp.RAIFFEISEN)
        inbox.bind("to", BankApp.YETTEL)
        inbox.capture(BankApp.RAIFFEISEN, "request", 1L, "Raiffeisen banka",
            "Iznos 6000RSD| Primalac: TEST| Datum 21.12.2026.| Prijavite se u Moja mBanka Biznis i potvrdite plaćanje.")
        inbox.capture(BankApp.YETTEL, "credit", 2L, "Uplata na tekući račun",
            "Na tvoj tekuci racun je uplaceno 6,000.00 RSD. Trenutno raspolozivo stanje je: 12,345.67 RSD.")
        val state = BankInboxState(inbox.drafts.first(), inbox.bindings.first(), accounts)
        val request = state.forAccount("from").single()
        val credit = state.forAccount("to").single()
        assertEquals(TransactionType.EXPENSE, request.parsed.direction)
        assertEquals(TransactionType.INCOME, credit.parsed.direction)
        assertEquals(0, db.txQueries.all().executeAsList().size)
        val amount = requireNotNull(credit.parsed.money)
        val transfer = Transaction("transfer", TransactionType.TRANSFER, amount, "from", "to", null,
            requireNotNull(request.parsed.date), "", "", requireNotNull(repo.currentMember()).id, TransactionSource.MANUAL)
        repo.saveBankDraft(credit.alert.id, transfer, "to")
        repo.linkBankDraft(request.alert.id, transfer.id, "from", -requireNotNull(request.parsed.money))
        assertEquals(listOf(transfer.id), db.txQueries.all().executeAsList().map { it.id })
        assertEquals(emptyList<BankDraft>(), inbox.drafts.first())
    }

    @Test
    fun `Yettel account debit reaches review inbox once without creating a transaction`() = runTest {
        val db = testDb()
        val store = EventStore(db, "phone", FixedClock(Instant.EPOCH, ZoneOffset.UTC), Projector(db))
        val inbox = BankInbox(db, store)
        store.append(AccountCreated(Account("account", "Bank", Currency.RSD)))
        inbox.bind("account", BankApp.YETTEL)
        repeat(2) {
            inbox.capture(BankApp.YETTEL, "delivery", 1L, "Zaduženje po tekućem računu",
                "Tvoj tekuci racun je zaduzen za 400.00 RSD. Trenutno raspolozivo stanje je: 7,491.25 RSD.")
        }
        assertEquals(1, db.bankInboxQueries.pending().executeAsList().size)
        assertEquals(0, db.txQueries.all().executeAsList().size)
    }

    @Test
    fun `capture is opt in idempotent and cleared across dataset restore`() = runTest {
        val db = testDb()
        val store = EventStore(db, "phone", FixedClock(Instant.EPOCH, ZoneOffset.UTC), Projector(db))
        val inbox = BankInbox(db, store)
        store.append(AccountCreated(Account("account", "Bank", Currency.RSD)))
        fun capture() = inbox.capture(BankApp.RAIFFEISEN, "delivery", 1L, "Bank", "Iznos: 100,00 RSD")
        capture()
        assertEquals(0, db.bankInboxQueries.pending().executeAsList().size)
        db.bankInboxQueries.bindAccount("account", BankApp.RAIFFEISEN.name, 0L)
        repeat(2) { capture() }
        assertEquals(1, db.bankInboxQueries.pending().executeAsList().size)
        assertEquals(0, db.txQueries.all().executeAsList().size)
        store.restoreLocal(store.snapshot(), store.currentDigest())
        assertEquals(0, db.bankInboxQueries.pending().executeAsList().size)
        assertEquals(0, db.bankInboxQueries.bindings().executeAsList().size)
    }

    @Test
    fun `either side of a cross currency transfer can save then link the other side`() = runTest {
        for (incomingFirst in listOf(true, false)) {
            val db = testDb()
            val clock = FixedClock(Instant.EPOCH, ZoneOffset.UTC)
            val store = EventStore(db, "phone", clock, Projector(db))
            val inbox = BankInbox(db, store)
            val repo = BudgetRepository(db, store, clock, "phone")
            store.append(MemberCreated(Member("member", "Member", "phone")))
            store.append(AccountCreated(Account("eur", "Yettel", Currency.EUR)))
            store.append(AccountCreated(Account("rsd", "Raiffeisen", Currency.RSD)))
            inbox.bind("eur", BankApp.YETTEL)
            inbox.bind("rsd", BankApp.RAIFFEISEN)
            inbox.capture(BankApp.YETTEL, "first", 1L, "Bank", "Iznos: 100,00 EUR")
            inbox.capture(BankApp.RAIFFEISEN, "second", 2L, "Bank", "Iznos: 11.700,00 RSD")
            val alerts = db.bankInboxQueries.pending().executeAsList().associateBy { it.bank }
            val outgoing = alerts.getValue(BankApp.YETTEL.name).id
            val incoming = alerts.getValue(BankApp.RAIFFEISEN.name).id
            val send = Money.of("100", Currency.EUR)
            val receive = Money.of("11700", Currency.RSD)
            val t = Transaction("transfer", TransactionType.TRANSFER, send, "eur", "rsd", null,
                LocalDate.of(2026, 11, 26), "", "", "member", TransactionSource.MANUAL, receive)
            val first = if (incomingFirst) incoming else outgoing
            repo.saveBankDraft(first, t)
            val retry = runCatching { repo.saveBankDraft(first, t.copy(id = "duplicate")) }
            assertEquals(true, retry.isFailure)
            if (incomingFirst) repo.linkBankDraft(outgoing, t.id, "eur", -send)
            else repo.linkBankDraft(incoming, t.id, "rsd", receive)
            assertEquals(listOf(t.id), db.txQueries.all().executeAsList().map { it.id })
            assertEquals(0, db.bankInboxQueries.pending().executeAsList().size)
        }
    }
}
