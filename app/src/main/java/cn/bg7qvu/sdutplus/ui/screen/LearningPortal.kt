package cn.bg7qvu.sdutplus.ui.screen

import android.annotation.SuppressLint
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import cn.bg7qvu.sdutplus.study.*
import cn.bg7qvu.sdutplus.ui.system.*
import cn.bg7qvu.sdutplus.webview.X5ProfileCookies
import cn.bg7qvu.sdutplus.webview.injectGuardedScript
import cn.bg7qvu.sdutplus.webview.installX5MessageBridge
import com.tencent.smtt.export.external.interfaces.WebResourceError
import com.tencent.smtt.export.external.interfaces.WebResourceRequest
import com.tencent.smtt.export.external.interfaces.WebResourceResponse
import com.tencent.smtt.sdk.CookieManager
import com.tencent.smtt.sdk.WebView
import com.tencent.smtt.sdk.WebViewClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun LearningPortal(
    account: String, site: LearningSite, url: String, onDismiss: () -> Unit,
    onExpired: () -> Unit, importRows: (List<LearningItem>, Boolean) -> Unit
) {
    val context = LocalContext.current
    val script = remember(site) {
        "window.sdutLearningSite='${site.name}';" +
            context.assets.open("learning.js").bufferedReader().use { it.readText() }
    }
    val trackedOrigins = remember(site) {
        site.domains.map { "https://$it" } + site.entry
    }
    val profileName = remember(account, site) { LearningProfiles.get(context, account, site) }
    var view by remember { mutableStateOf<WebView?>(null) }
    var draft by remember { mutableStateOf(LearningData()) }
    var hint by remember { mutableStateOf("请登录本人账号，逐个打开课程和任务列表。仅导入已读取的内容。") }
    var confirm by remember { mutableStateOf(false) }
    var replace by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(false) }
    GlassSubpage(onDismiss = onDismiss) { close ->
        GlassPageScaffold(title = site.label, onBack = close, actions = {
            TextButton(onClick = { view?.let { if (it.canGoBack()) it.goBack() else it.loadUrl(site.entry) } }) { Text("上页") }
            TextButton(onClick = { view?.reload() }) { Text("刷新") }
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                SystemCard(Modifier.fillMaxWidth().padding(horizontal = PagePadding, vertical = 8.dp)) {
                    Text(hint, style = MaterialTheme.typography.bodySmall)
                    if (site == LearningSite.CX) TextButton(enabled = !scanning, onClick = {
                        val browser = view ?: return@TextButton
                        X5ProfileCookies.snapshot(context, profileName, trackedOrigins + listOfNotNull(browser.url))
                        scanning = true
                        hint = "正在读取课程列表…"
                        scope.launch {
                            try {
                                val rows = ChaoxingReader.read({ targetUrl ->
                                    if (view === browser) X5ProfileCookies.getCookie(context, profileName, targetUrl) else null
                                }) { hint = it }
                                draft = draft.merge(rows, 0, collecting = true)
                                hint = "已读取课程与作业。请打开考试列表，点击读取本页。"
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { hint = "未读全课程或作业，请核对登录状态，或逐门打开列表读取。原数据已保留。" }
                            finally { scanning = false }
                        }
                    }) { Text("读取全部课程和作业") }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = {
                            hint = "正在读取当前页。若数量未变，请打开具体的作业、考试或待办列表。"
                            view?.let { browser ->
                                if (site.accepts(browser.url.orEmpty())) {
                                    browser.injectGuardedScript("__sdutLearningInstalled", script)
                                    browser.evaluateJavascript("window.sdutReadTasks && window.sdutReadTasks()", null)
                                }
                            }
                        }) { Text("读取本页") }
                        TextButton(enabled = !scanning && draft.rows.isNotEmpty(), onClick = { confirm = true; replace = false }) {
                            Text("合并 ${draft.rows.size} 项")
                        }
                        TextButton(enabled = !scanning && draft.rows.any { it.state != WorkState.COURSE }, onClick = { confirm = true; replace = true }) { Text("替换") }
                    }
                }
                AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { ctx ->
                    WebView(ctx).apply {
                        val webView = this
                        view = this
                        LearningProfiles.clean(ctx)
                        X5ProfileCookies.activate(ctx, profileName, trackedOrigins)
                        CookieManager.getInstance().apply {
                            setAcceptCookie(true)
                            setAcceptThirdPartyCookies(webView, true)
                        }
                        settings.apply {
                            cn.bg7qvu.sdutplus.manager.AppThemeCoordinator.preserveWebContentColors(this)
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            allowFileAccess = false
                            allowContentAccess = false
                            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        }
                        installX5MessageBridge("sdutLearning") { rawData ->
                            if (view !== this@apply || confirm || !site.accepts(url.orEmpty())) return@installX5MessageBridge
                            try {
                                require(rawData.length <= 512000)
                                val list = LearningData.parse(site, JSONObject(rawData).getJSONArray("rows"))
                                draft = draft.merge(list, 0, collecting = true)
                                val count = draft.rows.count { it.state == WorkState.COURSE }
                                hint = "本次已读取 $count 门课、${draft.rows.size - count} 项任务。可继续查看其他页面。"
                            } catch (_: Exception) { hint = "部分数据无法识别，请核对官方页面后重试。" }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(v: WebView?, req: WebResourceRequest?): Boolean {
                                val r = req ?: return false
                                if (!r.isForMainFrame || site.accepts(r.url.toString(), login = true)) return false
                                hint = "仅可在当前平台及学校认证页面内浏览。"
                                return true
                            }
                            override fun onPageStarted(v: WebView?, address: String?, favicon: android.graphics.Bitmap?) {
                                val target = address.orEmpty()
                                if (v != null && site.accepts(target)) {
                                    v.injectGuardedScript("__sdutLearningInstalled", script)
                                }
                            }
                            override fun onPageFinished(v: WebView?, address: String?) {
                                val target = address.orEmpty()
                                if (v != null && site.accepts(target)) {
                                    v.injectGuardedScript("__sdutLearningInstalled", script)
                                    X5ProfileCookies.snapshot(ctx, profileName, trackedOrigins + target)
                                }
                                if (target.substringBefore('?').contains("/login", true)) {
                                    hint = "请在官方页面登录，再打开任务列表。"
                                    onExpired()
                                }
                            }
                            override fun onReceivedHttpError(v: WebView?, req: WebResourceRequest?, res: WebResourceResponse?) {
                                if (req?.isForMainFrame == true && res?.statusCode == 401) {
                                    hint = "登录已过期，请重新登录。"
                                    onExpired()
                                }
                            }
                            override fun onReceivedError(v: WebView?, req: WebResourceRequest?, error: WebResourceError?) {
                                if (req?.isForMainFrame == true) hint = "网页加载失败，可刷新重试。上次导入的数据已保留。"
                            }
                        }
                        loadUrl(site.link(url))
                    }
                }, onRelease = { v ->
                    X5ProfileCookies.snapshot(v.context, profileName, trackedOrigins + listOfNotNull(v.url))
                    view = null
                    v.stopLoading()
                    v.destroy()
                    LearningProfiles.clean(v.context)
                })
            }
        }
        if (confirm) {
            val mode = if (replace) "替换将移除本平台此次未读取的所有旧记录。仅在已查看全部页面时使用。" else
                "合并会保留此次未读取的旧记录，已提交的任务可能仍标为待完成。"
            SystemConfirmDialog(if (replace) "替换${site.label}数据" else "合并${site.label}数据",
                "共 ${draft.rows.size} 项，首项为「${draft.rows.first().title}」。请确认登录的是本人账号。$mode",
                onConfirm = { confirm = false; importRows(draft.rows, replace); close() },
                onDismiss = { confirm = false }, confirmText = if (replace) "确认替换" else "确认合并")
        }
    }
}
