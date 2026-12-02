package cn.campus.library.reminders

import android.content.Context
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
import cn.campus.library.data.LibraryException
import java.io.IOException
import java.util.concurrent.TimeUnit

object ReminderWork {
    private const val periodic = "campus-reminders-periodic"
    private const val immediate = "campus-reminders-check"
    private const val periodicSync = "campus-loans-sync-periodic"
    private const val immediateSync = "campus-loans-sync"
    private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun start(context: Context) {
        val manager = WorkManager.getInstance(context)
        // 更新已持久化的周期提醒任务，移除旧版的联网约束。
        manager.enqueueUniquePeriodicWork(periodic, ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<ReminderWorker>(6, TimeUnit.HOURS).build())
        manager.enqueueUniquePeriodicWork(periodicSync, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<LoanSyncWorker>(6, TimeUnit.HOURS).setConstraints(network).build())
        checkNow(context)
        syncNow(context)
    }

    fun checkNow(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(immediate, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<ReminderWorker>().build())
    }

    fun syncNow(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(immediateSync, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<LoanSyncWorker>().setConstraints(network).build())
    }

    fun stop(context: Context) {
        val manager = WorkManager.getInstance(context)
        listOf(periodic, immediate, periodicSync, immediateSync).forEach { manager.cancelUniqueWork(it) }
    }
}

class ReminderWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        (applicationContext as LibraryApplication).repository.checkReminders()
        return Result.success()
    }
}

class LoanSyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val repository = (applicationContext as LibraryApplication).repository
        return try {
            repository.synchronize()
            Result.success()
        } catch (error: LibraryException) {
            if (error.status >= 500 || error.status == 429) Result.retry() else Result.success()
        } catch (_: IOException) {
            Result.retry()
        }
    }
}
