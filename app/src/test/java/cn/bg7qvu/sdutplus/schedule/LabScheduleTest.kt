package cn.bg7qvu.sdutplus.schedule

import cn.bg7qvu.sdutplus.ui.screen.labNavigationAllowed
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LabScheduleTest {
    private val term = "2026-2027-1"
    private fun row(week: Int) = JSONObject().put("week", week).put("week_day", 3)
        .put("jc_start", "5").put("jc_end", 6).put("course_name", "模拟实验")
        .put("exp_name", "测量").put("room_name", "实验室").put("seat_number", 16)
    private fun page(index: Int) = JSONObject().put("query", JSONObject().put("yearterm", term)
        .put("currpage", index).put("pagesize", 1)).put("total", 2).put("rows", JSONArray().put(row(index)))
    private val base = ScheduleCourseRecord("network:a", "模拟实验", "教师", "", 3, 5, 6, "1-5单周")

    @Test fun requiresAllPagesFromSameSemester() {
        val pages = LabPages(term)
        assertTrue(runCatching { pages.accept(page(2)) }.isFailure)
        assertNull(pages.accept(page(1)))
        assertTrue(runCatching { pages.accept(page(2).apply { getJSONObject("query").put("yearterm", "2025-2026-2") }) }.isFailure)
        assertEquals(2, pages.accept(page(2))!!.size)
    }

    @Test fun rejectsPartialInvalidAndCrossTermResults() {
        val rows = JSONArray().put(row(3).put("yearterm", "2025-2026-2"))
            .put(row(4).put("class_date", "2026-03-01")).put(row(2).put("create_time", "2025-03-01"))
        assertEquals("2", LabSchedule.parse(rows, term).single().weeks)
        assertTrue(runCatching { LabSchedule.parse(rows.put(row(0)), term) }.isFailure)
        assertTrue(runCatching { LabSchedule.parse(JSONArray().put(row(3).put("yearterm", "2025-2026-1")), term) }.isFailure)
    }

    @Test fun replacesOnlyMatchingWeekAndRetainsDetails() {
        val labs = LabSchedule.parse(JSONArray().put(row(3)).put(row(3)), term)
        val result = LabSchedule.merge(listOf(base), labs)
        assertEquals("1,5", result.first().weeks)
        assertEquals(2, result.size)
        assertEquals("教师", result.last().teacher)
        assertEquals("实验室", result.last().location)
        assertEquals("16", result.last().details.single { it.id == "lab.seat" }.value)
        assertEquals(result, ReminderJson.courses(ReminderJson.courses(result)))
    }

    @Test fun keepsAmbiguousAndCustomCourses() {
        val labs = LabSchedule.parse(JSONArray().put(row(3)), term)
        for (other in listOf(base.copy(custom = true), base.copy(location = "其他教室"),
            base.copy(name = "其他课"), base.copy(weeks = "2"), base.copy(endPeriod = 7))) {
            assertEquals(listOf(other) + labs, LabSchedule.merge(listOf(other), labs))
        }
        val ambiguous = listOf(base, base.copy(id = "another"))
        assertEquals(ambiguous + labs, LabSchedule.merge(ambiguous, labs))
    }

    @Test fun keepsSingleWeekReminderIdentityAndAmbiguousExperiments() {
        val one = base.copy(weeks = "3")
        val labs = LabSchedule.parse(JSONArray().put(row(3)), term)
        val merged = LabSchedule.merge(listOf(one), labs).single()
        assertEquals(one.id, merged.id)
        assertEquals("实验室", merged.location)
        val multiple = labs + labs.single().copy(id = "lab:other")
        assertEquals(listOf(one) + multiple, LabSchedule.merge(listOf(one), multiple))
    }

    @Test fun restrictsPortalNavigation() {
        assertTrue(labNavigationAllowed(cn.bg7qvu.sdutplus.ui.screen.LAB_CAS))
        assertTrue(labNavigationAllowed("https://syjxgl.sdut.edu.cn/#/login"))
        assertTrue(labNavigationAllowed("https://authserver.sdut.edu.cn/authserver/login"))
        assertFalse(labNavigationAllowed("http://syjxgl.sdut.edu.cn/"))
        assertFalse(labNavigationAllowed("https://syjxgl.sdut.edu.cn.example.org/"))
    }
}
