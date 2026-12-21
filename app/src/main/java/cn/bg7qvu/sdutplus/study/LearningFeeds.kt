package cn.bg7qvu.sdutplus.study

import org.json.JSONObject
import java.util.Calendar
import java.util.TimeZone

/** Only complete pending lists may retire previously observed entries. */
internal object LearningFeeds {
    private val date = Regex("""(\d{4})[-/年](\d{1,2})[-/月](\d{1,2})日?(?:[ T]+(\d{1,2}):(\d{2})(?::(\d{2}))?)?""")
    fun due(raw: String): Long? {
        raw.toLongOrNull()?.let {
            return (if (it < 10_000_000_000L) it * 1000 else it).takeIf { ms -> ms in 946684800000L..4102444800000L }
        }
        val m = date.matchEntire(raw.trim())?.groupValues ?: return null
        return runCatching {
            Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai")).apply {
                clear()
                isLenient = false
                set(m[1].toInt(), m[2].toInt() - 1, m[3].toInt(), m[4].toIntOrNull() ?: 23,
                    m[5].toIntOrNull() ?: 59, m[6].toIntOrNull() ?: 0)
            }.timeInMillis
        }.getOrNull()
    }

    private fun JSONObject.field(vararg keys: String): String {
        for (key in keys) {
            if (isNull(key)) continue
            val value = optString(key).replace(Regex("<[^>]*>"), "").trim()
            require(value.length <= 256)
            if (value.isNotEmpty()) return value
        }
        return ""
    }

    fun companionTasks(body: JSONObject, kind: String): List<LearningItem> {
        require(body.getInt("status") == 1)
        val data = body.getJSONObject("datas")
        val names = mutableMapOf<String,String>()
        data.optJSONArray("courseList")?.let { list ->
            repeat(list.length()) {
                val c = list.getJSONObject(it)
                names[c.field("id")] = c.field("name", "coursename")
            }
        }
        val list = data.getJSONArray(if (kind == "测试") "testList" else "hwtList")
        require(list.length() <= 1000)
        return (0 until list.length()).map {
            val t = list.getJSONObject(it)
            val cid = t.field("courseId")
            val title = t.field("title")
            require(title.isNotEmpty())
            val link = if (cid.toLongOrNull() == null) LearningSite.ETC.entry else
                "https://etcnew.sdut.edu.cn/meol/jpk/course/layout/newpage/index.jsp?courseId=$cid"
            LearningItem(cid, t.field("courseName").ifBlank { names[cid].orEmpty() }, t.field("id"),
                title, kind, WorkState.OPEN, due(t.field("deadline", "expiredTimeStr", "endDate")), link, feed = "etc")
        }
    }

    fun wisdomPage(body: JSONObject, page: Int): Pair<Int,List<LearningItem>> {
        require(body.getInt("code") == 200)
        val data = body.getJSONObject("data")
        require(data.getInt("currPage") == page)
        val total = data.getInt("totalCount")
        val list = data.getJSONArray("list")
        require(total in 0..1000 && list.length() <= total)
        return total to (0 until list.length()).map {
            val task = list.getJSONObject(it)
            val detail = task.optJSONObject("content") ?: task
            val name = detail.field("taskName").ifBlank { task.field("title") }
            require(name.isNotEmpty())
            val cid = detail.field("courseId").ifBlank { task.field("courseId") }
            val course = detail.field("courseName").ifBlank { task.field("courseName") }
            val kind = if (task.optInt("homeworkType") == 2 || detail.optInt("taskType") == 2) "考试" else "作业"
            LearningItem(cid, course, detail.field("taskId","id").ifBlank { task.field("id") },
                name, kind, WorkState.OPEN, due(detail.field("endTime").ifBlank { task.field("endTime") }),
                LearningSite.ZHS.link(detail.field("linkUrl").ifBlank { task.field("url") }),
                feed = if (task.optInt("courseType") == 3 || detail.has("taskName")) "ai" else "shared")
        }
    }

    fun reconcile(site: LearningSite, old: LearningData, rows: List<LearningItem>, now: Long): LearningData {
        val keys = rows.mapTo(hashSetOf()) { it.key }
        val courses = rows.filter { it.state == WorkState.COURSE }.mapTo(hashSetOf()) { it.group }
        val previous = old.rows.map { item ->
            val covered = when (site) {
                LearningSite.CX -> item.group in courses && item.kind in setOf("作业","互评")
                LearningSite.ETC -> item.kind in setOf("作业","测试","互评") && item.feed == "etc"
                LearningSite.ZHS -> item.feed == "shared"
            }
            // Disappearance is not proof of submission. Stop reminders until the user can verify.
            if (covered && item.state == WorkState.OPEN && item.key !in keys) item.copy(state = WorkState.UNKNOWN)
            else item
        }
        return old.copy(rows = previous).merge(rows, now)
    }
}
