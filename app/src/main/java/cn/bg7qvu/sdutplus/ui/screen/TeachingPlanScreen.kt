package cn.bg7qvu.sdutplus.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cn.bg7qvu.sdutplus.academic.*
import cn.bg7qvu.sdutplus.manager.SessionToken
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.study.AcademicDataScope
import cn.bg7qvu.sdutplus.study.AcademicSnapshotStore
import cn.bg7qvu.sdutplus.ui.system.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun TeachingPlanScreen(account: String, dismiss: () -> Unit, onChoose: ((TeachingPlan) -> Unit)? = null) {
    val sessions = UserManager.getInstance().sessionState
    val state by sessions.state.collectAsState()
    LaunchedEffect(state.token.accountStorageKey) { if (state.token.accountStorageKey != account) dismiss() }
    key(state.token) { TeachingPlanContent(state.token, dismiss, onChoose) }
}

@Composable
private fun TeachingPlanContent(token: SessionToken, dismiss: () -> Unit, onChoose: ((TeachingPlan) -> Unit)?) {
    val user = UserManager.getInstance()
    val sessions = user.sessionState
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember { AcademicSnapshotStore.from(context, sessions) }
    val dataScope = remember(token) { user.currentSchool?.let { AcademicDataScope.forSchool(token.accountStorageKey, it) } }
    val cache = remember(token) { TeachingPlanCache.current(context, token) }
    fun snapshot(kind: String, plan: String = ""): cn.bg7qvu.sdutplus.study.AcademicSnapshot? {
        val cached = cache?.read(plan)
        val rows = if (kind == "courses") cached?.courses?.map { it.json() } else if (kind == "requirements") cached?.requirements?.map { it.json() } else null
        if (rows != null) return cn.bg7qvu.sdutplus.study.AcademicSnapshot(JSONObject().put("items", JSONArray(rows)),
            if (kind == "courses") cached!!.coursesAt else cached!!.requirementsAt)
        return dataScope?.let { store.read(it, "teaching-$kind", plan) }
    }
    fun save(kind: String, plan: TeachingPlan, data: JSONObject, ticket: PlanCacheTicket?, automatic: Boolean = false) {
        if (ticket == null || cache?.accepts(ticket) != true) return
        when (kind) {
            "courses" -> cache.write(ticket, plan, courses = data.getJSONArray("items").let { a -> (0 until a.length()).map { TeachingPlanParser.course(a.getJSONObject(it)) } }, automatic = automatic)
            "requirements" -> cache.write(ticket, plan, requirements = data.getJSONArray("items").let { a -> (0 until a.length()).map { TeachingPlanParser.requirement(a.getJSONObject(it)) } })
            else -> dataScope?.let { store.save(it, "teaching-selected", "", data, token) { cache.accepts(ticket) } }
        }
    }
    var catalog by remember { mutableStateOf<PlanCatalog?>(null) }
    var filters by remember { mutableStateOf(PlanFilters()) }
    var majors by remember { mutableStateOf<List<PlanOption>>(emptyList()) }
    var plans by remember { mutableStateOf<PlanPage?>(null) }
    var selected by remember { mutableStateOf(if (onChoose != null) null else runCatching { snapshot("selected")?.data?.let(TeachingPlanParser::plan) }.getOrNull() ?: cache?.activePlan()) }
    var choosing by remember { mutableStateOf(selected == null) }
    var tab by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var courses by remember { mutableStateOf<List<PlanCourse>?>(null) }
    var requirements by remember { mutableStateOf<List<PlanRequirement>?>(null) }
    var refreshed by remember { mutableStateOf(false) }
    var syncedAt by remember { mutableLongStateOf(0L) }
    var revision by remember { mutableIntStateOf(0) }
    var pdf by remember { mutableStateOf<ByteArray?>(null) }
    var pdfLoading by remember { mutableStateOf(false) }
    var year by remember { mutableStateOf("") }
    var semester by remember { mutableStateOf("") }
    var keyword by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf<String?>(null) }
    val nodeCourses = remember { mutableStateMapOf<String, List<PlanCourse>>() }
    var nodeBusy by remember { mutableStateOf<String?>(null) }
    var nodeError by remember { mutableStateOf("") }
    fun current() = sessions.isCurrent(token) && sessions.token.accountStorageKey == token.accountStorageKey
    fun failure(e: Exception): String {
        if (e is AcademicException && e.status == AcademicStatus.SESSION_EXPIRED)
            cn.bg7qvu.sdutplus.network.CourseApiClient.getInstance().notifyCookieExpired(token)
        return if (e is AcademicException) e.message.orEmpty() else "加载失败，请检查网络后重试"
    }
    suspend fun <T> query(action: suspend (TeachingPlanReader) -> T): T = withContext(Dispatchers.IO) {
        action(TeachingPlanReader.current(token))
    }
    fun search(page: Int = 1) {
        if (busy) return
        busy = true; error = ""
        val requested = filters
        scope.launch {
            try {
                val result = query { it.plans(requested, page) }
                if (current()) plans = if (page == 1) result else result.copy(plans = (plans?.plans.orEmpty() + result.plans).distinctBy { it.id })
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (current()) error = failure(e) }
            finally { if (current()) busy = false }
        }
    }
    LaunchedEffect(token, choosing) {
        if (!choosing || catalog != null) return@LaunchedEffect
        busy = true
        try {
            val loaded = query { it.catalog() }
            if (current()) {
                catalog = loaded; filters = loaded.defaults; majors = loaded.majors
                if (selected == null) plans = query { it.plans(loaded.defaults) }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { if (current()) error = failure(e) }
        finally { if (current()) busy = false }
    }
    LaunchedEffect(selected?.id, tab, revision, choosing) {
        val plan = selected ?: return@LaunchedEffect
        if (choosing) return@LaunchedEffect
        val ticket = cache?.ticket(token)
        error = ""; refreshed = false
        val cached = snapshot(if (tab == 0) "courses" else "requirements", plan.id)
        syncedAt = cached?.syncedAt ?: 0L
        if (tab == 0) {
            courses = runCatching { cached?.data?.getJSONArray("items")?.let { rows ->
                (0 until rows.length()).map { TeachingPlanParser.course(rows.getJSONObject(it)) }
            } }.getOrNull()
        } else requirements = runCatching { cached?.data?.getJSONArray("items")?.let { rows ->
            (0 until rows.length()).map { TeachingPlanParser.requirement(rows.getJSONObject(it)) }
        } }.getOrNull()
        busy = true
        try {
            if (tab == 0) {
                // A successful manual query can fill the initial matching cache even when
                // the earlier automatic sync failed. Verify the school's default first;
                // browsing another major must never silently bind it to the timetable.
                val defaultId = if (cache?.activePlan() == null) query { reader ->
                    reader.plans(reader.catalog().defaults).plans.firstOrNull()?.id
                } else null
                val loaded = query { it.courses(plan.id) }
                if (current() && ticket != null && cache?.accepts(ticket) == true) { save("courses", plan, JSONObject().put("items", JSONArray(loaded.map { it.json() })), ticket, automatic = defaultId == plan.id); courses = loaded }
            } else {
                val loaded = query { it.requirements(plan.id) }
                if (current() && ticket != null && cache?.accepts(ticket) == true) { save("requirements", plan, JSONObject().put("items", JSONArray(loaded.map { it.json() })), ticket); requirements = loaded }
            }
            if (current()) { refreshed = true; syncedAt = System.currentTimeMillis() }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { if (current()) error = failure(e) }
        finally { if (current()) busy = false }
    }
    LaunchedEffect(expanded, selected?.id, choosing, tab) {
        nodeBusy = null; nodeError = ""
        val node = expanded ?: return@LaunchedEffect
        if (choosing || tab != 1 || node in nodeCourses) return@LaunchedEffect
        nodeBusy = node
        try {
            val loaded = query { it.nodeCourses(node) }
            if (current()) nodeCourses[node] = loaded
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { if (current()) nodeError = failure(e) }
        finally { if (current()) nodeBusy = null }
    }

    GlassSubpage(dismiss) { close ->
        GlassPageScaffold("教学执行计划", onBack = close, actions = {
            if (selected != null && !choosing) TextButton(enabled = !busy, onClick = { revision++ }) { Text("刷新") }
        }) { padding ->
            LazyColumn(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()),
                contentPadding = PaddingValues(start = PagePadding, end = PagePadding, top = 12.dp,
                    bottom = padding.calculateBottomPadding() + 28.dp), verticalArrangement = Arrangement.spacedBy(SectionSpacing)) {
                if (error.isNotEmpty()) item { Text(error, color = MaterialTheme.colorScheme.error) }
                if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                if (choosing) {
                    catalog?.let { cat -> item {
                        InsetGroupedSection(header = "选择专业计划") {
                            PlanPicker("年级", cat.years, filters.year, !busy) { filters = filters.copy(year = it); plans = null }
                            PlanPicker("学院", cat.colleges, filters.college, !busy) { college ->
                                filters = filters.copy(college = college, major = ""); majors = emptyList(); plans = null
                                busy = true; error = ""
                                scope.launch {
                                    try { val rows = query { it.majors(college) }; if (current()) majors = rows }
                                    catch (e: CancellationException) { throw e }
                                    catch (e: Exception) { if (current()) error = failure(e) }
                                    finally { if (current()) busy = false }
                                }
                            }
                            PlanPicker("专业", majors, filters.major, !busy) { filters = filters.copy(major = it); plans = null }
                            InsetGroupedRow("查询计划", enabled = !busy, showDivider = false, onClick = { search() })
                        }
                    } }
                    if (catalog == null && !busy) item { TextButton(onClick = dismiss) { Text("返回后重试") } }
                    plans?.let { page ->
                        item { Text("共 ${page.total} 个计划，请核对年级与专业", style = MaterialTheme.typography.bodySmall) }
                        items(page.plans, key = { "plan:${it.id}" }) { plan ->
                            InsetGroupedSection {
                                InsetGroupedRow(plan.title, subtitle = listOf(plan.campus,
                                    plan.credits.takeIf(String::isNotBlank)?.let { "最低 $it 学分" }.orEmpty(),
                                    plan.courseCount.takeIf(String::isNotBlank)?.let { "$it 门课程" }.orEmpty()).filter(String::isNotBlank).joinToString(" · "),
                                    enabled = !busy, showDivider = false, onClick = {
                                        if (onChoose != null) { onChoose(plan); dismiss() }
                                        else { selected = plan; save("selected", plan, plan.json(), cache?.ticket(token)); choosing = false }
                                        courses = null; requirements = null; nodeCourses.clear(); expanded = null; year = ""; semester = ""; keyword = ""
                                    })
                            }
                        }
                        if (page.page < page.totalPages) item { TextButton(enabled = !busy, onClick = { search(page.page + 1) }) { Text("加载更多计划") } }
                        if (page.total == 0) item { Text("没有匹配的计划，请调整筛选条件") }
                    }
                } else selected?.let { plan ->
                    item {
                        InsetGroupedSection {
                            InsetGroupedRow(plan.title, subtitle = "专业培养计划 · 不代表个人已修进度", enabled = !busy && !pdfLoading,
                                onClick = { choosing = true }, showDivider = false, trailing = { Text("切换") })
                        }
                    }
                    item {
                        LiquidSegmentedControl(listOf("课程列表", "修读要求"), tab, { if (!busy) tab = it },
                            Modifier.fillMaxWidth(), refractLabels = false, stableLabelRefraction = true)
                    }
                    item {
                        TextButton(enabled = !pdfLoading, onClick = {
                            pdfLoading = true; error = ""
                            scope.launch {
                                try { val bytes = query { it.pdf(plan.id) }; if (current()) pdf = bytes }
                                catch (e: CancellationException) { throw e }
                                catch (e: Exception) { if (current()) error = failure(e) }
                                finally { if (current()) pdfLoading = false }
                            }
                        }) { Text(if (pdfLoading) "正在加载 PDF…" else "预览执行计划 PDF") }
                        if (syncedAt > 0) Text((if (refreshed) "更新于 " else "上次成功加载：") +
                            cn.bg7qvu.sdutplus.study.learningTime(syncedAt), style = MaterialTheme.typography.bodySmall)
                    }
                    if (tab == 0) {
                        val rows = courses.orEmpty()
                        item {
                            InsetGroupedSection {
                                PlanPicker("修读学年", rows.map { it.year }.filter(String::isNotBlank).distinct().sorted().map { PlanOption(it, it) }, year, true) { year = it }
                                PlanPicker("修读学期", listOf(PlanOption("1", "第一学期"), PlanOption("2", "第二学期")), semester, true) { semester = it }
                            }
                            OutlinedTextField(keyword, { keyword = it }, label = { Text("搜索课程名称或课程号") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        }
                        val visible = rows.filter { (year.isBlank() || it.year == year) && (semester.isBlank() || it.semester == semester) &&
                            (keyword.isBlank() || it.name.contains(keyword, true) || it.code.contains(keyword, true)) }
                        item { Text("${visible.size} 门课程", style = MaterialTheme.typography.bodySmall) }
                        items(visible, key = { "course:${it.id}" }) { PlanCourseCard(it) }
                        if (!busy && visible.isEmpty()) item { Text(if (courses == null) "课程尚未加载，请重试" else "没有匹配的课程") }
                    } else {
                        val nodes = requirements.orEmpty()
                        items(nodes, key = { "node:${it.id}" }) { node ->
                            val parents = nodes.associateBy { it.id }
                            var depth = 0; var parent = parents[node.parent]
                            while (parent != null && depth < 6) { depth++; parent = parents[parent.parent] }
                            Column(Modifier.padding(start = (depth * 10).dp)) {
                                InsetGroupedSection {
                                    InsetGroupedRow(node.name, subtitle = listOf("最低要求 ${node.credits.ifBlank { "未注明" }} 学分", node.relation)
                                        .filter(String::isNotBlank).joinToString(" · "), showDivider = false,
                                        onClick = if (node.courseKind == "1") ({
                                            expanded = if (expanded == node.id) null else node.id
                                        }) else null,
                                        trailing = if (node.courseKind == "1") ({ Text(if (expanded == node.id) "收起" else "课程") }) else null)
                                }
                                if (expanded == node.id) {
                                    if (nodeBusy == node.id) LinearProgressIndicator(Modifier.fillMaxWidth())
                                    if (nodeError.isNotBlank()) Text(nodeError, color = MaterialTheme.colorScheme.error)
                                    nodeCourses[node.id]?.let { rows ->
                                        if (rows.isEmpty()) Text("此节点没有课程")
                                        rows.forEach { PlanCourseCard(it) }
                                    }
                                }
                            }
                        }
                        if (!busy && nodes.isEmpty()) item { Text("修读要求尚未加载，请重试") }
                    }
                }
            }
        }
    }
    pdf?.let { bytes -> TeachingPlanPdf(bytes, selected?.title.orEmpty()) { pdf = null } }
}

@Composable
private fun PlanPicker(title: String, options: List<PlanOption>, selected: String, enabled: Boolean, select: (String) -> Unit) {
    val values = listOf(PlanOption("", "全部")) + options
    InsetGroupedRow(title, trailing = {
        // The existing picker opens a scrollable choice sheet for long lists.
        SystemPicker(values.map { it.name }, values.indexOfFirst { it.id == selected }.coerceAtLeast(0),
            { if (enabled) select(values[it].id) }, Modifier.widthIn(max = 230.dp), enabled = enabled)
    }, enabled = enabled)
}

@Composable
private fun PlanCourseCard(course: PlanCourse) {
    InsetGroupedSection {
        InsetGroupedRow(course.name, subtitle = listOf(course.code, course.term, course.nature)
            .filter(String::isNotBlank).distinct().joinToString(" · "), showDivider = false,
            trailing = { Text("${course.credits.ifBlank { "—" }} 学分", color = MaterialTheme.colorScheme.primary) })
        val detail = listOf(course.category, course.module, course.college,
            course.hours.takeIf(String::isNotBlank)?.let { "$it 学时" }.orEmpty())
            .filter(String::isNotBlank).distinct().joinToString(" · ")
        if (detail.isNotBlank()) Text(detail, Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
