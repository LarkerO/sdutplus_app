package cn.bg7qvu.sdutplus.schedule

import android.content.Context
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.study.AcademicDataScope
import cn.bg7qvu.sdutplus.study.AcademicSnapshotStore
import org.json.JSONArray
import org.json.JSONObject

internal object LabSchedule {
    const val KIND = "sdut-labs"
    fun read(context: Context, account: String, term: String): List<ScheduleCourseRecord> {
        val user = UserManager.getInstance()
        val school = user.currentSchool ?: return emptyList()
        if (account != user.currentAccountStorageKey || term.isBlank()) return emptyList()
        val scope = AcademicDataScope.forSchool(account, school)
        val data = AcademicSnapshotStore.from(context, user.sessionState).read(scope, KIND, term)?.data
        return ReminderJson.courses(data?.optString("courses")).orEmpty()
    }

    private val semester = Regex("""\d{4}-\d{4}-[123]""")
    private val date = Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})(?:[ T]|$)""")
    private val metadata = Regex("create|update|modif|add_?time|gmt", RegexOption.IGNORE_CASE)

    private fun belongs(row: JSONObject, term: String): Boolean {
        val y = term.take(4).toInt()
        return row.keys().asSequence().all { key ->
            val value = row.optString(key).trim()
            if (semester.matches(value)) return@all value == term
            if (metadata.containsMatchIn(key)) return@all true
            val match = date.find(value) ?: return@all true
            val (year, month, day) = match.destructured
            val stamp = year.toInt() * 10000 + month.toInt() * 100 + day.toInt()
            when (term.last()) {
                '1' -> stamp in y * 10000 + 810..(y + 1) * 10000 + 215
                '2' -> stamp in (y + 1) * 10000 + 210..(y + 1) * 10000 + 731
                else -> true
            }
        }
    }

    fun parse(rows: JSONArray, term: String): List<ScheduleCourseRecord> {
        require(semester.matches(term) && rows.length() <= 1000)
        return (0 until rows.length()).mapNotNull { i ->
            val row = rows.getJSONObject(i)
            if (!belongs(row, term)) return@mapNotNull null
            fun field(key: String) = if (row.isNull(key)) "" else row.getStringOrNumber(key)
            val week = field("week").toInt()
            val day = field("week_day").toInt()
            val start = field("jc_start").toInt()
            val end = field("jc_end").ifBlank { start.toString() }.toInt()
            require(week in 1..ScheduleMaxWeeks && day in 1..7 && start in 1..16 && end in start..16)
            val project = field("exp_name")
            val course = field("course_name").ifBlank { project }
            require(course.isNotEmpty())
            val room = field("room_name")
            val teacher = field("teacher_name")
            val id = "lab:" + ScheduleIdentity.digest(listOf(term, course, project, week, day, start, end, room).joinToString("|"))
            val details = listOf(ScheduleDetail("lab.source", "来源", "实验教学平台"),
                ScheduleDetail("lab.project", "实验项目", project), ScheduleDetail("lab.seat", "座位号", field("seat_number")),
                ScheduleDetail("lab.form", "实验形式", field("form"))).filter { it.value.isNotBlank() }
            ScheduleCourseRecord(id, course, teacher, room, day, start, end, week.toString(), details = details)
        }.distinctBy { it.id }.also { require(rows.length() == 0 || it.isNotEmpty()) }
    }

    private fun JSONObject.getStringOrNumber(key: String): String {
        val v = get(key)
        require(v is String || v is Number)
        return v.toString().trim().also { require(it.length <= 256) }
    }

    // Only replace an unambiguous occurrence. Never mutate the underlying registrar cache.
    fun merge(base: List<ScheduleCourseRecord>, labs: List<ScheduleCourseRecord>): List<ScheduleCourseRecord> {
        if (labs.isEmpty()) return base
        fun normalized(s: String) = s.replace(Regex("\\s+"), "")
        val slotCounts = labs.groupingBy { listOf(it.day, it.startPeriod, it.endPeriod, it.weeks, normalized(it.name)) }.eachCount()
        val removed = mutableMapOf<String, MutableSet<Int>>()
        val additions = labs.map { lab ->
            val week = lab.weeks.toInt()
            val slot = listOf(lab.day, lab.startPeriod, lab.endPeriod, lab.weeks, normalized(lab.name))
            if (slotCounts[slot] != 1) return@map lab
            val parent = base.singleOrNull { c ->
                !c.custom && c.day == lab.day && c.startPeriod == lab.startPeriod && c.endPeriod == lab.endPeriod &&
                    week in ScheduleWeeks.parse(c.weeks).weeks && normalized(c.name) == normalized(lab.name) &&
                    (c.location.isBlank() || lab.location.isBlank() || normalized(c.location) == normalized(lab.location))
            } ?: return@map lab
            removed.getOrPut(parent.id) { mutableSetOf() }.add(week)
            val id = if (ScheduleWeeks.parse(parent.weeks).weeks.size == 1) parent.id else lab.id
            lab.copy(id = id, name = parent.name, teacher = lab.teacher.ifBlank { parent.teacher },
                location = lab.location.ifBlank { parent.location },
                details = ScheduleDetails.merge(lab.details, parent.forWeeks(setOf(week)).details))
        }
        return base.mapNotNull { c ->
            val skip = removed[c.id] ?: return@mapNotNull c
            val remaining = ScheduleWeeks.parse(c.weeks).weeks - skip
            if (remaining.isEmpty()) null else c.forWeeks(remaining)
        } + additions
    }

    private fun ScheduleCourseRecord.forWeeks(keep: Set<Int>) = copy(weeks = keep.joinToString(","),
        details = details.mapNotNull { field ->
            val weeks = field.weeks ?: return@mapNotNull field
            weeks.filter { it in keep }.takeIf { it.isNotEmpty() }?.let { field.copy(weeks = it) }
        })
}
