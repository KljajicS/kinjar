package app.kinjar.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SchemaTest {
    @Test fun `upgrading from 0_7_6 preserves expenses without creating a reimbursement`() {
        val driver = app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver(app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver.IN_MEMORY)
        try {
            driver.execute(null, """CREATE TABLE tx (
                id TEXT PRIMARY KEY, type TEXT, amount TEXT, currency TEXT, account_id TEXT, to_account_id TEXT,
                category_id TEXT, date TEXT, note TEXT, merchant TEXT, paid_by TEXT, source TEXT, edited_at INTEGER,
                received_amount TEXT, received_currency TEXT)""", 0)
            driver.execute(null, """INSERT INTO tx VALUES ('old','EXPENSE','4800.00','RSD','cash',NULL,
                'food','2026-12-01','','Shop','member','MANUAL',1,NULL,NULL)""", 0)
            app.kinjar.data.db.KinjarDb.Schema.migrate(driver, 22, 23)
            val row = app.kinjar.data.db.KinjarDb(driver).txQueries.byId("old").executeAsOne()
            assertEquals("4800.00", row.amount)
            assertEquals("Shop", row.merchant)
            assertEquals(null, row.reimbursement)
            assertEquals(null, row.allocations)
        } finally {
            driver.close()
        }
    }

    @Test fun `notification recovery migration preserves existing bank opt in`() {
        val driver = app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver(app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver.IN_MEMORY)
        try {
            driver.execute(null, "CREATE TABLE account (id TEXT PRIMARY KEY, archived INTEGER NOT NULL)", 0)
            driver.execute(null, "INSERT INTO account VALUES ('card', 0)", 0)
            app.kinjar.data.db.KinjarDb.Schema.migrate(driver, 19, 21)
            driver.execute(null, "INSERT INTO bank_binding VALUES ('card', 'YETTEL')", 0)
            app.kinjar.data.db.KinjarDb.Schema.migrate(driver, 21, 22)
            val queries = app.kinjar.data.db.KinjarDb(driver).bankInboxQueries
            assertEquals("YETTEL", queries.bindings().executeAsOne().bank)
            assertEquals(0L, queries.enabledSince("YETTEL").executeAsOne().min)
        } finally {
            driver.close()
        }
    }

    @Test fun `account appearance migration preserves existing account fields`() {
        val driver = app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver(app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver.IN_MEMORY)
        try {
            driver.execute(null, "CREATE TABLE account (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, currency TEXT NOT NULL, kind TEXT NOT NULL, archived INTEGER NOT NULL DEFAULT 0, position INTEGER, excluded_from_goals INTEGER NOT NULL DEFAULT 0)", 0)
            driver.execute(null, "INSERT INTO account VALUES ('a', 'Cash', 'RSD', 'SPENDING', 1, 4, 1)", 0)
            app.kinjar.data.db.KinjarDb.Schema.migrate(driver, 18, 19)
            val account = app.kinjar.data.db.KinjarDb(driver).accountQueries.byId("a").executeAsOne()
            assertEquals("Cash", account.name)
            assertEquals(1L, account.archived)
            assertEquals(4L, account.position)
            assertEquals(1L, account.excluded_from_goals)
            assertEquals(null, account.icon)
            assertEquals(null, account.color)
        } finally {
            driver.close()
        }
    }

    @Test
    fun `fresh database has no events and seq starts at zero`() {
        val db = testDb()
        assertEquals(0L, db.eventQueries.count().executeAsOne())
        assertEquals(0L, db.eventQueries.lastSeq("dev-1").executeAsOne().max_seq ?: 0L)
    }
}
