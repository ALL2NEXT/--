package cn.campus.library.reminders

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import cn.campus.library.data.ReminderSettings
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "cached_loans", primaryKeys = ["userId", "id"])
data class CachedLoan(
    val userId: String, val id: String, val title: String, val bookJson: String,
    val borrowedDate: String, val dueDate: String, val createdAt: Long, val updatedAt: Long,
)

@Entity(tableName = "reminder_state", primaryKeys = ["userId"])
data class ReminderState(
    val userId: String, val enabled: Boolean = true, val stageMask: Int = 31, val settingsPending: Boolean = false,
    val lastSyncedAt: Long? = null, val syncFailed: Boolean = false,
) {
    val settings get() = ReminderSettings(enabled, reminderStages.filterIndexed { index, _ ->
        stageMask and (1 shl index) != 0
    })

    fun withSettings(value: ReminderSettings, pending: Boolean) = copy(
        enabled = value.enabled,
        stageMask = reminderStages.foldIndexed(0) { index, mask, stage ->
            if (stage in value.stages) mask or (1 shl index) else mask
        },
        settingsPending = pending,
    )
}

@Entity(tableName = "sent_notices", primaryKeys = ["userId", "id"])
data class SentNotice(val userId: String, val id: String, val sentAt: Long?)

@Dao
interface ReminderDao {
    @Query("SELECT * FROM cached_loans WHERE userId = :account ORDER BY dueDate, id")
    fun observeLoans(account: String): Flow<List<CachedLoan>>

    @Query("SELECT * FROM cached_loans WHERE userId = :account ORDER BY dueDate, id")
    suspend fun loans(account: String): List<CachedLoan>

    @Query("SELECT * FROM cached_loans WHERE userId = :account AND id = :id")
    suspend fun loan(account: String, id: String): CachedLoan?

    @Query("DELETE FROM cached_loans WHERE userId = :account")
    suspend fun clearLoans(account: String)

    @Query("DELETE FROM cached_loans WHERE userId = :account AND id = :id")
    suspend fun removeLoan(account: String, id: String)

    @Upsert
    suspend fun putLoans(loans: List<CachedLoan>)

    @Query("SELECT * FROM reminder_state WHERE userId = :account")
    fun observeState(account: String): Flow<ReminderState?>

    @Query("SELECT * FROM reminder_state WHERE userId = :account")
    suspend fun state(account: String): ReminderState?

    @Upsert
    suspend fun putState(state: ReminderState)

    @Query("SELECT EXISTS(SELECT 1 FROM sent_notices WHERE userId = :account AND id IN (:ids))")
    suspend fun hasSent(account: String, ids: List<String>): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun remember(notice: SentNotice)
}

@Database(entities = [CachedLoan::class, ReminderState::class, SentNotice::class], version = 2)
abstract class ReminderDatabase : RoomDatabase() {
    abstract fun reminders(): ReminderDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE cached_loans (userId TEXT NOT NULL, id TEXT NOT NULL, title TEXT NOT NULL,
                    bookJson TEXT NOT NULL, borrowedDate TEXT NOT NULL, dueDate TEXT NOT NULL,
                    createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(userId, id))
                """.trimIndent())
                db.execSQL("""
                    CREATE TABLE reminder_state (userId TEXT NOT NULL PRIMARY KEY, enabled INTEGER NOT NULL,
                    stageMask INTEGER NOT NULL, settingsPending INTEGER NOT NULL, lastSyncedAt INTEGER,
                    syncFailed INTEGER NOT NULL)
                """.trimIndent())
                db.execSQL("""
                    CREATE TABLE sent_notices_v2 (userId TEXT NOT NULL, id TEXT NOT NULL, sentAt INTEGER,
                    PRIMARY KEY(userId, id))
                """.trimIndent())
                // 第一版以 loanId:epochMillis:stage 保存键。同一上海自然日的多个时间戳可合并为一个键。
                db.execSQL("""
                    WITH pieces AS (
                        SELECT userId, id, substr(id, 1, instr(id, ':') - 1) AS loan,
                            substr(id, instr(id, ':') + 1) AS rest FROM sent_notices
                    ), dates AS (
                        SELECT userId, id, loan, substr(rest, instr(rest, ':') + 1) AS stage,
                            date(CAST(substr(rest, 1, instr(rest, ':') - 1) AS INTEGER) / 1000.0,
                                'unixepoch', '+8 hours') AS dueDate FROM pieces WHERE instr(rest, ':') > 1
                    )
                    INSERT OR IGNORE INTO sent_notices_v2 (userId, id, sentAt)
                    SELECT sent.userId,
                        COALESCE(dates.loan || ':' || dates.dueDate || ':' || dates.stage, sent.id), NULL
                    FROM sent_notices sent LEFT JOIN dates ON dates.userId = sent.userId AND dates.id = sent.id
                """.trimIndent())
                db.execSQL("DROP TABLE sent_notices")
                db.execSQL("ALTER TABLE sent_notices_v2 RENAME TO sent_notices")
            }
        }
    }
}
