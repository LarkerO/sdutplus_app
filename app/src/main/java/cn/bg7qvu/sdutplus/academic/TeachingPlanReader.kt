package cn.bg7qvu.sdutplus.academic

import cn.bg7qvu.sdutplus.manager.SessionToken
import cn.bg7qvu.sdutplus.manager.UserManager
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

internal class TeachingPlanReader(private val session: AcademicSession, private val http: AcademicHttpTransport) {
    private val entry get() = url("jxzxjhck_cxJxzxjhckIndex.html", "layout" to "default")
    private fun url(path: String, vararg args: Pair<String, String>) = http.appUrl("jxzxjhgl/$path")
        .toHttpUrl().newBuilder().addQueryParameter("gnmkdm", "N153540").apply {
            args.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build().toString()

    private fun checked(response: AcademicResponse): String {
        val text = response.text
        if (response.url.contains("/authserver/") || response.url.contains("/xtgl/login_") ||
            AcademicHtml.isLoginPage(text) || text.contains("用户登录") ||
            text.trim().trim('"') in setOf("notLogin", "sessionExpired"))
            throw AcademicException(AcademicStatus.SESSION_EXPIRED, "教务登录已过期，请重新认证")
        if (response.code !in 200..299) fail("学校教学执行计划暂不可用")
        return text
    }

    suspend fun catalog(): PlanCatalog = session.withProtocolLock {
        TeachingPlanParser.catalog(checked(http.get(entry)))
    }

    suspend fun majors(college: String): List<PlanOption> = session.withProtocolLock {
        val path = http.appUrl("xtgl/comm_cxZydmList.html").toHttpUrl().newBuilder()
            .addQueryParameter("gnmkdm", "N153540").addQueryParameter("jg_id", college).build().toString()
        val rows = org.json.JSONArray(checked(http.get(path, entry, ajax = true)))
        (0 until rows.length()).map { rows.getJSONObject(it) }.map {
            PlanOption(it.getString("zyh_id"), it.getString("zymc"))
        }.distinctBy { it.id }
    }

    private fun paging(page: Int) = mapOf("queryModel.showCount" to "15", "queryModel.currentPage" to "$page",
        "queryModel.sortName" to " ", "queryModel.sortOrder" to "asc", "_search" to "false",
        "nd" to System.currentTimeMillis().toString(), "time" to "0")

    suspend fun plans(filters: PlanFilters, page: Int = 1): PlanPage = session.withProtocolLock {
        val fields = paging(page) + mapOf("jg_id" to filters.college, "njdm_id" to filters.year,
            "zyh_id" to filters.major, "dlbs" to "", "currentPage_cx" to "")
        val root = TeachingPlanParser.page(checked(http.postForm(url("jxzxjhck_cxJxzxjhckIndex.html", "doType" to "query"),
            fields.toList(), entry, ajax = true)), page)
        val rows = root.getJSONArray("items")
        PlanPage((0 until rows.length()).map { TeachingPlanParser.plan(rows.getJSONObject(it)) }, page,
            root.getInt("totalPage"), root.getInt("totalCount"))
    }

    suspend fun courses(plan: String): List<PlanCourse> = session.withProtocolLock {
        val result = linkedMapOf<String, PlanCourse>()
        var total: Int? = null
        for (page in 1..300) {
            val fields = paging(page) + mapOf("jxzxjhxx_id" to plan, "jyxdxnm" to "", "jyxdxqm" to "",
                "yxxdxnm" to "", "yxxdxqm" to "", "shzt" to "", "kch" to "", "xdlx" to "",
                "queryModel.sortName" to "jyxdxnm,jyxdxqm,kch ")
            val root = TeachingPlanParser.page(checked(http.postForm(url("jxzxjhkcxx_cxJxzxjhkcxxIndex.html", "doType" to "query"),
                fields.toList(), entry, ajax = true)), page)
            val count = root.getInt("totalCount")
            if (total != null && total != count) fail("学校课程列表已变化，请重新刷新")
            total = count
            val rows = root.getJSONArray("items")
            for (index in 0 until rows.length()) {
                val row = TeachingPlanParser.course(rows.getJSONObject(index))
                if (result.put(row.id, row) != null) fail("学校重复返回课程，已保留上次结果")
            }
            if (result.size == count) return@withProtocolLock result.values.toList()
            if (result.size > count || rows.length() == 0 || page >= root.getInt("totalPage"))
                fail("学校课程列表不完整，已保留上次结果")
        }
        fail("课程页数过多，请稍后重试")
    }

    suspend fun requirements(plan: String): List<PlanRequirement> = session.withProtocolLock {
        TeachingPlanParser.requirements(checked(http.get(url("jxzxjhck_cxJxzxjhxdyqIndex.html", "jxzxjhxx_id" to plan), entry, ajax = true)))
    }

    suspend fun nodeCourses(node: String): List<PlanCourse> = session.withProtocolLock {
        TeachingPlanParser.courses(checked(http.postForm(url("jxzxjhxfyq_cxJxzxjhxfyqKcxx.html"),
            listOf("xfyqjd_id" to node, "jdkcsx" to "1"), entry, ajax = true)))
    }

    suspend fun pdf(plan: String): ByteArray = session.withProtocolLock {
        http.getTeachingPlanPdf(url("jxzxjhxxwh_cxDyJxzxjhxx.html", "jxzxjhxx_id" to plan), entry)
    }

    private fun fail(message: String): Nothing = throw AcademicException(AcademicStatus.PAGE_CHANGED, message)

    companion object {
        fun current(expected: SessionToken): TeachingPlanReader {
            val user = UserManager.getInstance()
            return synchronized(user.sessionState) {
                if (!user.sessionState.isCurrent(expected)) throw CancellationException("Session replaced")
                val school = user.currentSchool ?: throw AcademicException(AcademicStatus.SESSION_EXPIRED, "请先登录教务")
                if (user.currentAccountStorageKey != expected.accountStorageKey || !AcademicGatewayFactory.supports(school))
                    throw CancellationException("Account replaced")
                val session = AcademicGatewayFactory.sharedSession(school, expected.accountStorageKey)
                    ?: throw AcademicException(AcademicStatus.SESSION_EXPIRED, "请先恢复教务登录")
                TeachingPlanReader(session, AcademicHttpTransport(school, session))
            }
        }
    }
}
