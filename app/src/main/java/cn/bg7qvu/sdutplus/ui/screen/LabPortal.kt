package cn.bg7qvu.sdutplus.ui.screen

import android.annotation.SuppressLint
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import cn.bg7qvu.sdutplus.login.SdutCas
import cn.bg7qvu.sdutplus.manager.SessionToken
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.schedule.*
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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.util.UUID

private const val LAB_ORIGIN = "https://syjxgl.sdut.edu.cn"

internal const val LAB_CAS = "$LAB_ORIGIN/zxcas/"

internal fun labNavigationAllowed(url: String): Boolean = url.toHttpUrlOrNull()?.let {
    it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() &&
        it.host in setOf("syjxgl.sdut.edu.cn", "authserver.sdut.edu.cn", "ehall.sdut.edu.cn")
} == true

private const val timetableObserver = """
(() => {
  try { if (window.top.location.origin !== location.origin) return; } catch (_) { return; }
  const path = '/teach/teach/stuTime/listStuTimePage';
  const matches = raw => {
    try { const u = new URL(raw, location.href); return u.origin === location.origin && u.pathname === path; }
    catch (_) { return false; }
  };
  let automatic = false, nextPage = null;
  const emit = (body, data) => {
    try {
      const q = JSON.parse(body), result = data.result;
      if (+data.code !== 200 || !result) throw Error();
      const list = result.list || result.records;
      if (!Array.isArray(list) || list.length > 1000) throw Error();
      const keys = ['week','week_day','jc_start','jc_end','course_name','exp_name','room_name',
                    'seat_number','teacher_name','form','yearterm'];
      const rows = list.map(item => {
        const row = {};
        for (const k of Object.keys(item)) {
          if (keys.includes(k) || /^\d{4}-\d{1,4}-\d{1,2}([ T]|$)/.test(String(item[k]))) row[k] = item[k];
        }
        return row;
      });
      const query = {yearterm:q.yearterm,course_id:q.course_id || '',currpage:q.currpage,pagesize:q.pagesize};
      const total = Number(result.total) || Number(data.total) ||
        (list.length < +q.pagesize && +q.currpage === 1 ? list.length : -1);
      if (automatic && (!nextPage || !nextPage.matches(query))) return;
      sdutLabs.postMessage(JSON.stringify({query, total, rows, automatic}));
      if (automatic) nextPage.resolve({total, count: rows.length});
    } catch (_) { sdutLabs.postMessage('{}'); }
  };
  const proto = XMLHttpRequest.prototype, open = proto.open, send = proto.send, targets = new WeakSet();
  proto.open = function(method, url, ...rest) {
    targets.delete(this);
    if (String(method).toUpperCase() === 'POST' && matches(url)) targets.add(this);
    return open.call(this, method, url, ...rest);
  };
  proto.send = function(body) {
    if (targets.has(this)) this.addEventListener('load', () => {
      if (!matches(this.responseURL)) return;
      try { emit(body, this.responseType === 'json' ? this.response : JSON.parse(this.responseText)); }
      catch (_) { sdutLabs.postMessage('{}'); }
    }, {once:true});
    return send.apply(this, arguments);
  };
  const original = window.fetch;
  window.fetch = function(url, options) {
    const result = original.apply(this, arguments);
    if (matches(url) && options && options.body) result.then(r => {
      if (matches(r.url)) r.clone().json().then(data => emit(options.body, data)).catch(() => {});
    }).catch(() => {});
    return result;
  };
  if (window !== window.top || !window.setInterval) return;
  const term = __TERM__;
  const notify = state => sdutLabs.postMessage(JSON.stringify({state}));
  function schoolClient() {
    const chunks = window.webpackJsonp;
    if (!chunks || chunks.push === Array.prototype.push) return;
    let result;
    const id = "sdutSchedule" + Date.now();
    chunks.push([[id], {[id]: (_, exports, require) => {
      if (require.m["3d29"]) result = require("3d29").a;
    }}, [[id]]]);
    return result;
  }
  async function sync(client, login) {
    automatic = true;
    let received = 0;
    try {
      for (let page = 1; page <= 1000; page++) {
        if (sessionStorage.getItem("key1") !== login) throw Error();
        notify("reading");
        const data = {yearterm:term, course_id:"", currpage:page, pagesize:100};
        let timer;
        try {
          const observed = new Promise((resolve, reject) => {
            nextPage = {resolve, matches:q => q.yearterm === term && !q.course_id && +q.currpage === page && +q.pagesize === 100};
            timer = setTimeout(reject, 20000);
            Promise.resolve(client.request({method:"post", url:"/teach/stuTime/listStuTimePage", data})).catch(reject);
          });
          const batch = await observed;
          received += batch.count;
          if (received === batch.total) return;
          if (!batch.count || batch.total > 1000 || received > batch.total) throw Error();
        } finally { clearTimeout(timer); nextPage = null; }
      }
    } catch (_) { notify("failed"); }
    finally { automatic = false; }
  }
  let attempts = 0;
  const check = window.setInterval(() => {
    const login = sessionStorage.getItem("key1");
    if (!login || login === "null" || login === "undefined") return;
    let client;
    try { client = schoolClient(); } catch (_) {}
    if ((!client || !client.request) && ++attempts < 15) return;
    window.clearInterval(check);
    if (client && client.request) sync(client, login);
    else notify("failed");
  }, 700);
})();
"""

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun LabPortal(term: String, token: SessionToken, onDismiss: () -> Unit, onSync: (List<ScheduleCourseRecord>) -> Unit) {
    val appContext = LocalContext.current.applicationContext
    var pending by remember { mutableStateOf<List<ScheduleCourseRecord>?>(null) }
    var hint by remember { mutableStateOf("登录成功后自动读取 $term 全部实验课表。") }
    val profile = remember { "lab-" + UUID.randomUUID() }
    val observerScript = remember(term) { timetableObserver.replace("__TERM__", JSONObject.quote(term)) }
    var pages by remember(term) { mutableStateOf(LabPages(term)) }
    var browser by remember { mutableStateOf<WebView?>(null) }
    var loading by remember { mutableStateOf(false) }
    LaunchedEffect(browser, token) {
        val view = browser ?: return@LaunchedEffect
        val user = UserManager.getInstance()
        val saved = user.currentCasCredential()
        fun current() = user.sessionState.isCurrent(token) && user.currentAccountStorageKey == token.accountStorageKey &&
            user.currentCasCredential()?.username == saved?.username
        hint = "正在连接学校统一认证…"
        val target = if (saved == null) LAB_CAS else try {
            SdutCas().labRedirect(saved.username, saved.password, ::current)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { LAB_CAS }
        if (browser === view && (view.url.isNullOrBlank() || view.url == "about:blank") && user.sessionState.isCurrent(token)) {
            view.loadUrl(if (current()) target else LAB_CAS)
        }
    }
    LaunchedEffect(loading, browser) {
        browser ?: return@LaunchedEffect
        if (!loading) return@LaunchedEffect
        kotlinx.coroutines.delay(12000)
        if (loading) hint = "加载时间较长，请检查网络，或点「首页」切换入口。"
    }
    GlassSubpage(onDismiss = onDismiss) { close ->
        GlassPageScaffold(title = "实验课表", onBack = close, actions = {
            TextButton(onClick = { browser?.loadUrl(LAB_CAS) }) { Text("登录") }
            TextButton(onClick = { browser?.loadUrl("$LAB_ORIGIN/#/login") }) { Text("首页") }
        }) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                SystemCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(hint, style = MaterialTheme.typography.bodyMedium)
                }
                AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { context ->
                    WebView(context).apply {
                        val webView = this
                        browser = this
                        X5ProfileCookies.activate(context, profile, listOf(LAB_ORIGIN, "https://authserver.sdut.edu.cn"), temporary = true)
                        CookieManager.getInstance().apply {
                            setAcceptCookie(true)
                            setAcceptThirdPartyCookies(webView, true)
                        }
                        settings.apply {
                            cn.bg7qvu.sdutplus.manager.AppThemeCoordinator.preserveWebContentColors(this)
                            useWideViewPort = true
                            loadWithOverviewMode = true
                            builtInZoomControls = true
                            displayZoomControls = false
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            allowContentAccess = false
                            allowFileAccess = false
                            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        }
                        installX5MessageBridge("sdutLabs") { data ->
                            if (browser !== this@apply || url?.toHttpUrlOrNull()?.let { it.isHttps && it.host == "syjxgl.sdut.edu.cn" && it.port == 443 } != true ||
                                pending != null) return@installX5MessageBridge
                            try {
                                require(data.length <= 524288)
                                val message = JSONObject(data)
                                when (message.optString("state")) {
                                    "reading" -> {
                                        hint = "正在读取 $term 全部实验课表，第 ${pages.next} 页…"
                                        return@installX5MessageBridge
                                    }
                                    "failed" -> {
                                        pages = LabPages(term)
                                        hint = "自动读取失败，原课表已保留。请点登录重试，或打开学生实验课表手动查询。"
                                        return@installX5MessageBridge
                                    }
                                }
                                pending = pages.accept(message)
                                if (message.optBoolean("automatic")) {
                                    if (pending != null) hint = "已读完全部实验课表，请核对后同步。"
                                    return@installX5MessageBridge
                                }
                                if (pending == null) hint = "请在实验课表中翻到第 ${pages.next} 页，读完全部页面后同步。"
                            } catch (_: Exception) {
                                hint = "未取得完整课表。请选择 $term 学期、全部课程，从第一页重新查询。原课表已保留。"
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, icon: android.graphics.Bitmap?) {
                                loading = true
                                pages = LabPages(term)
                                hint = "正在打开学校页面…"
                                if (view != null && url?.startsWith(LAB_ORIGIN) == true) {
                                    view.injectGuardedScript("__sdutLabsInstalled", observerScript)
                                }
                            }
                            override fun onPageFinished(view: WebView?, url: String?) {
                                val v = view ?: return
                                val target = url.orEmpty()
                                if (target.startsWith(LAB_ORIGIN)) {
                                    v.injectGuardedScript("__sdutLabsInstalled", observerScript)
                                }
                                if (v !== browser || v.url != target || !loading) return
                                loading = false
                                hint = "登录成功后自动读取 $term 全部实验课表。"
                                v.postDelayed({
                                    if (browser === v && v.url == target && !loading) {
                                        v.evaluateJavascript("!!(document.body && (document.body.innerText.trim() || document.querySelector('input,iframe,canvas,img')))") { result ->
                                            if (result == "false" && browser === v && v.url == target && !loading)
                                                hint = "页面没有显示内容，请点上方登录重试或切换到首页。"
                                        }
                                    }
                                }, 3500)
                            }
                            override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, response: WebResourceResponse?) {
                                if (request?.isForMainFrame == true && response != null) {
                                    loading = false
                                    hint = "学校页面返回 ${response.statusCode}，请重试或切换入口。"
                                }
                            }
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val r = request ?: return false
                                if (!r.isForMainFrame || labNavigationAllowed(r.url.toString())) return false
                                hint = "仅支持学校 HTTPS 登录和实验平台页面。"
                                return true
                            }
                            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                                if (request?.isForMainFrame == true) {
                                    loading = false
                                    hint = "无法打开学校页面，请检查校园网连接后点统一认证重试。"
                                }
                            }
                        }
                    }
                }, onRelease = { view ->
                    browser = null
                    view.stopLoading()
                    view.destroy()
                    X5ProfileCookies.deleteProfile(appContext, profile)
                })
            }
        }
        pending?.let { rows ->
            val summary = if (rows.isEmpty()) "本次没有实验，将清空该学期已同步的实验。" else
                "共 ${rows.size} 次实验，首项为「${rows.first().name}」。"
            SystemConfirmDialog("同步实验课表", "$term 学期。$summary 请确认登录的是当前教务账号本人。",
                onConfirm = { pending = null; onSync(rows); close() }, onDismiss = { pending = null }, confirmText = "同步")
        }
    }
}
