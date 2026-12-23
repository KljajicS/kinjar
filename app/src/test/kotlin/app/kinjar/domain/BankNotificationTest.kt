package app.kinjar.domain

import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BankNotificationTest {
    @Test
    fun `Yettel incoming account payment reads grouped amount and available balance with or without accents`() {
        val title = "Uplata na tekući račun"
        for (body in listOf(
            "Na tvoj tekuci racun je uplaceno 6,000.00 RSD. Trenutno raspolozivo stanje je: 123,456.78 RSD.",
            "Na tvoj tekući račun je uplaćeno 6,000.00 RSD. Trenutno raspoloživo stanje je: 123,456.78 RSD.",
        )) {
            assertTrue(BankNotificationParser.shouldCapture(title, body))
            val parsed = BankNotificationParser.parse(BankApp.YETTEL, title, body)
            assertEquals(TransactionType.INCOME, parsed.direction)
            assertEquals(Money.of("6000", Currency.RSD), parsed.money)
            assertEquals(ReportedBankBalance(BigDecimal("123456.78"), Currency.RSD, true), parsed.balances.single())
            assertNull(parsed.date)
            assertNull(parsed.transactionTime)
            assertNull(parsed.counterparty)
            assertFalse(parsed.requiresConfirmation)
            assertFalse(BankNotificationParser.shouldCapture("OTP", body))
            assertNull(BankNotificationParser.parse(BankApp.RAIFFEISEN, title, body).direction)
        }
    }

    @Test
    fun `Raiffeisen business payment request suggests an expense pending confirmation`() {
        val title = "Raiffeisen banka"
        for (amount in listOf("18900", "6000")) {
            val body = "Iznos ${amount}RSD| Primalac: TEST| Datum 21.12.2026.| " +
                "Prijavite se u Moja mBanka Biznis i potvrdite placanje tako što cete odabrati „Token“, " +
                "zatim „Pouzdana autentifikacija“."
            assertTrue(BankNotificationParser.shouldCapture(title, body))
            val parsed = BankNotificationParser.parse(BankApp.RAIFFEISEN, title, body)
            assertTrue(parsed.requiresConfirmation)
            assertEquals(TransactionType.EXPENSE, parsed.direction)
            assertEquals(Money.of(amount, Currency.RSD), parsed.money)
            assertEquals("TEST", parsed.counterparty)
            assertEquals(LocalDate.of(2026, 12, 21), parsed.date)
            assertNull(parsed.transactionTime)
            assertTrue(parsed.balances.isEmpty())
            assertFalse(BankNotificationParser.shouldCapture(title, "$body OTP"))
            assertFalse(BankNotificationParser.parse(BankApp.YETTEL, title, body).requiresConfirmation)
        }
    }

    @Test
    fun `Raiffeisen USD purchase uses EUR balance difference rounded to cents`() {
        val parsed = BankNotificationParser.parse(BankApp.RAIFFEISEN, "", """
            Koriscenje kartice 4054**2758
            Datum: 04.12.2026 09:23:02
            Iznos: 200,00 USD
            Mesto: ANTHROPIC* CLAUDE SUB +14152360599 US
            Stanje: 18.433,22978
        """.trimIndent())
        assertEquals(Money.of("200", Currency.USD), parsed.money)
        assertEquals(ReportedBankBalance(BigDecimal("18433.22978"), Currency.EUR, false), parsed.balances.single())
        assertEquals(Money.of("172.00", Currency.EUR), parsed.amountFromBalance(Money.of("18605.23", Currency.EUR)))
        assertNull(parsed.amountFromBalance(Money.of("18433.23", Currency.EUR)))
        assertNull(parsed.amountFromBalance(Money.of("18000", Currency.EUR)))
        assertNull(parsed.amountFromBalance(Money.of("18605.23", Currency.RSD)))
        assertNull(parsed.copy(balances = emptyList()).amountFromBalance(Money.of("18605.23", Currency.EUR)))
        assertNull(parsed.copy(direction = TransactionType.INCOME).amountFromBalance(Money.of("18605.23", Currency.EUR)))
        assertNull(parsed.copy(money = Money.of("200", Currency.EUR)).amountFromBalance(Money.of("18605.23", Currency.EUR)))
    }

    @Test
    fun `Yettel account debit notification is captured and parsed`() {
        val title = "Zaduženje po tekućem računu"
        val body = "Tvoj tekuci racun je zaduzen za 400.00 RSD. Trenutno raspolozivo stanje je: 7,491.25 RSD."
        assertTrue(BankNotificationParser.shouldCapture(title, body))
        val parsed = BankNotificationParser.parse(BankApp.YETTEL, title, body)
        assertEquals(TransactionType.EXPENSE, parsed.direction)
        assertEquals(Money.of("400.00", Currency.RSD), parsed.money)
        assertEquals(listOf(ReportedBankBalance(BigDecimal("7491.25"), Currency.RSD, available = true)), parsed.balances)
        assertNull(parsed.counterparty)
        assertNull(parsed.date)
        assertNull(parsed.transactionTime)
    }

    @Test
    fun `Yettel account debit supports accents and grouped amounts without capturing authentication`() {
        val body = "Tvoj tekući račun je zadužen za 1,400.00 RSD. Trenutno raspoloživo stanje je: 6,491.25 RSD."
        assertTrue(BankNotificationParser.shouldCapture("Zaduženje po tekućem računu", body))
        val parsed = BankNotificationParser.parse(BankApp.YETTEL, "", body)
        assertEquals(Money.of("1400", Currency.RSD), parsed.money)
        assertEquals(BigDecimal("6491.25"), parsed.balances.single().amount)
        assertFalse(BankNotificationParser.shouldCapture("OTP", body))
        assertFalse(BankNotificationParser.shouldCapture("Zaduženje po tekućem računu", "Trenutno raspolozivo stanje je: 7,491.25 RSD."))
        assertNull(BankNotificationParser.parse(BankApp.RAIFFEISEN, "", body).direction)
    }

    @Test
    fun `Raiffeisen card balance inherits payment currency and keeps original precision`() {
        val body = """
            Koriscenje kartice 0000**0000
            Datum: 26.11.2026 00:23:13
            Iznos: 1.250,00 RSD
            Mesto: MERCHANT BEOGRAD RS
            Stanje: 821,63941
        """.trimIndent()
        val parsed = BankNotificationParser.parse(BankApp.RAIFFEISEN, "Raiffeisen banka", body)
        assertTrue(BankNotificationParser.shouldCapture("Raiffeisen banka", body))
        assertEquals(TransactionType.EXPENSE, parsed.direction)
        assertEquals(Money.of("1250", Currency.RSD), parsed.money)
        assertEquals(LocalDateTime.of(2026, 11, 26, 0, 23, 13), parsed.transactionTime)
        assertEquals(ReportedBankBalance(BigDecimal("821.63941"), Currency.RSD, available = false), parsed.balances.single())
    }

    @Test
    fun `Raiffeisen incoming payment is distinct from purchases`() {
        val parsed = BankNotificationParser.parse(BankApp.RAIFFEISEN, "Raiffeisen banka", """
            Imate uplatu po računu 0000**0000 za PRIMALAC
            Platilac: POŠILJALAC
            Iznos:11.617,60 RSD
            Datum: 26.11.2026
        """.trimIndent())
        assertEquals(TransactionType.INCOME, parsed.direction)
        assertEquals("POŠILJALAC", parsed.counterparty)
        assertEquals(Money.of("11617.60", Currency.RSD), parsed.money)
        assertNull(parsed.transactionTime)
    }

    @Test
    fun `Yettel purchase and balances use different decimal conventions`() {
        val parsed = BankNotificationParser.parse(BankApp.YETTEL, "Transakcija je izvršena", """
            Karticom 0000****0000, iznos: 4,237.46 RSD,
            26.11.2026, MERCHANT 205 RUMA RUMA .
            Trenutno raspolozivo: 30.201,82 RSD 0,00
            EUR .
        """.trimIndent())
        assertEquals(TransactionType.EXPENSE, parsed.direction)
        assertEquals(Money.of("4237.46", Currency.RSD), parsed.money)
        assertEquals("MERCHANT 205 RUMA RUMA", parsed.counterparty)
        assertEquals(listOf(
            ReportedBankBalance(BigDecimal("30201.82"), Currency.RSD, available = true),
            ReportedBankBalance(BigDecimal("0.00"), Currency.EUR, available = true),
        ), parsed.balances)
        assertNull(parsed.transactionTime)
    }

    @Test
    fun `Yettel ATM withdrawal prefills the transfer amount`() {
        val title = "Transakcija je izvršena"
        val body = "Karticom 0000****0000, isplata: 10,000.00 RSD, 05.12.2026, ATM TEST . Trenutno raspolozivo: 123,45 RSD"
        assertTrue(BankNotificationParser.shouldCapture(title, body))
        val parsed = BankNotificationParser.parse(BankApp.YETTEL, title, body)
        assertTrue(parsed.cashWithdrawal)
        assertEquals(TransactionType.TRANSFER, parsed.direction)
        assertEquals(Money.of("10000", Currency.RSD), parsed.money)
    }

    @Test
    fun `unknown transfer remains reviewable and authentication is ignored`() {
        val transfer = "Prenos sredstava: Iznos: 100,00 EUR"
        assertTrue(BankNotificationParser.shouldCapture("", transfer))
        assertNull(BankNotificationParser.parse(BankApp.YETTEL, "", transfer).direction)
        assertFalse(BankNotificationParser.shouldCapture("OTP", "Potvrdite transakciju. Iznos: 100,00 EUR"))
        val cash = BankNotificationParser.parse(BankApp.RAIFFEISEN, "", "Mesto: ATM CENTAR\nIznos: 100,00 EUR")
        assertEquals(TransactionType.TRANSFER, cash.direction)
    }
}
