package cn.campus.library.reminders

import cn.campus.library.data.ReminderSettings
import java.time.LocalDate
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

internal fun validReminderIds(loans: List<CachedLoan>, settings: ReminderSettings, today: LocalDate): Set<String> {
    if (!settings.enabled) return emptySet()
    return buildSet {
        for (loan in loans) {
            planReminder(loan.id, loan.title, loan.dueDate, today, settings)?.let { add(it.id) }
            for (stage in settings.stages) add("preview." + noticeId(loan.id, loan.dueDate, stage))
        }
    }
}

internal suspend fun deliverReminders(
    dao: ReminderDao, account: String, loans: List<CachedLoan>, settings: ReminderSettings, today: LocalDate,
    post: (ReminderNotice) -> Boolean,
) {
    for (loan in loans) {
        val notice = planReminder(loan.id, loan.title, loan.dueDate, today, settings) ?: continue
        val sameOrNewer = reminderStages.filter { it <= notice.stage }.map { noticeId(loan.id, loan.dueDate, it) }
        if (!dao.hasSent(account, sameOrNewer)) {
            // 即时任务被替换时，仍完成通知发送和去重记录的写入。
            withContext(NonCancellable) {
                if (post(notice)) dao.remember(SentNotice(account, notice.id, System.currentTimeMillis()))
            }
        }
    }
}
