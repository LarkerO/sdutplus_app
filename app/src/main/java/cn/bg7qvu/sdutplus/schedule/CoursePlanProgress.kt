package cn.bg7qvu.sdutplus.schedule

import cn.bg7qvu.sdutplus.academic.AcademicStudyParser
import cn.bg7qvu.sdutplus.academic.PlanCourse
import java.text.Normalizer
import java.util.Locale
import java.util.TimeZone

internal data class CoursePlanInfo(val credits: String = "", val hours: String = "", val note: String = "")

/** Counts timetable periods, never meetings or attendance. A two-period meeting adds two hours. */
internal object CoursePlanProgress {
    fun name(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .replace(Regex("\\s+"), "").uppercase(Locale.ROOT)

    fun describe(course: ScheduleCourseRecord, all: List<ScheduleCourseRecord>, termId: String,
        plan: List<PlanCourse>?, base: ScheduleTimeBase?, week: Int,
        occurrenceDate: String? = null, originalDate: String? = null): CoursePlanInfo {
        if (plan == null) return CoursePlanInfo(note = "教学执行计划尚未缓存，可在设置中同步")
        val sameName = plan.filter { name(it.name) == name(course.name) }.distinctBy { it.id }
        if (sameName.isEmpty()) return CoursePlanInfo(note = "教学执行计划中未找到同名课程")
        val term = AcademicStudyParser.term(termId)
        val sameTerm = if (term == null) emptyList() else sameName.filter {
            it.year == "${term.year}-${term.year + 1}" && it.semester == term.semester.toString()
        }
        val row = (sameTerm.ifEmpty { sameName }).singleOrNull()
            ?: return CoursePlanInfo(note = "计划中有多条同名课程，暂不匹配学分与学时")
        val credits = row.credits.takeIf(String::isNotBlank)?.let { "$it 学分" }.orEmpty()
        val total = runCatching { row.hours.toBigDecimal().stripTrailingZeros().toPlainString() }.getOrDefault(row.hours)
        val totalText = if (total.isBlank()) "总学时未注明" else "共 $total 学时"
        val range = ordinal(course, all, base, week, occurrenceDate, originalDate)
        val progress = range?.let { if (it.first == it.last) "第 ${it.first} 学时" else "第 ${it.first}–${it.last} 学时" }
        return CoursePlanInfo(credits, listOfNotNull(progress, totalText).joinToString(" / "),
            if (range == null) "当前课次无法定位，仅显示计划总学时" else "按课表排课顺序计算，每节课 1 学时")
    }

    private data class Slot(val date: String, val period: Int)
    internal fun ordinal(course: ScheduleCourseRecord, all: List<ScheduleCourseRecord>, base: ScheduleTimeBase?, week: Int,
        occurrenceDate: String? = null, originalDate: String? = null): IntRange? {
        if (base == null || ScheduleDates.firstWeekDate(base.firstWeekDate) == null) return null
        val matching = all.filter { name(it.name) == name(course.name) }
        if (matching.none { it.id == course.id } || matching.any {
            !ScheduleWeeks.parse(it.weeks).valid || it.day !in 1..7 || it.startPeriod !in 1..16 || it.endPeriod !in it.startPeriod..16
        }) return null
        // Only civil dates and period indexes matter here. Clock presets must not change hour counts.
        val countingBase = base.copy(periodStarts = (1..16).associateWith { "${it.toString().padStart(2, '0')}:00" },
            periodEnds = (1..16).associateWith { "${it.toString().padStart(2, '0')}:45" })
        val zone = TimeZone.getTimeZone("Asia/Shanghai")
        val occurrences = ScheduleOccurrenceResolver.resolve(matching, countingBase, zone)
        val date = occurrenceDate ?: if (week in 1..ScheduleMaxWeeks)
            ScheduleDates.date(base.firstWeekDate, week, course.day, zone)?.let { ScheduleTimeBase.dateFromMillis(it.timeInMillis, zone) }
            else null
        if (date == null) return null
        val selected = occurrences.filter {
            it.course.id == course.id && (if (occurrenceDate != null) ScheduleTimeBase.dateFromMillis(it.startsAt, zone) == date else it.originalDate == date) &&
                (originalDate == null || it.originalDate == originalDate)
        }.singleOrNull() ?: return null
        fun slots(occurrence: ScheduleOccurrence) = (occurrence.course.startPeriod..occurrence.course.endPeriod)
            .map { Slot(ScheduleTimeBase.dateFromMillis(occurrence.startsAt, zone), it) }
        // Imported splits, changing teachers and merged lab metadata cannot double-count a period.
        val ordered = occurrences.flatMap(::slots).distinct().sortedWith(compareBy<Slot> { it.date }.thenBy { it.period })
        val indexes = slots(selected).map { ordered.indexOf(it) + 1 }
        if (indexes.isEmpty() || indexes.any { it < 1 }) return null
        return indexes.min()..indexes.max()
    }
}
