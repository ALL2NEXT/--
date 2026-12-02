package cn.campus.library.reminders

import cn.campus.library.data.ReminderSettings
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

object CampusDates {
    val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    fun today(at: Instant = Instant.now()): LocalDate = at.atZone(zone).toLocalDate()
    fun remaining(dueDate: String, today: LocalDate): Int =
        ChronoUnit.DAYS.between(today, LocalDate.parse(dueDate)).toInt()
}

internal val reminderStages = listOf(7, 3, 1, 0, -1)

internal data class ReminderNotice(
    val id: String, val loanId: String, val stage: Int, val title: String, val body: String,
)

internal fun noticeId(loanId: String, dueDate: String, stage: Int) = "$loanId:$dueDate:$stage"

internal fun planReminder(
    loanId: String, title: String, dueDate: String, today: LocalDate, settings: ReminderSettings,
): ReminderNotice? {
    if (!settings.enabled) return null
    val days = CampusDates.remaining(dueDate, today)
    val stage = if (days < 0) {
        (-1).takeIf { it in settings.stages }
    } else {
        reminderStages.lastOrNull { it >= days && it in settings.stages }
    } ?: return null
    val (heading, timing) = when {
        days < 0 -> "借阅已逾期" to "已逾期 ${-days} 天"
        days == 0 -> "借阅今天到期" to "今天到期"
        else -> "借阅即将到期" to "还剩 $days 天"
    }
    return ReminderNotice(noticeId(loanId, dueDate, stage), loanId, stage,
        heading, "《$title》应还 $dueDate，$timing。请及时到图书馆归还。")
}
