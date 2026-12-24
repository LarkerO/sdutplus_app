package cn.bg7qvu.sdutplus.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.schedule.*
import cn.bg7qvu.sdutplus.study.*
import cn.bg7qvu.sdutplus.ui.system.*
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable
internal fun LabSettingsEntry() {
    val context = LocalContext.current
    val user = UserManager.getInstance()
    val session by user.sessionState.state.collectAsState()
    val token = session.token
    val school = user.currentSchool ?: return
    val account = token.accountStorageKey
    var showing by remember(token) { mutableStateOf(false) }
    InsetGroupedRow("实验教学平台", subtitle = "选择学期，登录学校平台并同步实验课表", onClick = { showing = true })
    if (!showing) return
    val current = remember(token) { ScheduleCacheStore(context.getSharedPreferences("schedule_cache", android.content.Context.MODE_PRIVATE))
        .currentTerm(account, school.id) }
    val terms = remember(current) {
        // Include short terms and the previous year for browsing/importing past experiments.
        val year = current.year.takeIf { it > 0 } ?: cn.bg7qvu.sdutplus.academic.AcademicStudyReader.calendarTerm().year
        ((year - 1)..(year + 1)).flatMap { y -> (1..3).map { "$y-${y + 1}-$it" } }
    }
    var term by remember(token) { mutableStateOf(current.id) }
    var portal by remember(token, term) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val scheduler = remember { ScheduleReminderScheduler.get(context) }
    val revision = scheduler.revision
    val count = remember(token, term, revision) { LabSchedule.read(context, account, term).size }
    GlassSubpage(onDismiss = { showing = false }) { close ->
        GlassPageScaffold("实验教学平台", onBack = close) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(PagePadding), verticalArrangement = Arrangement.spacedBy(SectionSpacing)) {
                InsetGroupedSection(header = "导入目标", footer = "请核对学校平台的登录身份和学期；读取完成后仍需确认导入。") {
                    InsetGroupedRow("学期", trailing = {
                        SystemPicker(terms, terms.indexOf(term).coerceAtLeast(0), { term = terms[it] })
                    })
                    InsetGroupedRow("已同步 $count 次实验", subtitle = "普通教务刷新会合并此学期的实验缓存",
                        showDivider = false, onClick = { portal = true })
                }
                SystemPrimaryButton("登录并同步实验课表", { portal = true }, Modifier.fillMaxWidth())
            }
        }
    }
    if (portal) LabPortal(term, token, { portal = false }) { rows ->
        val target = term
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                AcademicSnapshotStore.from(context, user.sessionState).save(AcademicDataScope.forSchool(account, school),
                    LabSchedule.KIND, target, JSONObject().put("courses", ReminderJson.courses(rows)), token)
            }
            if (saved && user.sessionState.isCurrent(token)) {
                val snapshot = ScheduleRepository(context).snapshot(account, school.id, target)
                scheduler.updateSnapshot(account, target, snapshot.courses)
                ScheduleWidgetUpdater.update(context)
                GlassToaster.show("已同步 ${rows.size} 次实验")
            } else GlassToaster.show("账号已变化，未更新当前课表")
        }
    }
}
