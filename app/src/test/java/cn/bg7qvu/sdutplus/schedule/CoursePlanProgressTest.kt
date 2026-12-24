package cn.bg7qvu.sdutplus.schedule

import cn.bg7qvu.sdutplus.academic.PlanCourse
import org.junit.Assert.*
import org.junit.Test

class CoursePlanProgressTest {
    private val base = ScheduleTimeBase("2026-08-31", emptyMap(), emptyMap())
    private fun course(id: String = "a", day: Int = 1, start: Int = 1, end: Int = 2, weeks: String = "1-16周", name: String = "高等数学(A)Ⅰ") =
        ScheduleCourseRecord(id, name, "示例教师", "示例教室", day, start, end, weeks)
    private val plan = PlanCourse("plan", "SAMPLE", "高等数学（A）I", "5.0", "80", "必修", "", "", "2026-2027", "1", "")

    @Test fun twoConsecutivePeriodsAreTwoHoursAcrossAllWeeklyMeetings() {
        val monday = course()
        val friday = course("b", day = 5)
        val rows = listOf(monday, friday)
        assertEquals(1..2, CoursePlanProgress.ordinal(monday, rows, base, 1))
        assertEquals(3..4, CoursePlanProgress.ordinal(friday, rows, base, 1))
        assertEquals(25..26, CoursePlanProgress.ordinal(monday, rows, base, 7))
        val info = CoursePlanProgress.describe(monday, rows, "2026-2027-1", listOf(plan), base, 7)
        assertEquals("5.0 学分", info.credits)
        assertEquals("第 25–26 学时 / 共 80 学时", info.hours)
    }
    @Test fun singleAndThreePeriodMeetingsUseTheirActualPeriodCounts() {
        val one = course(start = 3, end = 3)
        val three = course("b", day = 3, start = 5, end = 7)
        assertEquals(1..1, CoursePlanProgress.ordinal(one, listOf(one, three), base, 1))
        assertEquals(2..4, CoursePlanProgress.ordinal(three, listOf(one, three), base, 1))
        assertEquals(5..5, CoursePlanProgress.ordinal(one, listOf(one, three), base, 2))
    }
    @Test fun oddEvenWeeksAndSplitRowsDoNotDoubleCount() {
        val odd = course(weeks = "1-8周(单)")
        val even = course("b", weeks = "2-8周(双)")
        val duplicate = odd.copy(id = "duplicate", teacher = "另一教师")
        assertEquals(5..6, CoursePlanProgress.ordinal(odd, listOf(odd, even, duplicate), base, 3))
        assertNull(CoursePlanProgress.ordinal(odd, listOf(odd, even), base, 2))
    }
    @Test fun cancellationAndMovingLessonsReorderTheActualPeriods() {
        val monday = course(weeks = "1-3周")
        val friday = course("b", day = 5, weeks = "1-3周")
        val adjusted = base.copy(adjustments = ScheduleAdjustments(lessons = listOf(
            ScheduleLessonOverride("a", "2026-08-31", cancelled = true),
            ScheduleLessonOverride("b", "2026-09-04", targetDate = "2026-09-09", startPeriod = 5, endPeriod = 6))))
        assertEquals(1..2, CoursePlanProgress.ordinal(monday, listOf(monday, friday), adjusted, 2))
        assertEquals(3..4, CoursePlanProgress.ordinal(friday, listOf(monday, friday), adjusted, 2,
            occurrenceDate = "2026-09-09", originalDate = "2026-09-04"))
        assertNull(CoursePlanProgress.ordinal(monday, listOf(monday, friday), adjusted, 1))
    }
    @Test fun wholeDayCancellationIsRespectedAndHiddenDisplayFiltersAreNotInputs() {
        val lesson = course(weeks = "1-3周")
        val cancelled = base.copy(adjustments = ScheduleAdjustments(days = listOf(ScheduleDayOverride("2026-08-31"))))
        assertEquals(1..2, CoursePlanProgress.ordinal(lesson, listOf(lesson), cancelled, 2))
    }
    @Test fun exactNormalizedNamesKeepDifferentCourseNumbersSeparateAndPreferTheCurrentTerm() {
        val lesson = course(name = "高等数学 (A) I")
        val otherTerm = plan.copy(id = "next", credits = "4", year = "2027-2028")
        assertEquals("5.0 学分", CoursePlanProgress.describe(lesson, listOf(lesson), "2026-2027-1", listOf(plan, otherTerm), base, 1).credits)
        assertTrue(CoursePlanProgress.describe(lesson.copy(name = "高等数学(A)II"), listOf(lesson), "2026-2027-1", listOf(plan), base, 1).credits.isBlank())
        assertTrue(CoursePlanProgress.describe(lesson, listOf(lesson), "2026-2027-1", listOf(plan, plan.copy(id = "ambiguous")), base, 1).credits.isBlank())
    }
    @Test fun invalidWeeksMissingCacheOrUnknownOccurrenceNeverInventProgress() {
        val lesson = course(weeks = "未知")
        assertNull(CoursePlanProgress.ordinal(lesson, listOf(lesson), base, 1))
        assertEquals("共 80 学时", CoursePlanProgress.describe(lesson, listOf(lesson), "2026-2027-1", listOf(plan), base, 1).hours)
        assertTrue(CoursePlanProgress.describe(lesson, listOf(lesson), "2026-2027-1", null, base, 1).hours.isBlank())
        assertNull(CoursePlanProgress.ordinal(course(), listOf(course()), null, 1))
        assertNull(CoursePlanProgress.ordinal(course(), listOf(course()), base, 0))
    }
    @Test fun progressIsNotCappedToHideTimetableAndPlanDifferences() {
        val lesson = course(weeks = "1-3周")
        val info = CoursePlanProgress.describe(lesson, listOf(lesson), "2026-2027-1", listOf(plan.copy(hours = "2")), base, 2)
        assertEquals("第 3–4 学时 / 共 2 学时", info.hours)
    }
}
