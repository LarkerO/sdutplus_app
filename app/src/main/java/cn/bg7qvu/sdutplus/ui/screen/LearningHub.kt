package cn.bg7qvu.sdutplus.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Assignment
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cn.bg7qvu.sdutplus.manager.SessionToken
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.study.*
import cn.bg7qvu.sdutplus.ui.system.*
import kotlinx.coroutines.*

@Composable
internal fun LearningEntry(tasksOnly: Boolean = false) {
    val user = UserManager.getInstance()
    val session by user.sessionState.state.collectAsState()
    val school = user.currentSchool ?: return
    val account = session.token.accountStorageKey
    if (account.isBlank() || account != user.currentAccountStorageKey) return
    key(session.token) {
        val context = LocalContext.current
        val owner = remember { AcademicDataScope.forSchool(account, school) }
        val scope = rememberCoroutineScope()
        var data by remember { mutableStateOf<Map<LearningSite, LearningData>>(emptyMap()) }
        var busy by remember { mutableStateOf(true) }
        var open by remember { mutableStateOf(false) }
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        val revision by LearningStore.revision.collectAsState()
        LaunchedEffect(revision) {
            data = withContext(Dispatchers.IO) { LearningStore.load(context, owner) }
            busy = false
        }
        LaunchedEffect(Unit) {
            while (true) { now = System.currentTimeMillis(); delay(30000) }
        }
        val save: (LearningSite, ((LearningData) -> LearningData)?) -> Unit = { site, change ->
            if (!busy && user.sessionState.isCurrent(session.token)) {
                busy = true
                scope.launch {
                    try {
                        val updated = withContext(Dispatchers.IO) {
                            LearningStore.update(context, owner, session.token, site, change)
                        }
                        if (updated != null && user.sessionState.isCurrent(session.token)) {
                            data = data + (site to updated)
                            GlassToaster.show(if (change == null) "已解除本地关联" else "已更新学习待办")
                        } else GlassToaster.show("未能保存，请检查当前账号")
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { GlassToaster.show("保存失败，请检查数据量和存储空间") }
                    finally { busy = false }
                }
            }
        }
        if (tasksOnly) {
            if (data.isNotEmpty()) LearningHub(session.token, data, now, busy, null, save)
        } else {
            InsetGroupedRow("课程与平台", subtitle = "管理学习平台、课程与提醒",
                icon = Icons.AutoMirrored.Outlined.Assignment, enabled = !busy, showDivider = false,
                onClick = { open = true })
            if (open) GlassSubpage(onDismiss = { open = false }) { close ->
                LearningHub(session.token, data, now, busy, close, save)
            }
        }
    }
}

@Composable
private fun LearningHub(token: SessionToken, data: Map<LearningSite, LearningData>, now: Long,
    busy: Boolean, close: (() -> Unit)?, save: (LearningSite, ((LearningData) -> LearningData)?) -> Unit) {
    val account = token.accountStorageKey
    var tab by remember { mutableIntStateOf(if (close == null) 0 else 1) }
    var filter by rememberSaveable(account) { mutableIntStateOf(0) }
    val context = LocalContext.current
    val prefs = remember(account) { context.getSharedPreferences("learning_actions", 0) }
    val prefix = AcademicDataScope.accountPrefix(account)
    var grouped by remember { mutableStateOf(prefs.getBoolean(prefix + "grouped", false)) }
    var history by remember { mutableStateOf(prefs.getBoolean(prefix + "history", false)) }
    DisposableEffect(prefs, prefix) {
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { source, key ->
            if (key == prefix + "grouped") grouped = source.getBoolean(key, false)
            if (key == prefix + "history") history = source.getBoolean(key, false)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    var portal by remember { mutableStateOf<Pair<LearningSite, String>?>(null) }
    var companionLogin by remember { mutableStateOf(false) }
    var unlink by remember { mutableStateOf<LearningSite?>(null) }
    var expired by remember { mutableStateOf(setOf<LearningSite>()) }
    val sites = LearningSite.entries
    val revision by LearningStore.revision.collectAsState()
    val energyRevision by EnergyStore.revision.collectAsState()
    val energy = remember(energyRevision, account) { EnergyStore.read(context, account) }
    val showEnergy = tab == 0 && filter == 1
    val alerts = if (tab == 0 && filter == 0) energy.alerts else emptyList()
    if (tab == 0 && energy.automatic) LaunchedEffect(token) {
        while (true) {
            EnergyStore.refresh(context, token, false)
            delay(3600000L)
        }
    }
    val selected = when {
        filter == 0 -> sites
        showEnergy -> emptyList()
        else -> listOf(sites[filter - if (tab == 0) 2 else 1])
    }
    val tasks = selected.flatMap { site -> data.getValue(site).visible().map { site to it } }
        .sortedBy { it.second.due ?: Long.MAX_VALUE }
    val count = alerts.size + tasks.count { it.second.status(now) == WorkState.OPEN }
    GlassPageScaffold(if (close == null) "待办" else "课程与平台", subtitle = if (showEnergy) "已添加 ${energy.meters.size} 间宿舍" else if (close == null) "待完成 $count 项" else null, onBack = close) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())
            .wrapContentWidth().widthIn(max = 680.dp)) {
            if (tab == 0) {
                Box(Modifier.fillMaxWidth().padding(horizontal = PagePadding, vertical = 8.dp)) {
                    SystemCompactSegmentedControl(listOf("全部", "能源") + sites.map { it.label }, filter, { filter = it })
                }
            }
            key(tab, filter) {
                LazyColumn(Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = PagePadding, end = PagePadding,
                        top = 8.dp, bottom = padding.calculateBottomPadding() + 32.dp),
                    verticalArrangement = Arrangement.spacedBy(SectionSpacing)) {
                    if (close != null) item {
                        SystemSegmentedControl(listOf("课程", "平台"), tab - 1, { tab = it + 1 })
                    }
                    if (close != null) {
                        item { InsetGroupedSection(header = "待办显示") {
                            InsetGroupedRow("按课程分组", trailing = { LiquidSwitch(checked = grouped, onCheckedChange = { prefs.edit().putBoolean(prefix + "grouped", it).apply() }) })
                            InsetGroupedRow("显示已完成和已截止", showDivider = false,
                                trailing = { LiquidSwitch(checked = history, onCheckedChange = { prefs.edit().putBoolean(prefix + "history", it).apply() }) })
                        } }
                    }
                    if (tab == 1) item {
                        val labels = sites.map { it.label }
                        SystemSegmentedControl(listOf("全部") + labels, filter, { filter = it })
                    }
                    if (showEnergy) {
                        item { EnergyPanel(token, energy) }
                    } else if (tab == 2) {
                        item { LearningPreferences(account, data, now) }
                        item { SystemCard { Text("学习通和智慧树使用网页登录，课程伴侣使用独立账号登录。平台数据按当前教务账号保存，切换平台身份前请先解绑。", style = MaterialTheme.typography.bodyMedium) } }
                        for (site in sites) item {
                            val source = data.getValue(site)
                            val status = remember(revision, account, site) { LearningSync.status(context, account, site) }
                            val last = if (source.synced > 0) listOf("上次更新 " + learningTime(source.synced), status)
                                .filter { it.isNotBlank() }.joinToString(" · ") else "尚未导入"
                            InsetGroupedSection(header = site.label, footer = last) {
                                InsetGroupedRow(if (site in expired) "重新登录" else "登录与同步",
                                    subtitle = (if (site == LearningSite.ETC) "课程伴侣账号登录" else "在官方页面读取") + " · 待完成 ${source.pending(now)} 项", enabled = !busy,
                                    onClick = {
                                        if (site == LearningSite.ETC) companionLogin = true else portal = site to site.entry
                                    })
                                if (site == LearningSite.ETC) InsetGroupedRow("打开网页版", enabled = !busy,
                                    onClick = { portal = site to site.entry })
                                InsetGroupedRow("解除关联", subtitle = "清除本地登录环境、课程与待办",
                                    enabled = !busy, showDivider = false, onClick = { unlink = site })
                            }
                        }
                    } else if (tab == 1) {
                        for (site in selected) {
                            val source = data.getValue(site)
                            val courses = source.rows.groupBy { it.group }
                            for ((id, rows) in courses) item {
                                val course = rows.firstOrNull { it.state == WorkState.COURSE }
                                val hidden = id in source.hidden
                                val name = rows.first().course.ifBlank { "未分类" }
                                InsetGroupedSection(header = site.label) {
                                    val details = listOfNotNull(course?.kind, course?.progress?.takeIf { it.isNotBlank() },
                                        course?.due?.let { "结束 " + learningTime(it) },
                                        "待完成 ${rows.count { it.status(now) == WorkState.OPEN }} 项")
                                    InsetGroupedRow(name, subtitle = details.joinToString(" · "),
                                        onClick = { portal = site to (course?.url ?: site.entry) })
                                    InsetGroupedRow(if (hidden) "恢复待办" else "隐藏这门课的待办", showDivider = false,
                                        enabled = !busy, onClick = { save(site) { old -> old.copy(hidden =
                                            if (hidden) old.hidden - id else old.hidden + id) } })
                                }
                            }
                        }
                    } else {
                        if (alerts.isNotEmpty()) item {
                            InsetGroupedSection(header = "低电量（${alerts.size}）") {
                                alerts.forEachIndexed { index, meter ->
                                    InsetGroupedRow("${meter.title} · 剩余 ${meter.kwh} 度", subtitle = meter.summary(),
                                        titleColor = MaterialTheme.colorScheme.error, showDivider = index != alerts.lastIndex,
                                        onClick = { filter = 1 })
                                }
                            }
                        }
                        for (state in listOf(WorkState.OPEN, WorkState.UNKNOWN, WorkState.DONE, WorkState.CLOSED)) {
                            if (!history && state in listOf(WorkState.DONE, WorkState.CLOSED)) continue
                            val matching = tasks.filter { it.second.status(now) == state }
                            val groups = matching.groupBy { (site, row) -> if (grouped) site.name + ":" + row.group else "" }
                            for (group in groups.values) item {
                                val first = group.first()
                                val title = if (grouped) "${first.first.label} · ${first.second.course.ifBlank { "未分类" }} · " else ""
                                InsetGroupedSection(header = title + state.label + "（${group.size}）") {
                                    group.forEachIndexed { i, (site, row) ->
                                        val due = row.due?.let { "截止 " + learningTime(it) } ?: "未提供截止时间"
                                        val source = if (grouped) "" else "${site.label} · ${row.course.ifBlank { "未分类" }} · "
                                        InsetGroupedRow(row.title, subtitle = "$source${row.kind} · $due",
                                            showDivider = i != group.lastIndex, onClick = { portal = site to row.url })
                                    }
                                }
                            }
                        }
                    }
                    if (tab == 0 && !showEnergy && alerts.isEmpty() && tasks.none { history || it.statusForHub(now) } ||
                        tab == 1 && selected.all { data.getValue(it).rows.isEmpty() }) item {
                        InsetGroupedSection { InsetGroupedRow("暂无可显示的记录", subtitle = "前往设置 → 课程与平台 → 平台登录或更新数据",
                            showDivider = false, onClick = if (close == null) null else ({ tab = 2 })) }
                    }
                }
            }
        }
    }
    if (companionLogin) CompanionLogin(account, { companionLogin = false }) { rows ->
        expired = expired - LearningSite.ETC
        save(LearningSite.ETC) { old ->
            LearningFeeds.reconcile(LearningSite.ETC, old, rows, System.currentTimeMillis())
        }
    }
    unlink?.let { site ->
        SystemConfirmDialog("解除${site.label}关联", "将清除当前教务账号下该平台的登录环境、课程和待办，官方账号和其他平台不受影响。",
            onConfirm = { unlink = null; expired = expired - site; save(site, null) },
            onDismiss = { unlink = null }, confirmText = "解除关联")
    }
    portal?.let { (site, url) ->
        LearningPortal(account, site, url, { portal = null }, { expired = expired + site }) { rows, replace ->
            expired = expired - site
            save(site) { old ->
                val base = if (replace) old.copy(rows = emptyList()) else old
                base.merge(rows, System.currentTimeMillis())
            }
        }
    }
}

private fun Pair<LearningSite, LearningItem>.statusForHub(now: Long) =
    second.status(now) in listOf(WorkState.OPEN, WorkState.UNKNOWN)
