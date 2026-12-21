package cn.bg7qvu.sdutplus.ui.screen

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.schedule.ScheduleDates
import cn.bg7qvu.sdutplus.schedule.ScheduleWidgetExams
import cn.bg7qvu.sdutplus.study.AcademicSnapshotStore
import cn.bg7qvu.sdutplus.study.ExamRecord
import cn.bg7qvu.sdutplus.ui.system.SystemCard
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class ScheduleExamRow(val week: Int, val day: Int, val start: Long, val title: String, val detail: String)
internal val LocalScheduleExams = compositionLocalOf<List<ScheduleExamRow>> { emptyList() }

internal fun scheduleExamRows(records: List<ExamRecord>, first: String?): List<ScheduleExamRow> {
    val zone = TimeZone.getTimeZone("Asia/Shanghai")
    return records.mapNotNull { record ->
        val slot = ScheduleWidgetExams.occurrence(record, zone) ?: return@mapNotNull null
        val week = ScheduleDates.weekIndexAt(first, slot.startsAt, zone) ?: return@mapNotNull null
        val exam = record.exam
        val seat = exam.seatNumber.takeIf { it.isNotBlank() }?.let { "座位 $it" }
        ScheduleExamRow(week, slot.course.day, slot.startsAt, slot.course.name,
            listOfNotNull(exam.examTime, slot.course.location, seat).joinToString(" · "))
    }.sortedBy { it.start }
}

@Composable
internal fun rememberScheduleExams(account: String, term: String, first: String?, active: Boolean): List<ScheduleExamRow> {
    val context = LocalContext.current
    val user = UserManager.getInstance()
    val school = user.currentSchool?.id ?: return emptyList()
    if (!active || term.isBlank() || first.isNullOrBlank()) return emptyList()
    val revision by remember(context) { AcademicSnapshotStore.from(context, user.sessionState).revision }.collectAsState()
    return key(account, school, term, first) {
        produceState<List<ScheduleExamRow>>(emptyList(), revision) {
            value = withContext(Dispatchers.IO) {
                scheduleExamRows(ScheduleWidgetExams.read(context, account, school, term), first)
            }
        }.value
    }
}

@Composable
internal fun ScheduleExamCards(week: Int, day: Int? = null) {
    LocalScheduleExams.current.filter { it.week == week && (day == null || day == it.day) }.forEach { row ->
        SystemCard(Modifier.fillMaxWidth()) {
            Text(row.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Text(row.detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
