package cn.bg7qvu.sdutplus.ui.screen

import android.webkit.*
import androidx.compose.foundation.layout.*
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
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.launch
import cn.bg7qvu.sdutplus.manager.SessionToken

internal sealed class EnergyPage(val title: String) {
    object Login : EnergyPage("后勤服务登录")
    object Records : EnergyPage("缴费记录")
    class Query(val path: List<EnergyOption>, val onRead: (Meter) -> Unit) : EnergyPage("学校网页查询")
    class Pay(val meter: Meter) : EnergyPage("充值电费")
}

internal fun energyNavigation(url: String, payment: Boolean): Boolean {
    val target = url.toHttpUrlOrNull() ?: return false
    if (target.username.isNotEmpty() || target.password.isNotEmpty()) return false
    val official = target.host in setOf("hqfw.sdut.edu.cn", "authserver.sdut.edu.cn", "ehall.sdut.edu.cn")
    if (official) return target.isHttps && target.port == 443
    return payment && target.host == "cwcwx.sdut.edu.cn" &&
        target.port == (if (target.isHttps) 443 else 80)
}

@Composable
internal fun EnergyPortal(token: SessionToken, page: EnergyPage, dismiss: (Boolean) -> Unit) {
    val account = token.accountStorageKey
    val scope = rememberCoroutineScope()
    var task by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val c = LocalContext.current
    if (!remember { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }) {
        SystemConfirmDialog("请更新系统 WebView", "登录和缴费需要独立的网页环境。", { dismiss(false) }, { dismiss(false) }, showCancel = false)
        return
    }
    var queryView by remember { mutableStateOf<WebView?>(null) }
    val pay = page as? EnergyPage.Pay
    var preparing by remember { mutableStateOf(pay != null) }
    var hint by remember { mutableStateOf(when (page) {
        EnergyPage.Login -> "请使用当前账号完成统一认证，回到后勤页面后将继续查询。"
        EnergyPage.Records -> "显示学校后勤系统中的缴费记录。"
        is EnergyPage.Query -> "请选择照明插座和 ${page.path.first().label} ${page.path.last().label}，在网页查到余量后点「读取查询结果」。"
        is EnergyPage.Pay -> "正在核对 ${page.meter.title}…"
    }) }
    GlassSubpage(onDismiss = { dismiss(false) }) { close ->
        GlassPageScaffold(page.title, onBack = close) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                Text(hint, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                if (page is EnergyPage.Query) {
                    SystemSecondaryButton("读取查询结果", {
                        val view = queryView
                        if (view?.url != ENERGY_QUERY) {
                            hint = "请先在学校网页完成登录并查询照明插座余量。"
                        } else {
                            view.readEnergySnapshot { html ->
                                if (queryView !== view || view.url != ENERGY_QUERY) return@readEnergySnapshot
                                val meter = try {
                                    EnergyForm(html.orEmpty()).reading(page.path)
                                } catch (e: EnergyQueryError) {
                                    hint = e.detail
                                    return@readEnergySnapshot
                                }
                                page.onRead(meter)
                            }
                        }
                    }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), enabled = queryView != null)
                }
                AndroidView(
                    modifier = if (preparing) Modifier.size(1.dp) else Modifier.fillMaxWidth().weight(1f),
                    factory = { context ->
                        LearningProfiles.clean(context)
                        energyView(context, account).apply {
                            settings.apply {
                                if (pay != null) {
                                    useWideViewPort = true
                                    loadWithOverviewMode = true
                                    builtInZoomControls = true
                                    displayZoomControls = false
                                }
                            }
                            webChromeClient = WebChromeClient()
                            var waitingForLogin = page == EnergyPage.Login
                            var resumed = false
                            var triedRecordsLogin = false
                            lateinit var prepare: () -> Unit
                            val portalClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView, url: String) {
                                    if (!waitingForLogin || url != ENERGY_QUERY || view.url != url) return
                                    view.evaluateJavascript("""location.href === '$ENERGY_QUERY' &&
                                        !!document.querySelector('#form1 #RadioButtonList2_0')""") { ok ->
                                        if (ok == "true" && waitingForLogin && view.url == ENERGY_QUERY) {
                                            waitingForLogin = false
                                            EnergyAuth.verified(c, token)
                                            if (pay != null) { resumed = true; prepare() } else dismiss(true)
                                        }
                                    }
                                }

                                // WebView skips shouldOverrideUrlLoading for form POSTs.
                                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                    val target = request.url
                                    if ((request.isForMainFrame || target.scheme == "http") &&
                                        !energyNavigation(target.toString(), pay != null)) {
                                        return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(),
                                            "已拦截未知地址，请返回核对缴费记录。".byteInputStream())
                                    }
                                    return null
                                }
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    if (!request.isForMainFrame) return false
                                    val url = request.url.toString()
                                    if (page == EnergyPage.Records && !triedRecordsLogin && energyLoginRedirect(url)) {
                                        triedRecordsLogin = true
                                        task = scope.launch {
                                            if (EnergyAuth.restore(context, token)) loadUrl("$ENERGY_ROOT/pay/my_pay.aspx")
                                            else loadUrl(url)
                                        }
                                        return true
                                    }
                                    if (energyNavigation(url, pay != null)) return false
                                    hint = "已拦截非学校页面。若已提交订单，请先检查缴费记录。"
                                    return true
                                }
                                override fun onPageStarted(view: WebView, url: String, icon: android.graphics.Bitmap?) {
                                    if (!energyNavigation(url, pay != null)) {
                                        view.stopLoading()
                                        hint = "已停止打开未知页面，请核对缴费记录。"
                                    } else if (url.startsWith("http:")) {
                                        hint = "未加密连接 · ${url.toHttpUrlOrNull()?.host}，请勿输入密码或银行卡信息。"
                                    }
                                }
                                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                    if (request.isForMainFrame) hint = "页面加载失败。若已提交，请先核对缴费记录，避免重复下单。"
                                }
                                override fun onFormResubmission(view: WebView, dontResend: android.os.Message, resend: android.os.Message) {
                                    dontResend.sendToTarget()
                                }
                            }
                            webViewClient = portalClient
                            prepare = {
                                preparing = true
                                task = scope.launch {
                                    try {
                                        val path = requireNotNull(pay).meter.choices
                                        val browser = EnergyBrowser(this@apply, portalClient)
                                        val result = browser.flow.query(context, token, path)
                                        result.recharge(path)
                                        hint = "${pay.meter.title} · 请核对房间和金额后提交。财务页可能使用未加密的 HTTP。"
                                        // Keep the native form, referrer and browser session. Never click the amount submit button.
                                        evaluateJavascript("""(() => {
                                            if (location.href !== '$ENERGY_QUERY') return false;
                                            document.getElementById('LinkButton1').click();
                                            return true;
                                        })()""") { if (it == "false") hint = "无法打开充值金额页，请返回重试。" }
                                    } catch (e: CancellationException) { throw e }
                                    catch (_: EnergyLoginRequired) {
                                        if (resumed) hint = "后勤会话仍未生效，未发起充值。请返回重试。"
                                        else {
                                            waitingForLogin = true
                                            hint = "请完成统一认证，随后将重新核对宿舍。"
                                            loadUrl(ENERGY_LOGIN)
                                        }
                                    }
                                    catch (_: Exception) { hint = "无法核对宿舍，未发起充值。请返回检查宿舍信息。" }
                                    finally { preparing = false }
                                }
                            }
                            when (page) {
                                is EnergyPage.Query -> {
                                    queryView = this
                                    loadUrl(ENERGY_QUERY)
                                }
                                EnergyPage.Login -> loadUrl(ENERGY_LOGIN)
                                EnergyPage.Records -> loadUrl("$ENERGY_ROOT/pay/my_pay.aspx")
                                is EnergyPage.Pay -> prepare()
                            }
                        }
                    }, onRelease = {
                        queryView = null
                        task?.cancel()
                        it.stopLoading()
                        it.destroy()
                        LearningProfiles.clean(c)
                    })
            }
        }
    }
}
