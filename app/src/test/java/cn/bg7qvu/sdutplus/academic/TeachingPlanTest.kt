package cn.bg7qvu.sdutplus.academic

import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TeachingPlanTest {
    private val school = AcademicSchoolProfiles.profiles.single().school()
    private fun course(id: String, semester: String = "2") = JSONObject().put("jxzxjhkcxx_id", id)
        .put("kch", "COURSE-$id").put("kcmc", "示例课程 $id").put("xf", "2.5")
        .put("zxs", 40).put("jyxdxnm", "2026-2027").put("jyxdxqm", semester)
    private fun page(index: Int, count: Int, pages: Int, rows: List<JSONObject>) = JSONObject()
        .put("currentPage", index).put("totalCount", count).put("totalPage", pages).put("items", JSONArray(rows)).toString()
    private fun transport(session: AcademicSession, handler: (Request) -> String) = AcademicHttpTransport(school, session,
        OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(handler(req).toResponseBody()).build()
        }.build())

    @Test fun followsAllPagesWithSamePlanAndUsesStableCourseIds() = runBlocking {
        val session = AcademicSessionStore().session(school.id, "fixture", school.fullBasePath)
        val calls = mutableListOf<Request>()
        val http = transport(session) { request ->
            calls += request
            val form = request.body as FormBody
            val values = (0 until form.size).associate { form.name(it) to form.value(it) }
            assertEquals("fixture-plan", values["jxzxjhxx_id"])
            assertEquals("N153540", request.url.queryParameter("gnmkdm"))
            assertEquals("XMLHttpRequest", request.header("X-Requested-With"))
            assertEquals("jyxdxnm,jyxdxqm,kch ", values["queryModel.sortName"])
            val index = values.getValue("queryModel.currentPage").toInt()
            page(index, 3, 3, listOf(course("$index")))
        }
        val courses = TeachingPlanReader(session, http).courses("fixture-plan")
        assertEquals(listOf("1", "2", "3"), courses.map { it.id })
        assertEquals("2026-2027", courses.first().year)
        assertEquals("2", courses.first().semester)
        assertEquals(3, calls.size)
    }

    @Test fun rejectsRepeatedMissingAndChangingPages() = runBlocking {
        for (mode in listOf("repeat", "empty", "changedTotal", "wrongPage", "malformed", "missingId")) {
            val session = AcademicSessionStore().session(school.id, "fixture", school.fullBasePath)
            var requests = 0
            val http = transport(session) {
                requests++
                if (requests == 1) page(1, 3, 3, listOf(course("1"))) else when (mode) {
                    "repeat" -> page(2, 3, 3, listOf(course("1")))
                    "empty" -> page(2, 3, 3, emptyList())
                    "changedTotal" -> page(2, 4, 3, listOf(course("2")))
                    "wrongPage" -> page(1, 3, 3, listOf(course("2")))
                    "missingId" -> page(2, 3, 3, listOf(course("")))
                    else -> "{}"
                }
            }
            val failure = runCatching { TeachingPlanReader(session, http).courses("fixture-plan") }.exceptionOrNull()
            assertEquals(mode, AcademicStatus.PAGE_CHANGED, (failure as AcademicException).status)
            assertEquals(2, requests)
        }
    }

    @Test fun explicitEmptyPlanIsValidButErrorObjectIsNot() = runBlocking {
        val session = AcademicSessionStore().session(school.id, "fixture", school.fullBasePath)
        val reader = TeachingPlanReader(session, transport(session) { page(1, 0, 0, emptyList()) })
        assertTrue(reader.courses("fixture-plan").isEmpty())
        assertTrue(runCatching { TeachingPlanParser.page("{}", 1) }.isFailure)
    }

    @Test fun replacingSessionDuringPaginationDiscardsTheResult() = runBlocking {
        val sessions = AcademicSessionStore()
        val session = sessions.session(school.id, "fixture", school.fullBasePath)
        var calls = 0
        val reader = TeachingPlanReader(session, transport(session) {
            calls++
            if (calls == 2) sessions.replace(school.id, "fixture", school.fullBasePath)
            page(calls, 2, 2, listOf(course("$calls")))
        })
        assertTrue(runCatching { reader.courses("fixture-plan") }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        assertEquals(2, calls)
    }

    @Test fun uppercaseNodeCoursesAndLowercaseListNormalizeWithoutConvertingResponseSemester() {
        val row = TeachingPlanParser.courses("""[{"JXZXJHKCXX_ID":"fixture-course","KCH":"SAMPLE","KCMC":"示例课程","XF":"2.5","ZXS":40,"JYXDXNM":"2026-2027","JYXDXQM":"2"}]""").single()
        assertEquals("2", row.semester)
        assertEquals("40", row.hours)
        assertEquals(row, TeachingPlanParser.course(row.json()))
        assertTrue(runCatching { TeachingPlanParser.course(course("1", "12")) }.isFailure)
    }

    @Test fun extractsLiteralTreeWithoutRunningScriptAndDeduplicatesBranches() {
        val html = """
            <script>
            doNotExecute();
            ${'$'}("<li id='liroot' fxfyqjd_id='' xfyqzjdgx='并且'>" +
                "<div xfyqjd_id='root'><p yqzdxf='40'>通识模块&nbsp;" + other + "</p></div></li>");
            ${'$'}("<li id='lichild' fxfyqjd_id='root' xfyqzjdgx=''>" +
                "<div xfyqjd_id='child'><p yqzdxf='2.5'>课程 &amp; 实践&nbsp;" + other + "</p>" +
                "<a class='more' jdkcsx='1'>课程</a></div></li>");
            ${'$'}("<li id='lichild' fxfyqjd_id='root' xfyqzjdgx=''>" +
                "<div xfyqjd_id='child'><p yqzdxf='2.5'>课程 &amp; 实践&nbsp;" + other + "</p></div></li>");
            </script>
        """.trimIndent()
        val rows = TeachingPlanParser.requirements(html)
        assertEquals(listOf("root", "child"), rows.map { it.id })
        assertEquals("root", rows[1].parent)
        assertEquals("2.5", rows[1].credits)
        assertEquals("课程 & 实践", rows[1].name)
        assertEquals("1", rows[1].courseKind)
        assertEquals("并且", rows[0].relation)
        assertTrue(runCatching { TeachingPlanParser.requirements("<html>页面变化</html>") }.isFailure)
        val cycle = html.replace("fxfyqjd_id=''", "fxfyqjd_id='child'")
        assertTrue(runCatching { TeachingPlanParser.requirements(cycle) }.isFailure)
    }

    @Test fun initialFiltersComeFromSelectedSchoolOptions() {
        val catalog = TeachingPlanParser.catalog("""
            <select id="nj_cx"><option value="">全部</option><option value="fixture-year" selected>示例年级</option></select>
            <select id="jg_id"><option value="fixture-college" selected>示例学院</option></select>
            <select id="zyh_id_cx"><option value="fixture-major" selected>示例专业</option></select>
        """)
        assertEquals(PlanFilters("fixture-year", "fixture-college", "fixture-major"), catalog.defaults)
        assertEquals(1, catalog.years.size)
    }

    @Test fun expiredResponsesAndRetiredSessionsDoNotReturnAcademicData() = runBlocking {
        val session = AcademicSessionStore().session(school.id, "fixture", school.fullBasePath)
        val reader = TeachingPlanReader(session, transport(session) { "<html>用户登录</html>" })
        assertEquals(AcademicStatus.SESSION_EXPIRED, (runCatching { reader.courses("fixture-plan") }
            .exceptionOrNull() as AcademicException).status)
        session.retire()
        assertTrue(runCatching { reader.plans(PlanFilters()) }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
    }

    @Test fun pdfNeedsBothPdfHeaderAndContentTypeAndRejectsLoginHtml() = runBlocking {
        for ((body, type) in listOf("%PDF-1.4 fixture" to "application/pdf", "<html>用户登录</html>" to "text/html",
            "<html>错误</html>" to "application/pdf", "%PDF-1.4 fixture" to "text/html")) {
            val session = AcademicSessionStore().session(school.id, "fixture", school.fullBasePath)
            val http = AcademicHttpTransport(school, session, OkHttpClient.Builder().addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .header("Content-Type", type).body(body.toResponseBody()).build()
            }.build())
            val result = runCatching { TeachingPlanReader(session, http).pdf("fixture-plan") }
            if (body.startsWith("%PDF") && type == "application/pdf") assertTrue(result.isSuccess)
            else assertTrue(result.exceptionOrNull() is AcademicException)
        }
    }
}
