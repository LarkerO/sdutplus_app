package cn.bg7qvu.sdutplus.ui.screen

import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import cn.bg7qvu.sdutplus.schedule.*
import cn.bg7qvu.sdutplus.ui.system.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.util.UUID

private const val LAB_ORIGIN = "https://syjxgl.sdut.edu.cn"

internal fun labNavigationAllowed(url: String): Boolean = url.toHttpUrlOrNull()?.let {
    it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() &&
        it.host in setOf("syjxgl.sdut.edu.cn", "authserver.sdut.edu.cn", "ehall.sdut.edu.cn")
} == true

// Only forward schedule fields from the official page's own student timetable request.
// Login forms, headers, cookies and storage are never read.
private const val timetableObserver = """
(() => {
  if (window !== window.top) return;
  const path = '/teach/teach/stuTime/listStuTimePage';
  const matches = raw => {
    try { const u = new URL(raw, location.href); return u.origin === location.origin && u.pathname === path; }
    catch (_) { return false; }
  };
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
      const total = result.total ?? data.total ?? (list.length < +q.pagesize && +q.currpage === 1 ? list.length : -1);
      sdutLabs.postMessage(JSON.stringify({query, total, rows}));
    } catch (_) { sdutLabs.postMessage('{}'); }
  };
  const proto = XMLHttpRequest.prototype, open = proto.open, send = proto.send, targets = new WeakSet();
  proto.open = function(method, url, ...rest) {
    targets.delete(this);
    if (method === 'POST' && matches(url)) targets.add(this);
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
})();
"""

@Composable
internal fun LabPortal(term: String, onDismiss: () -> Unit, onSync: (List<ScheduleCourseRecord>) -> Unit) {
    val supported = remember { listOf(WebViewFeature.MULTI_PROFILE, WebViewFeature.WEB_MESSAGE_LISTENER,
        WebViewFeature.DOCUMENT_START_SCRIPT).all(WebViewFeature::isFeatureSupported) }
    if (!supported) {
        SystemConfirmDialog("请更新系统 WebView", "实验平台需要独立的登录环境，请更新 Android System WebView 后重试。",
            onDismiss, onDismiss, showCancel = false)
        return
    }
    var pending by remember { mutableStateOf<List<ScheduleCourseRecord>?>(null) }
    var hint by remember { mutableStateOf("登录后打开学生实验课表，选择 $term 学期和全部课程。") }
    val profile = remember { "lab-" + UUID.randomUUID() }
    val pages = remember { LabPages(term) }
    GlassSubpage(onDismiss = onDismiss) { close ->
        GlassPageScaffold(title = "实验教学平台", onBack = close) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                SystemCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(hint, style = MaterialTheme.typography.bodyMedium)
                }
                AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { context ->
                    WebView(context).apply {
                        WebViewCompat.setProfile(this, profile)
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            allowContentAccess = false
                            allowFileAccess = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                if (!request.isForMainFrame || labNavigationAllowed(request.url.toString())) return false
                                hint = "仅支持学校 HTTPS 登录和实验平台页面。"
                                return true
                            }
                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                if (request.isForMainFrame) hint = "无法打开学校页面，请检查校园网连接后重新进入。"
                            }
                        }
                        val origins = setOf(LAB_ORIGIN)
                        WebViewCompat.addWebMessageListener(this, "sdutLabs", origins) { _, msg, origin, main, _ ->
                            if (!main || origin.toString().trimEnd('/') != LAB_ORIGIN || pending != null) return@addWebMessageListener
                            try {
                                val data = requireNotNull(msg.data)
                                require(data.length <= 524288)
                                pending = pages.accept(JSONObject(data))
                                if (pending == null) hint = "请在实验课表中翻到第 ${pages.next} 页，读完全部页面后同步。"
                            } catch (_: Exception) {
                                hint = "未取得完整课表。请选择 $term 学期、全部课程，从第一页重新查询。原课表已保留。"
                            }
                        }
                        WebViewCompat.addDocumentStartJavaScript(this, timetableObserver, origins)
                        loadUrl("$LAB_ORIGIN/#/login")
                    }
                }, onRelease = { view ->
                    view.stopLoading()
                    view.destroy()
                    runCatching { ProfileStore.getInstance().deleteProfile(profile) }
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
