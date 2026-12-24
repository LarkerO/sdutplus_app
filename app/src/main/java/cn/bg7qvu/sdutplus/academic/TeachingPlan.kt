package cn.bg7qvu.sdutplus.academic

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup

internal data class PlanOption(val id: String, val name: String)
internal data class PlanFilters(val year: String = "", val college: String = "", val major: String = "")
internal data class PlanCatalog(val years: List<PlanOption>, val colleges: List<PlanOption>,
    val majors: List<PlanOption>, val defaults: PlanFilters)
internal data class TeachingPlan(val id: String, val name: String, val year: String, val credits: String,
    val courseCount: String, val campus: String) {
    val title get() = listOf(year, name).filter(String::isNotBlank).joinToString(" · ")
    fun json() = JSONObject().put("jxzxjhxx_id", id).put("zymc", name).put("njmc", year)
        .put("zdxf", credits).put("kcs", courseCount).put("xqmc", campus)
}
internal data class PlanCourse(val id: String, val code: String, val name: String, val credits: String,
    val hours: String, val nature: String, val category: String, val module: String,
    val year: String, val semester: String, val college: String) {
    val term get() = listOf(year, semester.takeIf(String::isNotBlank)?.let { "第${it}学期" }.orEmpty())
        .filter(String::isNotBlank).joinToString(" · ")
    fun json() = JSONObject().put("jxzxjhkcxx_id", id).put("kch", code).put("kcmc", name)
        .put("xf", credits).put("zxs", hours).put("kcxzmc", nature).put("kclbmc", category)
        .put("xfyqjdmc", module).put("jyxdxnm", year).put("jyxdxqm", semester).put("kkbmmc", college)
}
internal data class PlanRequirement(val id: String, val parent: String, val name: String,
    val credits: String, val relation: String, val courseKind: String) {
    fun json() = JSONObject().put("id", id).put("parent", parent).put("name", name)
        .put("credits", credits).put("relation", relation).put("courseKind", courseKind)
}
internal data class PlanPage(val plans: List<TeachingPlan>, val page: Int, val totalPages: Int, val total: Int)

/** Only known academic fields leave the parser. Never retain framework userModel objects. */
internal object TeachingPlanParser {
    private fun value(row: JSONObject, vararg keys: String): String = keys.firstNotNullOfOrNull { key ->
        row.opt(key)?.takeUnless { it == JSONObject.NULL }?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }.orEmpty()
    private fun plain(text: String) = Jsoup.parse(text).text()
    private fun changed(message: String): Nothing = throw AcademicException(AcademicStatus.PAGE_CHANGED, message)

    fun catalog(html: String): PlanCatalog {
        val doc = Jsoup.parse(html)
        fun options(id: String): List<PlanOption> {
            val select = doc.getElementById(id) ?: changed("学校计划筛选项已变化，请稍后重试")
            return select.select("option").map { PlanOption(it.attr("value"), it.text()) }
                .filter { it.id.isNotBlank() }.distinctBy { it.id }
        }
        fun selected(id: String) = doc.getElementById(id)?.select("option[selected]")
            ?.firstOrNull { it.attr("value").isNotBlank() }?.attr("value").orEmpty()
        return PlanCatalog(options("nj_cx"), options("jg_id"), options("zyh_id_cx"),
            PlanFilters(selected("nj_cx"), selected("jg_id"), selected("zyh_id_cx")))
    }

    fun plan(row: JSONObject): TeachingPlan {
        val id = value(row, "jxzxjhxx_id")
        val name = plain(value(row, "zymc"))
        if (id.isBlank() || name.isBlank()) changed("学校计划记录不完整")
        return TeachingPlan(id, name, value(row, "njmc", "njdm"), value(row, "zdxf"),
            value(row, "kcs"), value(row, "xqmc"))
    }

