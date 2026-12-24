package cn.bg7qvu.sdutplus.ui.screen

import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import cn.bg7qvu.sdutplus.study.*
import cn.bg7qvu.sdutplus.ui.system.*
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

private const val HTTP_SPORTS = "http://tcenter.sdut.edu.cn"
private const val SEATS = "https://office.chaoxing.com/front/third/apps/seatengine/index?fidEnc=662514d9982309a8&mappId=18426542" +
    "&appId=bf2f47cca8e048fbb244678786f6b15b&appKey=78iK663Lvh1zApik&seatId=3126"

internal class SportsState {
    val running = CampusQuery<RunTotals>()
    val dorm = CampusQuery<List<DormRecord>>()
    var report by mutableStateOf<JSONObject?>(null)
}
internal val LocalSports = compositionLocalOf { SportsState() }

@Composable
internal fun SportsSummary() {
    val report = LocalSports.current.report ?: return
    SportsSection("体测成绩", report, "scores")
}

@Composable
private fun SportsSection(title: String, report: JSONObject, key: String) {
    val rows = report.getJSONArray(key)
    InsetGroupedSection(header = title, footer = report.getString("time")) {
        repeat(rows.length()) { index ->
            val row = rows.getJSONObject(index)
            val value = row.optString("value")
            InsetGroupedRow(row.getString("title"), subtitle = row.optString("subtitle").takeIf { it.isNotBlank() },
                showDivider = index < rows.length() - 1,
                trailing = if (value.isBlank()) null else ({
                    Text(value, Modifier.widthIn(max = 132.dp), style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary)
                }))
        }
    }
}

