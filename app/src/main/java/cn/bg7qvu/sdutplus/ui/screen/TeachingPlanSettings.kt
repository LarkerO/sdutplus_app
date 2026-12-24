package cn.bg7qvu.sdutplus.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cn.bg7qvu.sdutplus.academic.*
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.study.AcademicDataScope
import cn.bg7qvu.sdutplus.study.AcademicSnapshotStore
import cn.bg7qvu.sdutplus.study.learningTime
import cn.bg7qvu.sdutplus.ui.system.*
import kotlinx.coroutines.*

@Composable
internal fun TeachingPlanSettings(dismiss: () -> Unit) {
    val context = LocalContext.current
    val user = UserManager.getInstance()
    val state by user.sessionState.state.collectAsState()
    val token = state.token
    key(token) {
        val cache = remember { TeachingPlanCache.current(context, token) }
        val revision = cache?.revision?.collectAsState()?.value
        val running by TeachingPlanSync.refreshing.collectAsState()
        val data = remember(revision) { cache?.read() }
        val override = remember(revision) { cache?.overridePlan() }
        val scope = rememberCoroutineScope()
        var choose by remember { mutableStateOf(false) }
        var clear by remember { mutableStateOf(false) }
        var message by remember { mutableStateOf("") }
        val refreshing = token.accountStorageKey in running
        fun refresh() {
            message = ""
            scope.launch {
                val error = withContext(Dispatchers.IO) { TeachingPlanSync.refresh(context.applicationContext, token, true) }
                if (user.sessionState.isCurrent(token)) message = error ?: "已更新教学执行计划缓存"
            }
        }
        GlassSubpage(dismiss) { close ->
            GlassPageScaffold("教学执行计划缓存", onBack = close) { padding ->
                Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(PagePadding),
                    verticalArrangement = Arrangement.spacedBy(SectionSpacing)) {
                    InsetGroupedSection(header = "课表学分匹配来源") {
                        InsetGroupedRow(override?.title ?: "自动使用本专业计划", subtitle = if (override == null)
                            "以教务默认展示的年级、专业为准" else "已手动指定，后续同步继续使用此计划",
                            enabled = !refreshing && cache != null, onClick = { choose = true })
                        if (override != null) InsetGroupedRow("恢复自动匹配本专业", enabled = !refreshing,
                            onClick = { if (cache?.choose(token, null) == true) refresh() })
                        InsetGroupedRow(if (refreshing) "正在同步…" else "立即更新缓存", enabled = !refreshing && cache != null,
                            showDivider = false, onClick = ::refresh)
                    }
                    InsetGroupedSection(header = "本地缓存", footer = "登录教务成功后同步；已登录时补齐缺失缓存，并定期检查更新。仅查询计划，不修改学校数据。") {
                        InsetGroupedRow(data?.plan?.title ?: "尚未缓存", subtitle = data?.let {
                            "${it.courses?.size ?: 0} 门课程 · ${it.requirements?.size ?: 0} 个修读要求节点" +
                                if (it.coursesAt > 0) "\n更新于 ${learningTime(it.coursesAt)}" else ""
                        }, showDivider = false)
                    }
                    InsetGroupedSection {
                        InsetGroupedRow("清除教学执行计划缓存", subtitle = "清除当前账号的计划浏览与匹配缓存，保留手动指定的专业",
                            enabled = cache != null, showDivider = false, onClick = { clear = true })
                    }
                    if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (choose) TeachingPlanScreen(token.accountStorageKey, { choose = false }) { plan ->
            if (cache?.choose(token, plan) == true) refresh()
        }
        if (clear) SystemConfirmDialog("清除教学执行计划缓存？", "学分与学时匹配会暂时停止。手动指定的专业会保留，可立即重新查询，之后登录或自动检查时也会重新缓存。", {
            var cleared = false
            synchronized(user.sessionState) {
                cleared = cache?.clear(token) == true
                if (cleared) user.currentSchool?.let { school ->
                    AcademicSnapshotStore.from(context, user.sessionState).removeTeachingPlans(AcademicDataScope.forSchool(token.accountStorageKey, school), token)
                }
            }
            message = if (cleared) "教学执行计划缓存已清除" else "清除失败，请重试"; clear = false
        }, { clear = false })
    }
}
