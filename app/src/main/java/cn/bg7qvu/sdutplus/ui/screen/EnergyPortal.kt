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
import okio.Buffer

internal sealed class EnergyPage(val title: String) {
    object Login : EnergyPage("后勤服务登录")
    object Records : EnergyPage("缴费记录")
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
internal fun EnergyPortal(account: String, page: EnergyPage, dismiss: () -> Unit) {
    val c = LocalContext.current
    if (!remember { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }) {
        SystemConfirmDialog("请更新系统 WebView", "登录和缴费需要独立的网页环境。", dismiss, dismiss, showCancel = false)
        return
    }
    val pay = page as? EnergyPage.Pay
    var post by remember { mutableStateOf<EnergyPost?>(null) }
    var hint by remember { mutableStateOf(when (page) {
        EnergyPage.Login -> "请使用当前账号完成学校认证，返回后重试查询。"
        EnergyPage.Records -> "显示学校后勤系统中的缴费记录。"
        is EnergyPage.Pay -> "正在核对 ${page.meter.title}…"
    }) }
    if (pay != null) LaunchedEffect(pay) {
        try {
            val path = pay.meter.choices
            post = EnergyStore.client(c, account).query(path).recharge(path)
            hint = "${pay.meter.title} · 请核对房间和金额后提交。财务页可能使用未加密的 HTTP。"
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { hint = "无法核对宿舍，未发起充值。请先登录后勤服务，再检查宿舍信息。" }
    }

    GlassSubpage(onDismiss = dismiss) { close ->
        GlassPageScaffold(page.title, onBack = close) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                Text(hint, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
                if (pay == null || post != null) AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { context ->
                        WebView(context).apply {
                            LearningProfiles.clean(context)
                            WebViewCompat.setProfile(this, LearningProfiles.energy(context, account))
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                allowContentAccess = false
                                allowFileAccess = false
                                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                if (pay != null) {
                                    userAgentString = userAgentString.replace(Regex("[(][^)]*[)]"), { match ->
                                        if ("Android" in match.value) "(Windows NT 10.0; Win64; x64)" else match.value
                                    }).replace(" Mobile", "").replace(" Version/4.0", "")
                                    useWideViewPort = true
                                    loadWithOverviewMode = true
                                    builtInZoomControls = true
                                    displayZoomControls = false
                                }
                            }
                            webChromeClient = WebChromeClient()
                            webViewClient = object : WebViewClient() {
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
                                    if (!request.isForMainFrame || energyNavigation(request.url.toString(), pay != null)) return false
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
                            // Only open the official amount form. Its validation and order submission stay in WebView.
                            when (page) {
                                EnergyPage.Login -> loadUrl(ENERGY_QUERY)
                                EnergyPage.Records -> loadUrl("$ENERGY_ROOT/pay/my_pay.aspx")
                                is EnergyPage.Pay -> {
                                    val pre = requireNotNull(post)
                                    val body = Buffer()
                                    pre.body().writeTo(body)
                                    postUrl(pre.url, body.readByteArray())
                                }
                            }
                        }
                    }, onRelease = { it.stopLoading(); it.destroy(); LearningProfiles.clean(c) })
            }
        }
    }
}
