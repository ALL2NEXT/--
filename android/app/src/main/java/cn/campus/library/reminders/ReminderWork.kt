package cn.campus.library.reminders

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import cn.campus.library.LibraryApplication
import cn.campus.library.MainActivity
import cn.campus.library.R
import cn.campus.library.data.LibraryException
import cn.campus.library.data.Notice
import cn.campus.library.data.ReminderSettings
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.sync.withLock

@Entity(tableName = "sent_notices", primaryKeys = ["userId", "id"])
data class SentNotice(val userId: String, val id: String)

@Dao
interface ReminderLedger {
    @Query("SELECT EXISTS(SELECT 1 FROM sent_notices WHERE userId = :account AND id = :id)")
    suspend fun sent(account: String, id: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun remember(notice: SentNotice)
}

@Database(entities = [SentNotice::class], version = 1)
abstract class ReminderDatabase : RoomDatabase() {
    abstract fun ledger(): ReminderLedger
}

data class LoanLink(val userId: String, val loanId: String, val noticeId: String?)

internal fun isPreviewNotice(id: String): Boolean = id.startsWith("preview.")

class LibraryNotifier(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val channel = "borrow-reminders"
    private val prefix = "campus-loan/"
    private val id = 601

    init {
        manager.createNotificationChannel(NotificationChannel(channel, "借阅到期提醒", NotificationManager.IMPORTANCE_DEFAULT))
    }

    fun allowed(): Boolean =
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED) && manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(channel).importance != NotificationManager.IMPORTANCE_NONE

    @SuppressLint("MissingPermission")
    fun post(notice: Notice, userId: String): Boolean {
        if (!allowed()) return false
        val tag = prefix + notice.borrowId + "/" + notice.id
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.Builder().scheme("campus-library").authority("borrow")
                .appendPath(notice.borrowId).appendPath(notice.id).build()
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("userId", userId)
        }
        val open = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(notice.title)
            .setContentText(notice.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(notice.body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .build()
        return try {
            manager.notify(tag, id, notification)
            true
        } catch (_: SecurityException) { false }
    }

    fun reconcile(noticeIds: Set<String>) {
        activeTags().forEach { tag ->
            val noticeId = tag.substringAfterLast('/')
            if (!isPreviewNotice(noticeId) && noticeId !in noticeIds) manager.cancel(tag, id)
        }
    }

    fun keepStages(settings: ReminderSettings) {
        if (!settings.enabled) {
            cancelAll()
            return
        }
        activeTags().filter { tag ->
            val stage = tag.substringAfterLast(':').toIntOrNull()
            stage != null && stage !in settings.stages
        }.forEach { manager.cancel(it, id) }
    }

    fun cancelLoan(loanId: String) {
        activeTags().filter { it.startsWith(prefix + loanId + "/") }.forEach { manager.cancel(it, id) }
    }
    fun cancelAll() { activeTags().forEach { manager.cancel(it, id) } }
    private fun activeTags() = manager.activeNotifications.mapNotNull { it.tag?.takeIf { tag -> tag.startsWith(prefix) } }
}

object ReminderWork {
    private const val periodic = "campus-reminders-periodic"
    private const val immediate = "campus-reminders-check"
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun start(context: Context) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(periodic, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ReminderWorker>(6, TimeUnit.HOURS).setConstraints(network).build())
        checkNow(context)
    }
    fun checkNow(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(immediate, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<ReminderWorker>().setConstraints(network).build())
    }
    fun stop(context: Context) {
        val manager = WorkManager.getInstance(context)
        manager.cancelUniqueWork(periodic)
        manager.cancelUniqueWork(immediate)
    }
}

class ReminderWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext as LibraryApplication
        val repository = app.repository
        return try {
            repository.restore()
            repository.reminderLock.withLock {
                val account = repository.signedInUserId() ?: return@withLock Result.success()
                val notices = repository.syncNotices()
                if (repository.signedInUserId() != account) return@withLock Result.success()
                app.notifier.reconcile(notices.mapTo(mutableSetOf()) { it.id })
                for (notice in notices) {
                    if (!app.ledger.sent(account, notice.id) && app.notifier.post(notice, account)) {
                        app.ledger.remember(SentNotice(account, notice.id))
                    }
                }
                Result.success()
            }
        } catch (error: LibraryException) {
            if (error.status >= 500 || error.status == 429) Result.retry() else Result.success()
        } catch (_: IOException) {
            Result.retry()
        }
    }
}
