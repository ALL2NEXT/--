package cn.campus.library.reminders

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.campus.library.data.ReminderSettings
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReminderDatabaseTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val today = LocalDate.of(2026, 12, 2)
    private val settings = ReminderSettings(true, reminderStages)

    private fun loan(account: String, dueDate: String = today.toString()) =
        CachedLoan(account, "record", "数据库的结构与秩序", "{}", "2026-11-01", dueDate, 0, 0)

    @Test fun migratesVersionOneKeysUsingCampusDates() = runBlocking {
        val name = "room-migration-${UUID.randomUUID()}.db"
        val due = Instant.parse("2026-12-01T16:30:00Z").toEpochMilli()
        val callback = object : SupportSQLiteOpenHelper.Callback(1) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE sent_notices (userId TEXT NOT NULL, id TEXT NOT NULL, PRIMARY KEY(userId, id))")
                db.execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
                db.execSQL("INSERT INTO room_master_table VALUES (42, '56bb5498398448bad1cebfbc3b2e1968')")
                db.execSQL("INSERT INTO sent_notices VALUES (?, ?)", arrayOf("alpha", "record:$due:0"))
            }
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = error("Unexpected upgrade")
        }
        FrameworkSQLiteOpenHelperFactory().create(SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name).callback(callback).build()).use { it.writableDatabase }
        val db = Room.databaseBuilder(context, ReminderDatabase::class.java, name)
            .addMigrations(ReminderDatabase.MIGRATION_1_2).build()
        try {
            val dao = db.reminders()
            assertTrue(dao.hasSent("alpha", listOf("record:2026-12-02:0")))
            assertFalse(dao.hasSent("beta", listOf("record:2026-12-02:0")))
            assertEquals(emptyList<CachedLoan>(), dao.loans("alpha"))
            assertNull(dao.state("alpha"))
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
        Unit
    }

    @Test fun roomAloneCanDeliverLateAndRefusedNotificationsAreNotConsumed() = runBlocking {
        withLocalDao { dao ->
            val cached = loan("alpha", "2026-12-04")
            dao.putLoans(listOf(cached))
            dao.putState(ReminderState("alpha", lastSyncedAt = 10, syncFailed = true))
            val available = dao.loans("alpha")
            val local = requireNotNull(dao.state("alpha")).settings
            val attempted = mutableListOf<ReminderNotice>()
            deliverReminders(dao, "alpha", available, local, today) { attempted.add(it); false }
            assertFalse(dao.hasSent("alpha", listOf("record:2026-12-04:3")))
            repeat(2) { deliverReminders(dao, "alpha", available, local, today) { attempted.add(it); true } }
            assertEquals(listOf(3, 3), attempted.map { it.stage })
            assertTrue(attempted.last().body.contains("还剩 2 天"))
            assertTrue(dao.hasSent("alpha", listOf("record:2026-12-04:3")))
            val overdue = mutableListOf<Int>()
            repeat(2) {
                deliverReminders(dao, "alpha", available, local, today.plusDays(3)) { overdue.add(it.stage); true }
            }
            assertEquals(listOf(-1), overdue)
        }
    }

    @Test fun dueDateChangeRemovalAndSettingChangesInvalidateOldNotifications() = runBlocking {
        withLocalDao { dao ->
            dao.putLoans(listOf(loan("alpha")))
            val initial = "record:2026-12-02:0"
            assertTrue(initial in validReminderIds(dao.loans("alpha"), settings, today))
            dao.remember(SentNotice("alpha", initial, 10))
            dao.putLoans(listOf(loan("alpha", "2026-12-03")))
            val changed = validReminderIds(dao.loans("alpha"), settings, today)
            assertFalse(initial in changed)
            assertTrue("record:2026-12-03:1" in changed)
            assertTrue(validReminderIds(dao.loans("alpha"), settings.copy(enabled = false), today).isEmpty())
            dao.removeLoan("alpha", "record")
            assertTrue(validReminderIds(dao.loans("alpha"), settings, today).isEmpty())
        }
    }

    @Test fun accountPartitionsKeepLoansSettingsAndDeduplicationIndependent() = runBlocking {
        withLocalDao { dao ->
            val alpha = loan("alpha")
            val beta = loan("beta", "2026-12-04")
            dao.putLoans(listOf(alpha, beta))
            dao.putState(ReminderState("alpha", enabled = false))
            assertEquals(listOf(beta), dao.loans("beta"))
            assertFalse(requireNotNull(dao.state("alpha")).enabled)
            assertNull(dao.state("beta"))
            val first = "record:2026-12-04:3"
            dao.remember(SentNotice("alpha", first, 1))
            var sent = 0
            deliverReminders(dao, "beta", dao.loans("beta"), settings, today) { sent++; true }
            assertEquals(1, sent)
            dao.clearLoans("alpha")
            assertEquals(listOf(beta), dao.loans("beta"))
        }
    }

    private suspend fun withLocalDao(test: suspend (ReminderDao) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder(context, ReminderDatabase::class.java).build()
        try { test(db.reminders()) } finally { db.close() }
    }
}
