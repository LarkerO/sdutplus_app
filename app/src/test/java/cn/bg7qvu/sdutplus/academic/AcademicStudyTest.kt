package cn.bg7qvu.sdutplus.academic

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class AcademicStudyTest {
    @Test fun separatesNonConsecutivePeriodsAndKeepsTheDayAndWeeks() {
        val result = AcademicStudyParser.jsonSchedule("""{"kbList":[{"kcmc":"课程甲","xqj":"3","jcs":"1-2,5-6","zcd":"1-16周(单)"}]}""")
        assertEquals(listOf(1 to 2, 5 to 6), result.map { it.startPeriod to it.endPeriod })
        assertTrue(result.all { it.day == 3 && it.weeks == "1-16周(单)" })
    }

    @Test fun retainsAllWeekRangesAndTheirOddEvenConstraints() {
        val cell = "课程甲<br>周一第1,2节{第1-4周,6-14周(双),15-16周}<br>教师甲<br>教室甲"
        assertEquals("1-4周,6-14周(双),15-16周", AcademicStudyParser.htmlSchedule(grid(cell)).single().weeks)
    }

    @Test fun rejectsMalformedScheduleInsteadOfAnEmptySuccess() {
        try { AcademicStudyParser.htmlSchedule(grid("""<div class="kbcontent">课程甲<br>新格式</div>""")); fail() }
        catch (e: AcademicException) { assertEquals(AcademicStatus.PAGE_CHANGED, e.status) }
        try { AcademicStudyParser.jsonSchedule("""{"kbList":[{"kcmc":"课程甲"}]}"""); fail() }
        catch (e: AcademicException) { assertEquals(AcademicStatus.PAGE_CHANGED, e.status) }
    }

    @Test fun gradeAliasesSkipNullAndKeepDecimalScores() {
        val row = AcademicStudyParser.jsonGrades("""{"data":[{"kc_mc":"课程甲","zcjstr":null,"zcj":"80.0","xf":"2.0","jd":"3.0","xnxqid":"2025-2026-2"}]}""").single()
        assertEquals("80.0", row.score)
        assertEquals("2025-2026-2", row.term)
        val stats = AcademicStudyBridge.stats(AcademicGradeReport(listOf(row)))
        assertEquals(0, stats.excellent)
        assertEquals(1, stats.good)
        assertEquals("3.00", stats.gpa)
        assertEquals("2.0", stats.credits)
    }

    @Test fun gradeComponentsKeepZeroAndUseTheSharedDisplayFormat() {
        val row = AcademicStudyParser.jsonGrades("""{"data":[{"kcmc":"Course","cj":"80","pscj":0,"qmcj":"90","sycj":null,"ksxz":"正常考试"}]}""").single()
        assertEquals("平时: 0 | 期末: 90 | 正常考试", row.detail)
        val html = "<table><tr><th>课程名称</th><th>成绩</th><th>平时成绩</th><th>期末成绩</th><th>实验成绩</th></tr><tr><td>Course</td><td>80</td><td>0</td><td>90</td><td>85</td></tr></table>"
        assertEquals("平时: 0 | 期末: 90 | 实验: 85", AcademicStudyParser.htmlGrades(html, "https://school.example/grades").single().detail)
    }

    @Test fun usesSchoolStatisticsAndDefaultsToLatestGradedTerm() {
        val rows = AcademicStudyParser.jsonGrades("""{"data":[
            {"kc_mc":"课程甲","zcjstr":"<span>良好</span>","xf":"2","jd":"3","xnxqid":"2025-2026-1"},
            {"kc_mc":"课程乙","zcjstr":"90","xf":"3","jd":"4","xnxqid":"2025-2026-2"}]}""")
        assertEquals("良好", rows.first().score)
        assertEquals(listOf("2025-2026-2", "2025-2026-1"), AcademicStudyBridge.semesters(rows))
        val stats = AcademicStudyBridge.stats(AcademicGradeReport(rows, "3.76", "115.5"))
        assertEquals("3.76", stats.gpa)
        assertEquals("115.5", stats.credits)
    }

    private val firstPage = """{"items":[{"kcmc":"课程甲","cj":"85","xnm":"2025","xqm":"3"}],"totalCount":2}"""

    @Test fun allTermsReadEveryPageUsingTheGradeMenu() = sdutServer { server, reader ->
        enqueue(server, firstPage, """{"items":[{"kcmc":"课程乙","cj":"90","xnm":"2025","xqm":"12"}],"totalCount":2}""")
        val rows = reader.grades().grades
        assertEquals(listOf("2025-2026-1", "2025-2026-2"), rows.map { it.term })
        assertEquals(listOf("85", "90"), rows.map { it.score })
        assertEquals(2, server.requestCount)
        for (page in 1..2) {
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/jwglxt/cjcx/cjcx_cxXsgrcj.html?doType=query&gnmkdm=N305005", request.path)
            val fields = request.body.readUtf8().split("&")
            assertTrue(fields.containsAll(listOf("xnm=", "xqm=", "queryModel.currentPage=$page")))
        }
    }

    @Test fun incompleteOrRepeatedGradePagesCannotProduceAPartialReport() = sdutServer { server, reader ->
        for (next in listOf("""{"items":[],"totalCount":2}""", firstPage)) {
            enqueue(server, firstPage, next)
            val failure = runCatching { reader.grades() }.exceptionOrNull()
            assertEquals(AcademicStatus.PAGE_CHANGED, (failure as AcademicException).status)
        }
        assertEquals(4, server.requestCount)
    }

    @Test fun examRequestUsesTheSameSpringTermCode() = sdutServer { server, reader ->
        enqueue(server, """{"items":[],"totalCount":0}""")
        assertTrue(reader.exams(AcademicTerm("2025-2026-2")).isEmpty())
        val request = server.takeRequest()
        assertEquals("/jwglxt/kwgl/kscx_cxXsksxxIndex.html?doType=query&gnmkdm=N358105", request.path)
        assertTrue(request.body.readUtf8().split("&").containsAll(listOf("xnm=2025", "xqm=12", "ksmcdmb_id=")))
    }

    @Test fun springGradesUseTheCorrectYearAndSemesterCode() = sdutServer { server, reader ->
        enqueue(server, """{"items":[{"kcmc":"课程甲","cj":"85.0","xnm":"2025","xqm":"12"}],"totalCount":1}""")
        assertEquals("2025-2026-2", reader.grades(AcademicTerm("2025-2026-2")).grades.single().term)
        assertTrue(server.takeRequest().body.readUtf8().split("&").containsAll(listOf("xnm=2025", "xqm=12")))
    }

    @Test fun aValidEmptyExamListDiffersFromARejectedQuery() {
        assertTrue(AcademicStudyParser.jsonExams("""{"code":0,"data":[],"count":0}""").isEmpty())
        try { AcademicStudyParser.jsonExams("""{"code":500,"data":[],"msg":"请刷新"}"""); fail() }
        catch (e: AcademicException) { assertNotEquals(AcademicStatus.SUCCESS, e.status) }
    }

    private fun enqueue(server: MockWebServer, vararg bodies: String) = bodies.forEach { server.enqueue(MockResponse().setBody(it)) }

    companion object {
        private fun grid(cell: String) = "<table><tr><th>节次</th><th>星期一</th><th>星期二</th></tr><tr><td>1-2</td><td>$cell</td><td></td></tr></table>"
    }
}
