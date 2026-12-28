package cn.bg7qvu.sdutplus.lysoft

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cn.bg7qvu.sdutplus.manager.AppThemeCoordinator
import cn.bg7qvu.sdutplus.ui.system.GlassPageScaffold
import cn.bg7qvu.sdutplus.ui.system.GlassSubpage
import cn.bg7qvu.sdutplus.ui.system.GlassTextField
import cn.bg7qvu.sdutplus.ui.system.GlassToaster
import cn.bg7qvu.sdutplus.ui.system.PagePadding
import cn.bg7qvu.sdutplus.ui.system.SystemCard
import cn.bg7qvu.sdutplus.ui.system.SystemDialog
import cn.bg7qvu.sdutplus.ui.system.SystemDialogButton
import cn.bg7qvu.sdutplus.webview.X5ProfileCookies
import com.tencent.smtt.export.external.interfaces.JsPromptResult
import com.tencent.smtt.export.external.interfaces.JsResult
import com.tencent.smtt.export.external.interfaces.WebResourceError
import com.tencent.smtt.export.external.interfaces.WebResourceRequest
import com.tencent.smtt.export.external.interfaces.WebResourceResponse
import com.tencent.smtt.sdk.CookieManager
import com.tencent.smtt.sdk.ValueCallback
import com.tencent.smtt.sdk.WebChromeClient
import com.tencent.smtt.sdk.WebView
import com.tencent.smtt.sdk.WebViewClient
import org.json.JSONObject

private data class JsPagePrompt(
    val message: String,
    val inputDefault: String? = null,
    val isAlertOnly: Boolean = false,
    val onConfirm: (String) -> Unit,
    val onCancel: () -> Unit
)

private val DEFAULT_CAMPUS_ORIGINS = listOf(
    "http://mcp.sdut.edu.cn:8080",
    "https://authserver.sdut.edu.cn",
    "https://ehall.sdut.edu.cn",
    "https://jw.sdut.edu.cn"
)