    fun course(row: JSONObject): PlanCourse {
        val id = value(row, "jxzxjhkcxx_id", "JXZXJHKCXX_ID")
        val name = plain(value(row, "kcmc", "KCMC"))
        if (id.isBlank() || name.isBlank()) changed("学校课程记录不完整，已保留上次结果")
        val semester = value(row, "jyxdxqm", "JYXDXQM")
        if (semester !in setOf("", "1", "2", "3")) changed("学校返回了无法识别的修读学期")
        return PlanCourse(id, value(row, "kch", "KCH"), name, value(row, "xf", "XF"),
            value(row, "zxs", "ZXS"), value(row, "kcxzmc", "KCXZMC"), value(row, "kclbmc"),
            value(row, "xfyqjdmc"), value(row, "jyxdxnm", "JYXDXNM"), semester, value(row, "kkbmmc"))
    }

    fun page(text: String, expected: Int): JSONObject {
        val root = runCatching { JSONObject(text) }.getOrNull() ?: changed("学校未返回计划列表")
        val items = root.optJSONArray("items") ?: changed("学校未返回计划列表")
        if (!root.optBoolean("success", true) || root.optInt("currentPage", -1) != expected ||
            root.optInt("totalCount", -1) < 0 || root.optInt("totalPage", -1) < 0 || items.length() > 1000)
            changed("学校计划分页信息不完整，请重试")
        return root
    }

    fun courses(text: String): List<PlanCourse> {
        val rows = runCatching { JSONArray(text) }.getOrNull() ?: changed("学校未返回节点课程")
        return (0 until rows.length()).map { course(rows.getJSONObject(it)) }
    }

    /** Read literal markup fragments; no JavaScript, eval, or remote code execution. */
    fun requirements(html: String): List<PlanRequirement> {
        val nodes = linkedMapOf<String, PlanRequirement>()
        val starts = Regex("<li\\s+id=['\"]li([^'\"]+)['\"][^>]*>").findAll(html).toList()
        for ((index, match) in starts.withIndex()) {
            val end = minOf(starts.getOrNull(index + 1)?.range?.first ?: html.length, match.range.first + 7000)
            val fragment = html.substring(match.range.first, end)
            fun attr(source: String, key: String) = Regex("\\b$key=['\"]([^'\"]*)['\"]")
                .find(source)?.groupValues?.get(1).orEmpty()
            val paragraph = Regex("<p\\b[^>]*yqzdxf=['\"]([^'\"]*)['\"][^>]*>([^<]*?)(?:&nbsp;|<)")
                .find(fragment) ?: continue
            val id = match.groupValues[1]
            val name = plain(paragraph.groupValues[2]).trim()
            if (name.isBlank()) continue
            val kind = Regex("<a\\b[^>]*jdkcsx=['\"]([^'\"]*)['\"]").find(fragment)?.groupValues?.get(1).orEmpty()
            val node = PlanRequirement(id, attr(match.value, "fxfyqjd_id"), name,
                paragraph.groupValues[1], attr(match.value, "xfyqzjdgx"), kind)
            val previous = nodes[id]
            nodes[id] = if (previous != null && node.courseKind.isBlank()) node.copy(courseKind = previous.courseKind) else node
        }
        // Also accept actual DOM nodes if a later school version renders them directly.
        val doc = Jsoup.parse(html)
        doc.select("li[xfyqjd_id]").forEach { li ->
            val title = li.selectFirst("p[yqzdxf]") ?: return@forEach
            val id = li.attr("xfyqjd_id")
            if (id.isNotBlank() && id !in nodes) nodes[id] = PlanRequirement(id, li.attr("fxfyqjd_id"),
                title.ownText().substringBefore("最低").trim(), title.attr("yqzdxf"), li.attr("xfyqzjdgx"),
                li.selectFirst("a[jdkcsx]")?.attr("jdkcsx").orEmpty())
        }
        if (nodes.isEmpty()) changed("学校修读要求格式已变化，请稍后重试")
        val result = nodes.values.toList()
        // Bound traversal and reject cycles before showing a hierarchy.
        val byId = result.associateBy { it.id }
        for (node in result) {
            val seen = mutableSetOf(node.id)
            var parent = byId[node.parent]
            while (parent != null) {
                if (!seen.add(parent.id)) changed("学校修读要求层级异常")
                parent = byId[parent.parent]
            }
        }
        return result
    }

    fun requirement(row: JSONObject) = PlanRequirement(row.getString("id"), row.getString("parent"),
        row.getString("name"), row.getString("credits"), row.getString("relation"), row.getString("courseKind"))
}
