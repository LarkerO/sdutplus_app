package cn.bg7qvu.sdutplus.study

import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Read-only refresh using the user's isolated 学习通 browser session. */
internal object ChaoxingReader {
    private const val CATALOG = "https://mooc1-api.chaoxing.com/mycourse/backclazzdata?view=json&rss=1"
    private const val TASKS = "https://mooc1.chaoxing.com/mooc-ans/work/api/task"
    private val client by lazy {
        OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .callTimeout(12, TimeUnit.SECONDS).retryOnConnectionFailure(false).build()
    }

    private suspend fun get(url: String, cookies: (String) -> String?): JSONObject {
        val cookie = cookies(url)?.takeIf { it.isNotBlank() } ?: error("请先登录")
        return withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url).header("Cookie", cookie)
                .header("Referer", LearningSite.CX.entry).header("Accept", "application/json").build()
            client.newCall(request).execute().use { response ->
                require(response.isSuccessful)
                val body = response.peekBody(2_000_001L).bytes()
                require(body.size <= 2_000_000)
                JSONObject(String(body, Charsets.UTF_8))
            }
        }
    }

    data class Course(val id: String, val clazz: String, val name: String) {
        val url get() = "https://mooc1.chaoxing.com/visit/stucoursemiddle?courseid=$id&clazzid=$clazz"
    }
    fun catalog(obj: JSONObject): List<Course> {
        val list = obj.getJSONArray("channelList")
        return (0 until list.length()).mapNotNull { i ->
            val content = list.getJSONObject(i).optJSONObject("content") ?: return@mapNotNull null
            val course = content.optJSONObject("course")?.optJSONArray("data")?.optJSONObject(0) ?: return@mapNotNull null
            val id = course.optString("id")
            val clazz = content.optString("id")
            val name = course.optString("name").trim()
            if (id.toLongOrNull() == null || clazz.toLongOrNull() == null || name.isBlank()) null
            else Course(id, clazz, name.take(240))
        }.distinctBy { it.id to it.clazz }
    }

    fun tasks(c: Course, page: JSONObject): List<LearningItem> {
        require(page.optBoolean("status") || page.optInt("status") == 1)
        val list = page.getJSONArray("data")
        return (0 until list.length()).map { i ->
            val t = list.getJSONObject(i)
            val status = t.optInt("stuStatus", -1)
            val peer = t.optInt("evaluation") > 0
            val state = when {
                status == 4 || status == 3 && !peer -> WorkState.DONE
                t.optInt("taskStatus") == 2 -> WorkState.CLOSED
                status in listOf(0, 1, 2, 5) -> WorkState.OPEN
                else -> WorkState.UNKNOWN
            }
            val end = t.optLong("endTime").let { if (it in 1000000000..4102444800L) it * 1000 else it }
            val path = t.optString("taskUrl")
            val link = if (path.startsWith("/")) "https://mooc1.chaoxing.com$path" else path.ifBlank { c.url }
            val id = listOf("taskId","id","workId").firstOrNull { !t.isNull(it) }?.let { t.optString(it) }.orEmpty()
            val title = t.getString("title").trim()
            require(title.isNotEmpty() && title.length <= 256 && id.length <= 256)
            LearningItem(c.id, c.name, id, title, if (peer) "互评" else "作业", state,
                end.takeIf { it in 946684800000L..4102444800000L }, LearningSite.CX.link(link))
        }
    }

    suspend fun read(cookies: (String) -> String?, progress: (String) -> Unit): List<LearningItem> {
        val courses = catalog(get(CATALOG, cookies))
        require(courses.isNotEmpty())
        val result = mutableListOf<LearningItem>()
        for ((index, c) in courses.withIndex()) {
            currentCoroutineContext().ensureActive()
            progress("正在读取学习通作业 · 第 ${index + 1} / ${courses.size} 门")
            result.add(LearningItem(c.id, c.name, c.id, c.name, "课程", WorkState.COURSE, null, c.url))
            var seen = 0
            for (page in 1..10) {
                val url = "$TASKS?courseId=${c.id}&classId=${c.clazz}&pageNum=$page&pageSize=100"
                val json = get(url, cookies)
                val rows = tasks(c, json)
                result.addAll(rows)
                seen += rows.size
                val total = json.optInt("total", -1)
                require(total < 0 || seen <= total)
                if (seen == total || total < 0 && rows.size < 100) break
                require(rows.isNotEmpty() && page < 10)
            }
        }
        return result
    }
}
