package cn.bg7qvu.sdutplus.study

import android.annotation.SuppressLint
import android.content.Context
import cn.bg7qvu.sdutplus.webview.X5ProfileCookies
import com.tencent.smtt.export.external.interfaces.WebResourceError
import com.tencent.smtt.export.external.interfaces.WebResourceRequest
import com.tencent.smtt.export.external.interfaces.WebResourceResponse
import com.tencent.smtt.sdk.CookieManager
import com.tencent.smtt.sdk.WebView
import com.tencent.smtt.sdk.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener

@SuppressLint("SetJavaScriptEnabled")
internal fun energyView(context: Context, account: String): WebView {
    val profile = LearningProfiles.energy(context, account)
    return WebView(context).apply {
        val webView = this
        X5ProfileCookies.activate(context, profile, listOf(ENERGY_ROOT, "https://authserver.sdut.edu.cn"))
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }
        settings.apply {
            cn.bg7qvu.sdutplus.manager.AppThemeCoordinator.preserveWebContentColors(this)
            javaScriptEnabled = true
            domStorageEnabled = true
            allowContentAccess = false
            allowFileAccess = false
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            userAgentString = userAgentString.orEmpty().replace(Regex("[(][^)]*[)]")) {
                if ("Android" in it.value) "(Windows NT 10.0; Win64; x64)" else it.value
            }.replace(" Mobile", "").replace(" Version/4.0", "")
        }
    }
}

internal fun WebView.readEnergySnapshot(receive: (String?) -> Unit) {
    evaluateJavascript("""(() => {
        if (location.href !== '$ENERGY_QUERY') return null;
        const form = document.querySelector('form#form1');
        if (!form) return null;
        const snapshot = document.createElement('div');
        for (const node of document.querySelectorAll('$ENERGY_SNAPSHOT')) {
            if (node === form || !form.contains(node)) snapshot.appendChild(node.cloneNode(true));
        }
        snapshot.querySelectorAll('input[type=hidden],script').forEach(el => el.remove());
        return snapshot.innerHTML;
    })()""") { raw ->
        receive(runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull())
    }
}

private fun WebView.detectEnergyLoginState(receive: (Boolean) -> Unit) {
    evaluateJavascript("""(() => {
        const href = String(location.href || '');
        if (href.includes('/login.aspx') || href.includes('/login_ehall.aspx') || href.includes('authserver.sdut.edu.cn')) {
            return true;
        }
        const html = (document.documentElement && document.documentElement.innerHTML) || '';
        return !document.querySelector('form#form1') &&
            (html.includes('login.aspx') || html.includes('login_ehall.aspx') || html.includes('authserver.sdut.edu.cn'));
    })()""") { raw ->
        receive(raw == "true")
    }
}

internal class EnergyFlow(private val navigate: suspend (EnergyStep?) -> EnergyForm) {
    private var previous: List<EnergyOption>? = null
    private var current: EnergyForm? = null

    suspend fun select(path: List<EnergyOption>, restart: Boolean = false): EnergyForm {
        val cached = current
        current = null
        val form = if (!restart && path.isNotEmpty() && cached != null && previous == path.dropLast(1)) {
            navigate(cached.next(path))
        } else {
            var page = navigate(null)
            for (level in 0..path.size) page = navigate(page.next(path.take(level)))
            page
        }
        previous = path
        current = form
        return form
    }
}

internal class EnergyBrowser(val view: WebView, private val previous: WebViewClient = WebViewClient()) {
    val flow = EnergyFlow(::navigate)
    private var closed = false

    private suspend fun navigate(step: EnergyStep?): EnergyForm = withContext(Dispatchers.Main.immediate) {
        val result = CompletableDeferred<String>()
        var started = false
        fun reject(url: String) {
            if (result.isCompleted) return
            val error = if (energyLoginRedirect(url)) EnergyLoginRequired()
                else EnergyQueryError("查询跳转到未知页面，已停止。请打开后勤服务检查登录状态。")
            result.completeExceptionally(error)
        }
        view.webViewClient = object : WebViewClient() {
            private fun interceptMainRedirect(targetUrl: String): Boolean {
                if (targetUrl.isBlank() || targetUrl == ENERGY_QUERY) return false
                reject(targetUrl)
                return true
            }

            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                return interceptMainRedirect(url.orEmpty())
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val r = request ?: return false
                if (!r.isForMainFrame) return false
                return interceptMainRedirect(r.url.toString())
            }

            override fun onPageStarted(view: WebView?, url: String?, icon: android.graphics.Bitmap?) {
                val target = url.orEmpty()
                if (target != ENERGY_QUERY) {
                    view?.stopLoading()
                    reject(target)
                } else started = true
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) result.completeExceptionally(EnergyQueryError("后勤页面加载失败，请检查网络。"))
            }

            override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, response: WebResourceResponse?) {
                if (request?.isForMainFrame != true || response == null) return
                result.completeExceptionally(if (response.statusCode in setOf(401, 403)) EnergyLoginRequired()
                    else EnergyQueryError("后勤服务返回 HTTP ${response.statusCode}，请检查登录状态或稍后重试。"))
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val v = view ?: return
                val target = url.orEmpty()
                val liveUrl = v.url.orEmpty()
                if (result.isCompleted) return
                if (energyLoginRedirect(target)) { reject(target); return }
                if (energyLoginRedirect(liveUrl)) { reject(liveUrl); return }
                if (liveUrl.isNotEmpty() && liveUrl != target) return
                if (!started || target != ENERGY_QUERY) return
                v.readEnergySnapshot { html ->
                    if (html != null) {
                        result.complete(html)
                    } else {
                        v.detectEnergyLoginState { isLogin ->
                            if (isLogin) result.completeExceptionally(EnergyLoginRequired())
                            else result.completeExceptionally(EnergyQueryError("未找到电量查询表单，请打开后勤服务检查。"))
                        }
                    }
                }
            }
        }
        try {
            if (step == null) {
                CookieManager.getInstance().flush()
                view.loadUrl(ENERGY_QUERY)
            } else {
                view.evaluateJavascript(step.script()) { ok ->
                    if (ok == "false") result.completeExceptionally(EnergyQueryError("宿舍选项已变化，请重新选择。"))
                }
            }
            val html = withTimeoutOrNull(20000L) { result.await() }
                ?: throw EnergyQueryError("后勤服务响应超时，请重试。")
            EnergyForm(html)
        } finally {
            result.cancel()
            if (!closed) view.webViewClient = previous
        }
    }

    fun close() {
        if (closed) return
        closed = true
        view.stopLoading()
        view.destroy()
    }
}
