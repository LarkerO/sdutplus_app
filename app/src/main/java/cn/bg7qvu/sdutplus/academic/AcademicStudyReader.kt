package cn.bg7qvu.sdutplus.academic

import cn.bg7qvu.sdutplus.model.SchoolConfig
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/** Read-only study queries share the login jar and the protocol's session lock. */
internal class AcademicStudyReader(
    private val school: SchoolConfig,
    private val session: AcademicSession,
    private val http: AcademicHttpTransport
) : AcademicStudyAdapter {
    override suspend fun catalog(): AcademicStudyCatalog {
        val current = calendarTerm()
        val terms = (current.year downTo current.year - 5).flatMap { year ->
            listOf(2, 1).map { semester -> AcademicTerm("$year-${year + 1}-$semester") }
        }
        return AcademicStudyCatalog((listOf(current, current.next()) + terms).distinctBy { it.id }, current)
    }

    private suspend fun query(path: String, fields: Map<String, String>) = http.postForm(
        http.appUrl(path), fields.toList(), http.appUrl("xtgl/index_initMenu.html"), ajax = true
    )

    override suspend fun schedule(term: AcademicTerm): List<AcademicScheduleEntry> = session.withProtocolLock {
        val response = checked(query(school.schedulePath + "?gnmkdm=" + school.scheduleGnmkdm,
            zfTerm(term) + mapOf("kzlx" to "ck", "xsdm" to "")))
        sdutSchedule(response.text)
    }

    private fun paging(page: Int) = mapOf(
        "_search" to "false", "nd" to System.currentTimeMillis().toString(),
        "queryModel.showCount" to PAGE_SIZE.toString(), "queryModel.currentPage" to page.toString(),
        "queryModel.sortName" to "", "queryModel.sortOrder" to "asc", "time" to "0"
    )

    override suspend fun grades(term: AcademicTerm?): AcademicGradeReport = session.withProtocolLock {
        val (rows, _) = jsonPages { page ->
            query(school.gradesPath + "?doType=query&gnmkdm=" + school.gradeGnmkdm, zfTerm(term) + paging(page))
        }
        AcademicGradeReport(AcademicStudyParser.jsonGrades(asList(rows)))
    }

    override suspend fun exams(term: AcademicTerm): List<AcademicExam> = session.withProtocolLock {
        val (rows, _) = jsonPages { page ->
            query("kwgl/kscx_cxXsksxxIndex.html?doType=query&gnmkdm=N358105",
                zfTerm(term) + paging(page) + ("ksmcdmb_id" to ""))
        }
        AcademicStudyParser.jsonExams(asList(rows))
    }

    private fun checked(page: AcademicResponse): AcademicResponse {
        if (page.code in setOf(401, 403) || page.url.contains("/authserver/") ||
            page.url.contains("/xtgl/login_") || page.text.trim().trim('"') in setOf("notLogin", "sessionExpired") ||
            (page.text.trimStart().startsWith("<") && page.text.contains("用户登录")) ||
            AcademicHtml.isLoginPage(page.text)) throw AcademicException(AcademicStatus.SESSION_EXPIRED, "登录已失效，请重新登录")
        if (page.code !in 200..299) throw AcademicException(AcademicStatus.PAGE_CHANGED, "学校查询页面暂不可用")
        return page
    }

    private suspend fun jsonPages(request: suspend (Int) -> AcademicResponse): Pair<List<JSONObject>, JSONObject> {
        val result = mutableListOf<JSONObject>()
        val seenPages = mutableSetOf<String>()
        var summary = JSONObject()
        for (page in 1..100) {
            val response = checked(request(page))
            val rows = AcademicJson.objects(response.text, "items", "data")
            val root = runCatching { JSONObject(response.text) }.getOrDefault(JSONObject())
            if (page == 1) summary = root
            val total = AcademicJson.int(root, "count", "totalCount", "totalResult", "records")
                ?: if (school.academicType() != AcademicSystem.ZF) AcademicJson.int(root, "total") else null
            if (rows.isNotEmpty() && !seenPages.add(rows.joinToString { it.toString() }))
                throw AcademicException(AcademicStatus.PAGE_CHANGED, "学校重复返回同一页，请稍后重试")
            result += rows
            if (total != null && result.size >= total) return result to summary
            if (rows.isEmpty()) {
                if (total != null && result.size < total) throw AcademicException(AcademicStatus.PAGE_CHANGED, "学校返回的查询数据不完整，请刷新重试")
                return result to summary
            }
            if (total == null && rows.size < PAGE_SIZE) return result to summary
        }
        throw AcademicException(AcademicStatus.PAGE_CHANGED, "查询页数超过上限，请按学期查询")
    }

    private fun zfTerm(term: AcademicTerm?) = mapOf("xnm" to term?.year?.toString().orEmpty(),
        "xqm" to when (term?.semester) { 1 -> "3"; 2 -> "12"; 3 -> "16"; else -> "" })

    private fun asList(rows: List<JSONObject>) = JSONObject().put("items", JSONArray(rows)).toString()

    companion object {
        internal fun sdutSchedule(body: String): List<AcademicScheduleEntry> {
            val root = runCatching { JSONObject(body) }.getOrNull()
            val rows = root?.optJSONArray("kbList")
            if (root == null || rows == null || !root.optBoolean("success", true) ||
                root.optString("code") !in setOf("", "0", "200") ||
                root.optString("status").lowercase() in setOf("error", "failed", "failure"))
                throw AcademicException(AcademicStatus.PAGE_CHANGED, "教务未返回有效课表，已保留原课表")
            val entries = AcademicStudyParser.jsonSchedule(body)
            if ((rows.length() > 0 && entries.isEmpty()) ||
                entries.any { !cn.bg7qvu.sdutplus.schedule.ScheduleWeeks.parse(it.weeks).valid })
                throw AcademicException(AcademicStatus.PAGE_CHANGED, "课表周次或课程信息不完整，已保留原课表")
            return entries.distinct()
        }

        private const val PAGE_SIZE = 200
        internal fun calendarTerm(): AcademicTerm {
            val now = Calendar.getInstance(java.util.TimeZone.getTimeZone("Asia/Shanghai"))
            val year = now.get(Calendar.YEAR)
            val month = now.get(Calendar.MONTH)
            val start = if (month >= Calendar.AUGUST) year else year - 1
            val semester = if (month >= Calendar.AUGUST || month < Calendar.FEBRUARY) 1 else 2
            return AcademicTerm("$start-${start + 1}-$semester")
        }
    }
}
