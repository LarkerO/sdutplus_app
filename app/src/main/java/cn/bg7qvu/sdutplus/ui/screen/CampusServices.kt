package cn.bg7qvu.sdutplus.ui.screen

import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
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

private const val SPORTS = "https://tcenter.sdut.edu.cn"
private const val HTTP_SPORTS = "http://tcenter.sdut.edu.cn"
private const val SEATS = "https://office.chaoxing.com/front/third/apps/seatengine/index?fidEnc=662514d9982309a8&mappId=18426542" +
    "&appId=bf2f47cca8e048fbb244678786f6b15b&appKey=78iK663Lvh1zApik&seatId=3126"

internal class SportsState {
    var report by mutableStateOf<JSONObject?>(null)
}
internal val LocalSports = compositionLocalOf { SportsState() }

@Composable
internal fun SportsSummary(running: Boolean) {
    val report = LocalSports.current.report ?: return
    SystemCard(Modifier.fillMaxWidth()) {
        Text(if (running) "课外锻炼" else "体测成绩 · 不计入绩点", style = MaterialTheme.typography.titleMedium)
        Text(report.getString(if (running) "runs" else "scores"), style = MaterialTheme.typography.bodyMedium)
        Text(report.getString("time"), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun CampusServices(account: String) {
    var portal by remember { mutableStateOf<String?>(null) }
    var warn by remember { mutableStateOf(false) }
    var clear by remember { mutableStateOf(false) }
    val sports = LocalSports.current
    val context = LocalContext.current
    GlassPageScaffold("功能", subtitle = "校园服务") { padding ->
        LazyColumn(Modifier.fillMaxSize().wrapContentWidth().widthIn(max = 680.dp),
            contentPadding = PaddingValues(start = PagePadding, end = PagePadding,
                top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 32.dp),
            verticalArrangement = Arrangement.spacedBy(SectionSpacing)) {
            item {
                InsetGroupedSection(header = "图书馆") {
                    InsetGroupedRow("座位预约", subtitle = "使用学习通登录，在官网预约、查看记录或取消预约",
                        showDivider = false, onClick = { portal = SEATS })
                }
                Text("没有权限？请在学习通检查绑定单位是否包含「山东理工大学图书馆」，绑定后重新登录。",
                    Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
            }
            item {
                InsetGroupedSection(header = "智慧体育") {
                    InsetGroupedRow("体测预约与改约", subtitle = "登录官网后点击同步，读取预约、成绩和跑步进度",
                        onClick = { portal = SPORTS })
                    InsetGroupedRow("HTTPS 无法连接？", subtitle = "学校公布的 HTTP 入口 · 连接未加密",
                        onClick = { warn = true })
                    InsetGroupedRow("清除体育登录与数据", showDivider = false, onClick = { clear = true })
                }
            }
            sports.report?.let { data ->
                item { SystemCard(Modifier.fillMaxWidth()) {
                    Text("体测预约", style = MaterialTheme.typography.titleMedium)
                    Text(data.getString("booking"))
                    Text(data.getString("time"), style = MaterialTheme.typography.bodySmall)
                } }
                item { SportsSummary(false) }
                item { SportsSummary(true) }
            }
        }
    }
    if (clear) SystemConfirmDialog("清除智慧体育数据？", "移除本机当前账号的体育登录环境与同步结果，官网预约不受影响。",
        onConfirm = {
            LearningProfiles.clearSports(context, account)
            sports.report = null
            clear = false
        }, onDismiss = { clear = false })
    if (warn) SystemConfirmDialog("打开未加密的智慧体育官网？",
        "账号、密码、登录状态和体育数据可能被截获或篡改。请优先使用 HTTPS。继续将使用独立临时窗口，关闭后不再复用登录状态。",
        onConfirm = { warn = false; portal = HTTP_SPORTS }, onDismiss = { warn = false }, confirmText = "继续访问")
    portal?.let { ServicePortal(account, it) { portal = null } }
}

internal fun sportsUrl(raw: String, origin: String = SPORTS) = raw.toHttpUrlOrNull()?.let {
    it.port == (if (it.isHttps) 443 else 80) && "${it.scheme}://${it.host}" == origin && it.username.isEmpty() && it.password.isEmpty()
} == true

@Composable
private fun ServicePortal(account: String, site: String, dismiss: () -> Unit) {
    val pe = site != SEATS
    val temporary = site == HTTP_SPORTS
    fun allowed(url: String) = if (pe) sportsUrl(url, site) else LearningSite.CX.accepts(url, true)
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
    var hint by remember { mutableStateOf(if (pe) "请确认登录本人账号，再同步到成绩和待办。本次会话内显示。" else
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
                            else if (pe) LearningProfiles.sports(ctx, account)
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
                                if (req.isForMainFrame) hint = if (site == SPORTS)
                                    "无法连接 HTTPS 官网，请检查校园网或返回查看其他入口。"
                                else "官网加载失败，请检查网络后点击首页重试。"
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
                                listOf("booking", "scores", "runs", "time").all { data.opt(it) is String } -> {
                                    state.report = data
                                    data.getString("booking") + "\n返回功能页查看全部同步结果。"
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