/**
 * Offline Tencent X5 (`com.tencent.smtt.sdk.WebView`) light-app browser container
 * implementing the full `X5LightActivity` + `ybgLightApp` / `ybgCache` / `clientlocal.js`
 * bridge and `code=1000..1009` springboard session auto-renewal.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LightAppBrowserSubpage(
    controller: AccountLysoftController,
    state: CampusUiState,
    onClose: () -> Unit
) {
    val jump = state.activeWebViewJump ?: return
    val context = LocalContext.current

    if (jump.mode == JumpMode.EXTERNAL_URL) {
        LaunchedEffect(jump, state.webViewGeneration) {
            CampusWebViewHelper.openInExternalBrowser(context, jump.url) { err ->
                GlassToaster.show(err)
            }
            onClose()
        }
        return
    }

    GlassSubpage(onDismiss = onClose) { closeSubpage ->
        key(state.webViewGeneration) {
            LightAppX5Content(
                controller = controller,
                jump = jump,
                generation = state.webViewGeneration,
                isRecovering = state.isRecoveringSession,
                resetCookies = state.resetWebCookies,
                onSessionExpired = { code ->
                    controller.recoverSpringboardSession(code, state.webViewGeneration)
                },
                onClose = closeSubpage
            )
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun LightAppX5Content(
    controller: AccountLysoftController,
    jump: LightAppJumpPackage,
    generation: Long,
    isRecovering: Boolean,
    resetCookies: Boolean,
    onSessionExpired: (String) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val currentClose by rememberUpdatedState(onClose)
    val currentSessionExpired by rememberUpdatedState(onSessionExpired)
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var title by remember(jump) { mutableStateOf(jump.name) }
    var currentUrl by remember(jump) { mutableStateOf(jump.url) }
    var canGoBack by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var pagePrompt by remember { mutableStateOf<JsPagePrompt?>(null) }
    var promptText by remember(pagePrompt) { mutableStateOf(pagePrompt?.inputDefault.orEmpty()) }
    var pendingFileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    var authExpiredReported by remember(generation) { mutableStateOf(false) }

    val visitedOrigins = remember(generation) {
        LinkedHashSet<String>().apply {
            addAll(DEFAULT_CAMPUS_ORIGINS)
            if (jump.url.isNotBlank()) add(jump.url)
            controller.cookieStore.exportRecords().forEach { rec ->
                val scheme = if (rec.secure) "https" else "http"
                add("$scheme://${rec.domain.trimStart('.')}")
            }
        }
    }

    val fileChooserLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val cb = pendingFileCallback
        pendingFileCallback = null
        if (cb != null) {
            val uris: Array<Uri>? = if (result.resultCode == Activity.RESULT_OK) {
                val clip = result.data?.clipData
                if (clip != null && clip.itemCount > 0) {
                    Array(clip.itemCount) { idx -> clip.getItemAt(idx).uri }
                } else {
                    result.data?.data?.let { arrayOf(it) }
                }
            } else {
                null
            }
            cb.onReceiveValue(uris)
        }
    }

    val openExternal: (String) -> Unit = { url ->
        CampusWebViewHelper.openInExternalBrowser(context, url) { err ->
            errorText = err
        }
    }

    BackHandler {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            currentClose()
        }
    }

    DisposableEffect(lifecycle, webViewRef) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> webViewRef?.onResume()
                Lifecycle.Event.ON_PAUSE -> webViewRef?.onPause()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
        }
    }

    val clientInfoJson = remember(jump, controller.client.config) {
        JSONObject()
            .put("yyid", jump.yyid)
            .put("version", controller.client.config.normalizedClientVersion())
            .put("model", controller.client.config.normalizedDeviceModel())
            .toString()
    }

    val bridgeBootstrapJs = remember(clientInfoJson) {
        """
        (function() {
            try {
                var info = $clientInfoJson;
                window.__campusClientInfo = info;
                window.getYbgClientType = function() { return 'android'; };
                window.getYbgClientVersion = function() { return info.version || '3.2.0'; };
                window.getYbgClientDeviceType = function() { return info.model || 'Android'; };
                if (!window.ybgCache) {
                    var keyFor = function(k) { return 'ybg:' + String(k); };
                    window.ybgCache = {
                        saveData: function(k, v) { try { localStorage.setItem(keyFor(k), String(v || '')); } catch (_) {} },
                        getData: function(k) { try { return localStorage.getItem(keyFor(k)) || ''; } catch (_) { return ''; } },
                        removeData: function(k) { try { localStorage.removeItem(keyFor(k)); } catch (_) {} }
                    };
                }
            } catch (_) {}
        })();
        """.trimIndent()
    }

    GlassPageScaffold(
        title = title.take(28),
        onBack = {
            val wv = webViewRef
            if (wv != null && wv.canGoBack()) wv.goBack() else currentClose()
        },
        actions = {
            TextButton(onClick = { webViewRef?.reload() }) { Text("刷新") }
            TextButton(onClick = { openExternal(currentUrl) }) { Text("外部打开") }
            if (canGoBack) {
                TextButton(onClick = { currentClose() }) { Text("关闭") }
            }
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (isRecovering) {
                SystemCard(Modifier.fillMaxWidth().padding(horizontal = PagePadding, vertical = 6.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(
                            "登录已失效，正在复用统一身份认证自动续登…",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth().height(2.dp)
                )
            }
            errorText?.let { err ->
                SystemCard(Modifier.fillMaxWidth().padding(horizontal = PagePadding, vertical = 6.dp)) {
                    Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }

            AndroidView(
                modifier = Modifier.fillMaxWidth().weight(1f),
                factory = { ctx ->
                    WebView(ctx).apply {
                        val thisWebView = this
                        webViewRef = this

                        val profile = controller.profileName()
                        if (resetCookies) {
                            X5ProfileCookies.deleteProfile(ctx, profile)
                        }
                        X5ProfileCookies.activate(ctx, profile, visitedOrigins)

                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        cm.setAcceptThirdPartyCookies(thisWebView, true)
                        if (resetCookies) {
                            runCatching { cm.removeAllCookies(null) }
                        }
                        controller.cookieStore.exportRecords().forEach { record ->
                            val scheme = if (record.secure) "https" else "http"
                            val cookieUrl = "$scheme://${record.domain.trimStart('.')}${record.path.ifBlank { "/" }}"
                            visitedOrigins.add(cookieUrl)
                            cm.setCookie(cookieUrl, record.toSetCookieHeader())
                        }
                        if (!jump.skipCookieInjection) {
                            jump.cookies.forEach { (name, value) ->
                                cm.setCookie(jump.url, "$name=$value; Path=/")
                            }
                        }
                        runCatching { cm.flush() }

                        settings.apply {
                            AppThemeCoordinator.preserveWebContentColors(this)
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            useWideViewPort = true
                            loadWithOverviewMode = true
                            builtInZoomControls = true
                            displayZoomControls = false
                            allowFileAccess = false
                            allowContentAccess = true
                            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            userAgentString = controller.client.buildWebViewUserAgent(userAgentString.orEmpty())
                        }

                        addJavascriptInterface(
                            object {
                                @JavascriptInterface
                                fun closeWindow() {
                                    mainHandler.post { currentClose() }
                                }

                                @JavascriptInterface
                                fun openBrowser(url: String?) {
                                    mainHandler.post { openExternal(url.orEmpty()) }
                                }

                                @JavascriptInterface
                                fun commitShare(value: String?) {
                                    mainHandler.post {
                                        GlassToaster.show("分享内容：${value.orEmpty().take(80)}")
                                    }
                                }

                                @JavascriptInterface
                                fun signInSuccess() {
                                    mainHandler.post {
                                        GlassToaster.show("签到成功")
                                    }
                                }
                            },
                            "ybgLightApp"
                        )

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val target = request?.url?.toString().orEmpty()
                                if (target.isBlank()) return false
                                return CampusWebViewHelper.handleCustomSchemeOverride(ctx, target) { err ->
                                    mainHandler.post { errorText = err }
                                }
                            }

                            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                                val target = url.orEmpty()
                                if (target.isBlank()) return false
                                return CampusWebViewHelper.handleCustomSchemeOverride(ctx, target) { err ->
                                    mainHandler.post { errorText = err }
                                }
                            }

                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): WebResourceResponse? {
                                val reqUrl = request?.url?.toString().orEmpty()
                                if (reqUrl.contains("ybg_js/clientlocal.js")) {
                                    return runCatching {
                                        val stream = ctx.assets.open("campus-bridge/clientlocal.js")
                                        WebResourceResponse("application/javascript", "UTF-8", stream)
                                    }.getOrNull()
                                }
                                return super.shouldInterceptRequest(view, request)
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                errorText = null
                                progress = 5
                                if (!url.isNullOrBlank()) {
                                    currentUrl = url
                                    visitedOrigins.add(url)
                                }
                                canGoBack = view?.canGoBack() == true
                                view?.evaluateJavascript(bridgeBootstrapJs, null)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                progress = 100
                                if (!url.isNullOrBlank()) {
                                    currentUrl = url
                                    visitedOrigins.add(url)
                                }
                                canGoBack = view?.canGoBack() == true
                                view?.evaluateJavascript(bridgeBootstrapJs, null)
                                X5ProfileCookies.snapshot(ctx, profile, visitedOrigins)

                                if (jump.mode == JumpMode.SPRINGBOARD &&
                                    !authExpiredReported &&
                                    url?.substringBefore('#') == jump.url.substringBefore('#')
                                ) {
                                    view?.evaluateJavascript(
                                        """
                                        (function() {
                                            try {
                                                var text = (document.body && document.body.textContent) ? document.body.textContent : '';
                                                if (!text || text.length > 65536) return '';
                                                var data = JSON.parse(text.replace(/^\uFEFF/, '').trim());
                                                var code = String((data && data.code != null) ? data.code : '').trim();
                                                return /^100[0-9]$/.test(code) ? code : '';
                                            } catch (_) {
                                                return '';
                                            }
                                        })();
                                        """.trimIndent()
                                    ) { rawResult ->
                                        val code = rawResult.orEmpty().trim().trim('"')
                                        if (!authExpiredReported && isSpringboardSessionExpired(code)) {
                                            authExpiredReported = true
                                            currentSessionExpired(code)
                                        }
                                    }
                                }
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                if (request?.isForMainFrame == true) {
                                    progress = 100
                                    errorText = "页面暂时无法加载，请检查校园网或网络连接后点击刷新重试"
                                }
                            }
                        }

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                                canGoBack = view?.canGoBack() == true
                            }

                            override fun onReceivedTitle(view: WebView?, newTitle: String?) {
                                val cleaned = newTitle?.trim().orEmpty()
                                if (cleaned.isNotBlank() && !cleaned.startsWith("http", ignoreCase = true)) {
                                    title = cleaned
                                }
                            }

                            override fun onShowFileChooser(
                                webView: WebView?,
                                filePathCallback: ValueCallback<Array<Uri>>?,
                                fileChooserParams: WebChromeClient.FileChooserParams?
                            ): Boolean {
                                pendingFileCallback?.onReceiveValue(null)
                                pendingFileCallback = filePathCallback ?: return false
                                val allowMultiple = fileChooserParams?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
                                val mimeTypes = fileChooserParams?.acceptTypes
                                    ?.filter { it.isNotBlank() && it.contains('/') }
                                    ?.toTypedArray()
                                val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                                    addCategory(Intent.CATEGORY_OPENABLE)
                                    type = "*/*"
                                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, allowMultiple)
                                    if (!mimeTypes.isNullOrEmpty()) {
                                        putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes)
                                    }
                                }
                                runCatching {
                                    fileChooserLauncher.launch(intent)
                                }.onFailure {
                                    pendingFileCallback?.onReceiveValue(null)
                                    pendingFileCallback = null
                                    errorText = "无法打开系统文件选择器"
                                }
                                return true
                            }

                            override fun onJsAlert(
                                view: WebView?,
                                url: String?,
                                message: String?,
                                result: JsResult?
                            ): Boolean {
                                val jsRes = result ?: return false
                                pagePrompt = JsPagePrompt(
                                    message = message.orEmpty(),
                                    isAlertOnly = true,
                                    onConfirm = {
                                        jsRes.confirm()
                                        pagePrompt = null
                                    },
                                    onCancel = {
                                        jsRes.cancel()
                                        pagePrompt = null
                                    }
                                )
                                return true
                            }

                            override fun onJsConfirm(
                                view: WebView?,
                                url: String?,
                                message: String?,
                                result: JsResult?
                            ): Boolean {
                                val jsRes = result ?: return false
                                pagePrompt = JsPagePrompt(
                                    message = message.orEmpty(),
                                    onConfirm = {
                                        jsRes.confirm()
                                        pagePrompt = null
                                    },
                                    onCancel = {
                                        jsRes.cancel()
                                        pagePrompt = null
                                    }
                                )
                                return true
                            }

                            override fun onJsPrompt(
                                view: WebView?,
                                url: String?,
                                message: String?,
                                defaultValue: String?,
                                result: JsPromptResult?
                            ): Boolean {
                                val jsRes = result ?: return false
                                pagePrompt = JsPagePrompt(
                                    message = message.orEmpty(),
                                    inputDefault = defaultValue.orEmpty(),
                                    onConfirm = { text ->
                                        jsRes.confirm(text)
                                        pagePrompt = null
                                    },
                                    onCancel = {
                                        jsRes.cancel()
                                        pagePrompt = null
                                    }
                                )
                                return true
                            }
                        }

                        if (jump.cookieOnlyLoad) {
                            loadUrl(jump.url)
                        } else {
                            val initialHeaders = LinkedHashMap(jump.headers)
                            if (jump.mode == JumpMode.SPRINGBOARD) {
                                initialHeaders["Cache-Control"] = "no-cache"
                            }
                            if (initialHeaders.isEmpty()) {
                                loadUrl(jump.url)
                            } else {
                                loadUrl(jump.url, initialHeaders)
                            }
                        }
                    }
                },
                onRelease = { wv ->
                    X5ProfileCookies.snapshot(context, controller.profileName(), visitedOrigins + listOfNotNull(wv.url))
                    pagePrompt?.onCancel?.invoke()
                    pendingFileCallback?.onReceiveValue(null)
                    pendingFileCallback = null
                    webViewRef = null
                    wv.stopLoading()
                    wv.destroy()
                }
            )
        }
    }

    pagePrompt?.let { prompt ->
        SystemDialog(
            onDismissRequest = prompt.onCancel,
            title = { Text("网页提示") },
            confirmButton = {
                SystemDialogButton(onClick = { prompt.onConfirm(promptText) }) {
                    Text("确定")
                }
            },
            dismissButton = if (prompt.isAlertOnly) null else ({
                SystemDialogButton(onClick = prompt.onCancel) {
                    Text("取消")
                }
            })
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(prompt.message, style = MaterialTheme.typography.bodyMedium)
                if (prompt.inputDefault != null) {
                    GlassTextField(
                        value = promptText,
                        onValueChange = { promptText = it },
                        placeholder = "请输入",
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}
