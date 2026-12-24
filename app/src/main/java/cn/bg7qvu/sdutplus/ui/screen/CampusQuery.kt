package cn.bg7qvu.sdutplus.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.study.*
import cn.bg7qvu.sdutplus.ui.system.*
import kotlinx.coroutines.*

internal class CampusQuery<T> {
    var result by mutableStateOf<T?>(null)
}

@Composable
internal fun <T> QueryAction(
    account: String, state: CampusQuery<T>, label: String, hint: String
) {
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current
    val kind = if (label == "校园跑") "campus-run" else "campus-dorm"
    val running by CampusSync.running.collectAsState()
    val revision by CampusSync.revision.collectAsState()
    val cached = remember(account, revision, state) { CampusSync.cached(context, kind, account) }
    val error = remember(account, revision) { CampusSync.status(context, account, kind) }
    LaunchedEffect(account, cached) {
        @Suppress("UNCHECKED_CAST")
        state.result = cached?.data?.let { data -> runCatching {
            (if (kind == "campus-run") CampusSync.runTotals(data) else CampusSync.dormRecords(data)) as T
        }.getOrNull() }
    }
    InsetGroupedRow(
        title = if (running) "查询中…" else "刷新$label",
        subtitle = error.takeIf { it.isNotBlank() } ?: cached?.let { "上次更新 " + learningTime(it.syncedAt) } ?: hint,
        enabled = !running, showDivider = false,
        onClick = { scope.launch { CampusSync.refresh(context.applicationContext, manual = true, only = kind) } }
    )
}

@Composable
internal fun CampusRunPanel(account: String, state: CampusQuery<RunTotals>) {
    val result = state.result
    fun grade(female: Boolean) = result?.score(female)?.let { "$it 分" } ?: "未达标"
    Column(verticalArrangement = Arrangement.spacedBy(SectionSpacing)) {
        InsetGroupedSection(header = "本学期") {
            InsetGroupedRow("有效总次数", trailing = { Text(result?.let { "${it.count} 次" } ?: "—") })
            InsetGroupedRow("有效公里数", trailing = { Text(result?.let { "${it.km.stripTrailingZeros().toPlainString()} km" } ?: "—") })
            QueryAction(account, state, "校园跑", "自动使用本机保存的统一认证信息查询")
        }
        InsetGroupedSection(header = "成绩认定", footer = "次数或公里数任一达标即可，按达到的最高档估算。") {
            if (result != null) {
                val score = if (grade(true) == grade(false)) grade(true) else "男 ${grade(false)} · 女 ${grade(true)}"
                InsetGroupedRow("预计成绩", trailing = { Text(score, color = MaterialTheme.colorScheme.primary) })
            }
            val rows = listOf(listOf("分数", "次数", "男 km", "女 km")) +
                runTiers.map { listOf(it.score, it.count, it.maleKm, it.femaleKm).map(Int::toString) }
            rows.forEachIndexed { index, row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    row.forEach { Text(it, Modifier.weight(1f), style = if (index == 0)
                        MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium) }
                }
            }
        }
    }
}

@Composable
internal fun DormRecordsPanel(account: String, state: CampusQuery<List<DormRecord>>) {
    Column(verticalArrangement = Arrangement.spacedBy(SectionSpacing)) {
        InsetGroupedSection(header = "查寝记录") {
            QueryAction(account, state, "查寝记录", "自动使用本机保存的统一认证信息查询")
        }
        state.result?.let { records ->
            if (records.isEmpty()) Text("暂无查寝记录")
            records.forEach { row ->
                InsetGroupedSection(header = row.date.ifBlank { "检查日期未提供" }) {
                    InsetGroupedRow(row.room.trim().ifBlank { "宿舍未提供" }, subtitle = row.level.takeIf { it.isNotBlank() },
                        trailing = { Text(row.score.ifBlank { "—" }) })
                    InsetGroupedRow("违规信息", subtitle = row.violation.ifBlank { "未提供" }, showDivider = false)
                }
            }
        }
    }
}

@Composable
internal fun CampusRefreshPreference() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val account = UserManager.getInstance().currentAccountStorageKey
    val scope = rememberCoroutineScope()
    var automatic by remember(account) { mutableStateOf(CampusSync.automatic(context, account)) }
    InsetGroupedRow("校园服务自动刷新", subtitle = "校园跑、查寝：进入 App 时检查，后台约每小时更新；可随时手动刷新",
        trailing = { LiquidSwitch(checked = automatic, onCheckedChange = {
            automatic = it
            CampusSync.setAutomatic(context, account, it)
            if (it) scope.launch { CampusSync.refresh(context.applicationContext) }
        }) })
}
