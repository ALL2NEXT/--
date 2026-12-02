package cn.campus.library.reminders

import cn.campus.library.data.ReminderSettings
import java.time.Instant
import java.time.LocalDate
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderPlanTest {
    private val due = "2026-12-02"
    private val all = ReminderSettings(true, reminderStages)

    private fun plan(days: Long, settings: ReminderSettings = all, date: String = due) =
        planReminder("loan", "算法练习册", date, LocalDate.parse(due).minusDays(days), settings)

    @Test fun checkpointsUseTheClosestReachedEnabledStage() {
        assertNull(plan(8))
        for ((days, stage) in listOf(7L to 7, 5L to 7, 3L to 3, 2L to 3, 1L to 1, 0L to 0, -6L to -1)) {
            assertEquals(stage, plan(days)?.stage)
        }
        assertEquals(3, plan(0, ReminderSettings(true, listOf(3)))?.stage)
        assertNull(plan(-1, ReminderSettings(true, listOf(0, 1, 3, 7))))
        assertNull(plan(0, all.copy(enabled = false)))
        assertNull(plan(0, all.copy(stages = emptyList())))
    }

    @Test fun lateCheckUsesCurrentCalendarDaysInTheNotice() {
        val late = requireNotNull(plan(2))
        assertTrue(late.body.contains("还剩 2 天"))
        assertTrue(late.body.contains("算法练习册"))
        assertTrue(late.body.contains(due))
        assertTrue(late.body.contains("归还"))
        assertTrue(requireNotNull(plan(-3)).body.contains("逾期 3 天"))
        assertNotEquals(late.id, plan(2, date = "2026-12-03")?.id)
    }

    @Test fun campusMidnightControlsTheChangeFromDueToOverdue() {
        val lastMinute = CampusDates.today(Instant.parse("2026-12-02T15:59:59Z"))
        val midnight = CampusDates.today(Instant.parse("2026-12-02T16:00:00Z"))
        assertEquals(0, CampusDates.remaining(due, lastMinute))
        assertEquals(-1, CampusDates.remaining(due, midnight))
    }

    @Test fun naturalDaysCrossMonthLeapDayAndYear() {
        assertEquals(1, CampusDates.remaining("2028-02-29", LocalDate.of(2028, 2, 28)))
        assertEquals(2, CampusDates.remaining("2028-03-01", LocalDate.of(2028, 2, 28)))
        assertEquals(1, CampusDates.remaining("2027-01-01", LocalDate.of(2026, 12, 31)))
    }

    @Test fun systemTimeZoneCannotShiftTheCampusDate() {
        val original = TimeZone.getDefault()
        try {
            for (zone in listOf("Pacific/Honolulu", "Pacific/Kiritimati", "Asia/Shanghai")) {
                TimeZone.setDefault(TimeZone.getTimeZone(zone))
                assertEquals(LocalDate.of(2027, 1, 1), CampusDates.today(Instant.parse("2026-12-31T16:00:00Z")))
            }
        } finally { TimeZone.setDefault(original) }
    }
}
