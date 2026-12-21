package cn.bg7qvu.sdutplus.study

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*

internal enum class LearningSite(val label: String, val entry: String, vararg val domains: String) {
    CX("学习通", "https://mooc2-ans.chaoxing.com/mooc2-ans/visit/interaction", "chaoxing.com"),
    ZHS("智慧树", "https://onlineweb.zhihuishu.com/onlinestuh5", "zhihuishu.com", "polymas.com"),
    ETC("课程伴侣", "https://etcnew.sdut.edu.cn/meol/index.do", "etcnew.sdut.edu.cn");

    fun accepts(raw: String, login: Boolean = false): Boolean {
        val url = raw.toHttpUrlOrNull() ?: return false
        return url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() &&
            (domains.any { url.host == it || url.host.endsWith(".$it") } ||
                login && url.host in setOf("authserver.sdut.edu.cn", "ehall.sdut.edu.cn"))
    }

    // Never persist a URL containing login state, signed parameters or a fragment.
    fun link(raw: String): String {
        if (!accepts(raw)) return entry
        val url = raw.toHttpUrlOrNull() ?: return entry
        if (this == ETC && url.encodedPath == "/meol/personal.do") return entry
        if (url.encodedPath.contains(Regex("login|logout|auth|submit|delete|ticket", RegexOption.IGNORE_CASE))) return entry
        val safe = url.newBuilder().query(null).fragment(null)
        for (key in url.queryParameterNames) {
            if (key.lowercase() !in setOf("courseid","classid","clazzid","taskid","workid","examid","id","recruitid")) continue
            val v = url.queryParameter(key) ?: continue
            if (v.matches(Regex("[a-zA-Z0-9_-]{1,64}"))) safe.addQueryParameter(key, v)
        }
        return safe.build().toString()
    }
}

internal enum class WorkState(val label: String) {
    OPEN("待完成"), UNKNOWN("提交状态待确认"), DONE("已完成"), CLOSED("已截止"), COURSE("课程")
}

internal data class LearningItem(
    val courseId: String, val course: String, val id: String, val title: String,
    val kind: String, val state: WorkState, val due: Long?, val url: String,
    val progress: String = "", val feed: String = ""
) {
    val group get() = courseId.ifBlank { "name:$course" }
    val key get() = listOf(group, if (state == WorkState.COURSE) "课程" else kind,
        id.ifBlank { "title:$title@$due" })
    fun status(now: Long) = if (state == WorkState.OPEN && due != null && due <= now) WorkState.CLOSED else state
    fun json() = JSONObject().put("courseId", courseId).put("course", course).put("id", id)
        .put("title", title).put("kind", kind).put("state", state.name).put("due", due)
        .put("url", url).put("progress", progress).put("feed", feed)
}

internal data class LearningData(
    val rows: List<LearningItem> = emptyList(), val hidden: Set<String> = emptySet(), val synced: Long = 0
) {
    fun visible() = rows.filter { it.group !in hidden && it.state != WorkState.COURSE }
        .sortedBy { it.due ?: Long.MAX_VALUE }
    fun pending(now: Long) = visible().count { it.status(now) == WorkState.OPEN }
    fun merge(incoming: List<LearningItem>, now: Long, collecting: Boolean = false): LearningData {
        val all = rows.associateByTo(linkedMapOf()) { it.key }
        for (row in incoming) {
            val old = all[row.key]
            // A summary response can arrive after the detailed task list during the same scan.
            // A later, separate sync may legitimately reopen returned work.
            if (collecting && old != null && (old.state == WorkState.DONE ||
                old.state != WorkState.UNKNOWN && row.state == WorkState.UNKNOWN)) continue
            all[row.key] = if (old == null) row else row.copy(
                course = row.course.ifBlank { old.course }, progress = row.progress.ifBlank { old.progress },
                due = if (row.state == WorkState.COURSE) row.due ?: old.due else row.due)
        }
        require(all.size <= 3000)
        val names = all.values.filter { it.state == WorkState.COURSE }.associate { it.group to it.course }
        return copy(rows = all.values.map { r -> names[r.group]?.let { r.copy(course = it) } ?: r }, synced = now)
    }
    fun json() = JSONObject().put("rows", JSONArray(rows.map { it.json() }))
        .put("hidden", JSONArray(hidden.toList())).put("synced", synced)
    companion object {
        fun read(site: LearningSite, obj: JSONObject): LearningData {
            val hidden = obj.getJSONArray("hidden")
            return LearningData(parse(site, obj.getJSONArray("rows")),
                (0 until hidden.length()).map { hidden.getString(it) }.toSet(), obj.getLong("synced"))
        }
        fun parse(site: LearningSite, array: JSONArray): List<LearningItem> {
            require(array.length() <= 3000)
            return (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                fun field(k: String) = if (o.isNull(k)) "" else o.getString(k).trim().also { require(it.length <= 256) }
                val title = field("title")
                val kind = field("kind")
                require(title.isNotBlank() && kind in setOf("作业","考试","任务","测试","互评","课程","AI课","共享课"))
                val due = o.optLong("due", 0L).takeIf { it in 946684800000L..4102444800000L }
                LearningItem(field("courseId"), field("course"), field("id"), title, kind,
                    WorkState.valueOf(field("state")), due, site.link(o.optString("url")), field("progress"), field("feed"))
            }
        }
    }
}

internal fun learningTime(value: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).apply {
    timeZone = TimeZone.getTimeZone("Asia/Shanghai")
}.format(Date(value))
