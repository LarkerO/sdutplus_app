package cn.bg7qvu.sdutplus.ui.screen

import cn.bg7qvu.sdutplus.study.ExamRecord
import org.junit.Assert.*
import org.junit.Test

class ScheduleExamCardsTest {
    private fun exam(time: String) = ExamRecord(time, "term",
        ExamItemUi("测试课程", time, "测试教室", "16", "期末", ""), false)

    @Test fun respectsWeekStartAndSortsWithoutRounding() {
        val records = listOf(exam("2026-09-06 14:15-15:45"), exam("2026-09-06 09:05-10:35"))
        val rows = scheduleExamRows(records, "2026-08-31")
        assertEquals(2, rows.size)
        assertTrue(rows.all { it.day == 7 && it.week == 1 })
        assertTrue(rows.first().detail.contains("09:05-10:35"))
        assertTrue(rows.first().detail.contains("座位 16"))
        assertEquals(2, scheduleExamRows(records, "2026-08-30").first().week)
    }

    @Test fun skipsMissingAnchorAndIncompleteTimes() {
        assertTrue(scheduleExamRows(listOf(exam("2026-09-06 09:05-10:35")), null).isEmpty())
        assertTrue(scheduleExamRows(listOf(exam("待定"), exam("2026-09-06 09:05")), "2026-08-31").isEmpty())
    }
}