@Composable
internal fun CampusServices(account: String) {
    var portal by remember { mutableStateOf<String?>(null) }
    var clear by remember { mutableStateOf(false) }
    var teachingPlan by remember(account) { mutableStateOf(false) }
    val sports = LocalSports.current
    val context = LocalContext.current
    val tabs = listOf("体测", "校园跑", "宿舍", "其他")
    var selected by rememberSaveable(account) { mutableIntStateOf(0) }
    val lists = tabs.map { rememberLazyListState() }
    GlassPageScaffold("功能", subtitle = "校园服务") { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())
            .wrapContentWidth().widthIn(max = 680.dp).padding(horizontal = PagePadding)) {
            LiquidSegmentedControl(tabs, selected, { selected = it }, Modifier.fillMaxWidth(),
                refractLabels = false, stableLabelRefraction = true)
            LazyColumn(Modifier.fillMaxSize(), state = lists[selected],
                contentPadding = PaddingValues(top = SectionSpacing, bottom = padding.calculateBottomPadding() + 32.dp),
                verticalArrangement = Arrangement.spacedBy(SectionSpacing)) {
                when (selected) {
                    0 -> {
                        if (sports.report != null) {
                            item { LocalSports.current.report?.let { SportsSection("体测预约", it, "booking") } }
                            item { SportsSummary() }
                        }
                        item {
                            InsetGroupedSection(header = "智慧体育") {
                                InsetGroupedRow("体测预约与改约", subtitle = "HTTP 未加密 · 登录官网后点击同步",
                                    onClick = { portal = HTTP_SPORTS })
                                InsetGroupedRow("清除体育登录与数据", showDivider = false, onClick = { clear = true })
                            }
                        }
                    }
                    1 -> item { CampusRunPanel(account, sports.running) }
                    2 -> item { DormRecordsPanel(account, sports.dorm) }
                    3 -> item {
                        InsetGroupedSection(header = "教务") {
                            InsetGroupedRow("教学执行计划查看", subtitle = "课程列表、修读要求与计划 PDF · 复用教务登录",
                                showDivider = false, onClick = { teachingPlan = true })
                        }
                        Spacer(Modifier.height(SectionSpacing))
                        InsetGroupedSection(header = "图书馆") {
                            InsetGroupedRow("座位预约", subtitle = "使用学习通登录，在官网预约、查看记录或取消预约",
                                showDivider = false, onClick = { portal = SEATS })
                        }
                        Text("没有权限？请在学习通检查绑定单位是否包含「山东理工大学图书馆」，绑定后重新登录。",
                            Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
    if (clear) SystemConfirmDialog("清除智慧体育数据？", "移除本机当前账号的体育登录环境与同步结果，官网预约不受影响。",
        onConfirm = {
            LearningProfiles.clearSports(context, account)
            sports.report = null
            clear = false
        }, onDismiss = { clear = false })
    portal?.let { ServicePortal(account, it) { portal = null } }
    if (teachingPlan) TeachingPlanScreen(account, dismiss = { teachingPlan = false })
}

internal fun sportsUrl(raw: String) = raw.toHttpUrlOrNull()?.let {
    !it.isHttps && it.port == 80 && it.host == "tcenter.sdut.edu.cn" && it.username.isEmpty() && it.password.isEmpty()
} == true

@Composable
private fun ServicePortal(account: String, site: String, dismiss: () -> Unit) {
    val pe = site != SEATS
    val temporary = site == HTTP_SPORTS
    fun allowed(url: String) = if (pe) sportsUrl(url) else LearningSite.CX.accepts(url, true)
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) ||
        (pe && !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))) {
        SystemConfirmDialog("请更新系统 WebView", "当前版本无法隔离平台登录环境。", dismiss, dismiss, showCancel = false)
        return
    }
    val context = LocalContext.current
    val state = LocalSports.current
    val entry = if (pe) "$site/#/" else SEATS
    var view by remember { mutableStateOf<WebView?>(null) }
    var pending by remember { mutableStateOf<String?>(null) }
    var hint by remember { mutableStateOf(if (pe) "请确认登录本人账号，再同步预约和成绩。本次会话内显示。" else
        "请用学习通登录，在「我的预约」中查看记录或取消。登录后可点首页返回。") }
    LaunchedEffect(pending) {
        if (pending != null) {
            delay(45000)
            pending = null
            hint = "同步超时，请检查校园网后重试。"
        }
    }
    GlassSubpage(onDismiss = dismiss) { close ->
        GlassPageScaffold(if (temporary) "体育 · 未加密" else if (pe) "智慧体育" else "座位预约", onBack = close, actions = {
            TextButton(onClick = { view?.loadUrl(entry) }) { Text("首页") }
            TextButton(onClick = { view?.let { if (it.canGoBack()) it.goBack() else it.reload() } }) { Text("上页") }
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                SystemCard(Modifier.fillMaxWidth().padding(horizontal = PagePadding, vertical = 8.dp)) {
                    Text(hint, style = MaterialTheme.typography.bodySmall)
                    if (pe) TextButton(enabled = pending == null, onClick = {
                        val browser = view ?: return@TextButton
                        if (!allowed(browser.url.orEmpty())) {
                            hint = "请先登录智慧体育。"
                            return@TextButton
                        }
                        val id = java.util.UUID.randomUUID().toString()
                        pending = id
                        hint = "正在同步…"
                        val script = context.assets.open("sports.js").bufferedReader().use { it.readText() }
                        browser.evaluateJavascript("($script)('$id')", null)
                    }) { Text("同步") }
                }
                AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { ctx ->
                    WebView(ctx).apply {
                        view = this
                        LearningProfiles.clean(ctx)
                        WebViewCompat.setProfile(this, if (temporary) LearningProfiles.temporary(ctx)
                            else LearningProfiles.get(ctx, account, LearningSite.CX))
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            allowFileAccess = false
                            allowContentAccess = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(v: WebView, req: WebResourceRequest): Boolean {
                                val url = req.url.toString()
                                if (!req.isForMainFrame || allowed(url)) return false
                                hint = "仅可在当前平台内浏览。"
                                return true
                            }
                            override fun onReceivedError(v: WebView, req: WebResourceRequest, error: WebResourceError) {
                                if (req.isForMainFrame) hint = "官网加载失败，请检查网络后点击首页重试。"
                            }
                        }
                        if (pe) WebViewCompat.addWebMessageListener(this, "sdutSports", setOf(site)) { sender, msg, origin, main, _ ->
                            if (!main || sender !== view || !allowed(origin.toString()) || !allowed(sender.url.orEmpty()) ||
                                pending == null) return@addWebMessageListener
                            val data = runCatching { JSONObject(requireNotNull(msg.data).also { require(it.length < 128000) }) }
                                .getOrNull() ?: return@addWebMessageListener
                            if (data.optString("id") != pending) return@addWebMessageListener
                            pending = null
                            hint = when {
                                data.optBoolean("login") -> {
                                    state.report = null
                                    "未登录或登录过期，请重新登录。"
                                }
                                data.opt("time") is String && listOf("booking", "scores").all { key ->
                                    val rows = data.optJSONArray(key)
                                    rows != null && rows.length() in 1..100 &&
                                        (0 until rows.length()).all { rows.optJSONObject(it)?.opt("title") is String }
                                } -> {
                                    state.report = data
                                    "已完成查询，返回功能页查看预约和成绩。"
                                }
                                else -> "同步失败，请检查网络后重试。"
                            }
                        }
                        loadUrl(entry)
                    }
                }, onRelease = { view = null; it.stopLoading(); it.destroy(); if (temporary) LearningProfiles.clean(context) })
            }
        }
    }
}
