package cn.bg7qvu.sdutplus.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.bg7qvu.sdutplus.manager.CasCredential
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.study.*
import cn.bg7qvu.sdutplus.ui.system.*
import kotlinx.coroutines.*

internal class CampusQuery<T> {
    var result by mutableStateOf<T?>(null)
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
}

@Composable
internal fun <T> QueryAction(
    account: String, state: CampusQuery<T>, label: String, hint: String,
    query: suspend (CasCredential, String, () -> Boolean) -> T
) {
    val scope = rememberCoroutineScope()
    val user = UserManager.getInstance()
    val sessions = user.sessionState
    val token = remember(state) { sessions.token }
    fun current() = token.accountStorageKey == account && sessions.isCurrent(token)
    InsetGroupedRow(
        title = if (state.busy) "查询中…" else if (state.result == null) "查询$label" else "刷新$label",
        subtitle = state.error ?: hint, enabled = !state.busy, showDivider = false,
        onClick = {
            if (!state.busy && current()) scope.launch {
                state.busy = true
                state.error = null
                try {
                    val student = user.studentId.orEmpty()
                    val credential = withContext(Dispatchers.IO) { user.currentCasCredential() }
                    if (credential == null || student.isBlank()) {
                        state.error = "请先使用统一认证账号密码重新登录沙梨+"
                    } else {
                        val result = withContext(Dispatchers.IO) { query(credential, student, ::current) }
                        if (current()) state.result = result
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (current()) state.error = "查询失败，请检查网络和统一认证登录状态后重试" +
                        if (state.result != null) "。仍显示上次结果" else ""
                } finally {
                    state.busy = false
                }
            }
        }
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
            QueryAction(account, state, "校园跑", "点击后使用本机保存的统一认证账密登录学校校园跑系统") { credential, student, current ->
                CampusRun().query(credential, student, current)
            }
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
            QueryAction(account, state, "查寝记录", "使用本机保存的统一认证账密查询学工系统") { credential, student, current ->
                DormRecords().query(credential, student, current)
            }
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
