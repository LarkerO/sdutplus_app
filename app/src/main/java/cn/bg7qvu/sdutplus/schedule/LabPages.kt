package cn.bg7qvu.sdutplus.schedule

import org.json.JSONArray
import org.json.JSONObject

/** A sync is committed only after the same unfiltered semester query has returned every page. */
internal class LabPages(private val term: String) {
    private var rows = JSONArray()
    private var total = -1
    private var size = 0
    var next = 1
        private set

    fun accept(message: JSONObject): List<ScheduleCourseRecord>? {
        val query = message.getJSONObject("query")
        require(query.getString("yearterm") == term && query.optString("course_id").isBlank())
        val page = query.getInt("currpage")
        val limit = query.getInt("pagesize")
        val batch = message.getJSONArray("rows")
        val count = message.getInt("total")
        require(count in 0..1000 && limit in 1..1000 && page in 1..1000)
        if (page == 1) {
            rows = JSONArray()
            total = count
            size = limit
            next = 1
        }
        require((page == 1 || rows.length() < count) && page == next && total == count && limit == size && batch.length() == minOf(size, count - rows.length()))
        repeat(batch.length()) { rows.put(batch.getJSONObject(it)) }
        next++
        return if (rows.length() == count) LabSchedule.parse(rows, term) else null
    }
}
