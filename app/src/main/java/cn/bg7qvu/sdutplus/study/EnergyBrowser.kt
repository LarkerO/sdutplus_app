package cn.bg7qvu.sdutplus.study

import android.content.Context
import android.webkit.*
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener

internal fun energyView(context: Context, account: String): WebView {
    if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
        throw EnergyQueryError("请更新系统 WebView，以使用独立的后勤登录环境。")
    }
    return WebView(context).apply {
        WebViewCompat.setProfile(this, LearningProfiles.energy(context, account))
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowContentAccess = false
            allowFileAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            userAgentString = userAgentString.replace(Regex("[(][^)]*[)]")) {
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

// A login redirects to a fresh query form. Never reuse the old page's state across that boundary.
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

    private suspend fun navigate(step: EnergyStep?): EnergyForm {
        val result = CompletableDeferred<String>()
        var started = false
        fun reject(url: String) {
            val error = if (energyLoginRedirect(url)) EnergyLoginRequired()
                else EnergyQueryError("查询跳转到未知页面，已停止。请打开后勤服务检查登录状态。")
            result.completeExceptionally(error)
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame || request.url.toString() == ENERGY_QUERY) return false
                reject(request.url.toString())
                return true
            }

            override fun onPageStarted(view: WebView, url: String, icon: android.graphics.Bitmap?) {
                if (url != ENERGY_QUERY) {
                    view.stopLoading()
                    reject(url)
                } else started = true
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) result.completeExceptionally(EnergyQueryError("后勤页面加载失败，请检查网络。"))
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (!request.isForMainFrame) return
                result.completeExceptionally(if (response.statusCode == 401) EnergyLoginRequired()
                    else EnergyQueryError("后勤服务返回 HTTP ${response.statusCode}，请检查登录状态或稍后重试。"))
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (result.isCompleted || view.url != url) return
                if (energyLoginRedirect(url)) { reject(url); return }
                if (!started || url != ENERGY_QUERY) return
                view.readEnergySnapshot { html ->
                    if (html == null) result.completeExceptionally(EnergyQueryError("未找到电量查询表单，请打开后勤服务检查。"))
                    else result.complete(html)
                }
            }
        }
        try {
            if (step == null) view.loadUrl(ENERGY_QUERY)
            else view.evaluateJavascript(step.script()) { ok ->
                if (ok == "false") result.completeExceptionally(EnergyQueryError("宿舍选项已变化，请重新选择。"))
            }
            val html = withTimeoutOrNull(20000L) { result.await() }
                ?: throw EnergyQueryError("后勤服务响应超时，请重试。")
            return EnergyForm(html)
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
