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
import cn.campus.library.MainActivity
import cn.campus.library.R

data class LoanLink(val userId: String, val loanId: String)

class LibraryNotifier(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val channel = "borrow-reminders"
    private val prefix = "campus-loan/"
    private val notificationId = 601

    init {
        manager.createNotificationChannel(NotificationChannel(channel, "借阅到期提醒", NotificationManager.IMPORTANCE_DEFAULT))
    }

    fun allowed(): Boolean =
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED) && manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(channel).importance != NotificationManager.IMPORTANCE_NONE

    @SuppressLint("MissingPermission")
    internal fun post(notice: ReminderNotice, userId: String, preview: Boolean = false): Boolean {
        if (!allowed()) return false
        val id = if (preview) "preview.${notice.id}" else notice.id
        val tag = tagOf(userId, id)
        if (!preview && tag in activeTags()) return true
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = Uri.Builder().scheme("campus-library").authority("borrow")
                .appendPath(notice.loanId).appendPath(userId).appendPath(id).build()
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra("userId", userId)
        }
        val open = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = builder()
            .setContentTitle(if (preview) "演示 · ${notice.title}" else notice.title)
            .setContentText(notice.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(notice.body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
        if (!preview) notification.setGroup(tagOf(userId, "group")).setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
        return try {
            manager.notify(tag, notificationId, notification.build())
            allowed()
        } catch (_: SecurityException) { false }
    }

    internal fun reconcile(userId: String, validIds: Set<String>) {
        val tags = validIds.mapTo(mutableSetOf()) { tagOf(userId, it) }
        tags.add(tagOf(userId, "summary"))
        activeTags().filterNot { it in tags }.forEach { manager.cancel(it, notificationId) }
    }

    @SuppressLint("MissingPermission")
    internal fun updateGroup(userId: String) {
        val accountPrefix = tagOf(userId, "")
        val summary = tagOf(userId, "summary")
        val count = activeTags().count { it.startsWith(accountPrefix) && it != summary && !it.startsWith(accountPrefix + "preview.") }
        if (!allowed() || count < 2) {
            manager.cancel(summary, notificationId)
            return
        }
        val notification = builder().setContentTitle("借阅提醒").setContentText("有 $count 条借阅提醒")
            .setGroup(tagOf(userId, "group")).setGroupSummary(true).setSilent(true).setOnlyAlertOnce(true).build()
        try {
            manager.notify(summary, notificationId, notification)
        } catch (_: SecurityException) {
            manager.cancel(summary, notificationId)
        }
    }

    fun cancelAll() { activeTags().forEach { manager.cancel(it, notificationId) } }
    private fun tagOf(account: String, id: String) = "$prefix$account/$id"
    private fun activeTags() = manager.activeNotifications.mapNotNull { it.tag?.takeIf { tag -> tag.startsWith(prefix) } }
    private fun builder() = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_notification).setCategory(NotificationCompat.CATEGORY_REMINDER)
}
