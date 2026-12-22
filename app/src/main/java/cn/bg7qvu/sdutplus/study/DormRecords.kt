package cn.bg7qvu.sdutplus.study

import cn.bg7qvu.sdutplus.login.MatchingMemoryCookieJar
import cn.bg7qvu.sdutplus.login.SdutCas
import cn.bg7qvu.sdutplus.manager.CasCredential
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal data class DormRecord(val date: String, val room: String, val score: String, val level: String, val violation: String)

internal class DormRecords(
    client: OkHttpClient = OkHttpClient(),
    private val authenticate: suspend (CasCredential, () -> Boolean) -> List<Cookie> = { credential, current ->
        SdutCas().dormCookies(credential.username, credential.password, current)
    }
) {
    private val jar = MatchingMemoryCookieJar()
    private val http = client.newBuilder().cookieJar(jar).followRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(15, TimeUnit.SECONDS).build()

    suspend fun query(credential: CasCredential, student: String, current: () -> Boolean): List<DormRecord> {
        try {
            val cookies = authenticate(credential, current)
            jar.saveFromResponse(HOME.toHttpUrl(), cookies)
            suspend fun post(path: String, data: JSONObject): Any {
                currentCoroutineContext().ensureActive()
                check(current())
                val req = Request.Builder().url(ROOT + path)
                    .header("Referer", HOME).header("Origin", "https://xgfw.sdut.edu.cn")
                    .header("X-Requested-With", "XMLHttpRequest")
                    .post(FormBody.Builder().add("data", data.toString()).build()).build()
                return http.newCall(req).execute().use {
                    check(it.isSuccessful)
                    val json = JSONObject(it.peekBody(1_000_000).string())
                    check(json.optString("code") == "0")
                    json.opt("data") ?: JSONObject.NULL
                }
            }
            val app = JSONObject().put("APPID", "5012298006853004")
            val roles = post("swpubapp/NewMobileAPIController/getUserRoles.do", app) as org.json.JSONArray
            check(roles.length() > 0)
            post("swpubapp/NewMobileAPIController/setAppRole.do", app.put("APPNAME", "swmsswsapp")
                .put("ROLEID", roles.getJSONObject(0).getString("ROLEID")))
            val records = mutableListOf<DormRecord>()
            for (page in 1..50) {
                val batch = post("swmsswsapp/MobileStudentDormHygieneInfoController/getStudentDormHygieneInfoDz.do",
                    JSONObject().put("PAGENUM", page).put("PAGESIZE", 50)) as org.json.JSONArray
                repeat(batch.length()) {
                    val row = batch.getJSONObject(it)
                    check(row.optString("XSBH").let { id -> id.isBlank() || id == student })
                    records += DormRecord(row.optString("JCRQ"), row.optString("SSLMC") + " " + row.optString("FJH"),
                        row.optString("FS"), row.optString("XSDJMC").ifBlank { row.optString("DJMC") },
                        row.optString("WGXX").ifBlank { row.optString("WGLXDM_DISPLAY") })
                }
                if (batch.length() < 50) return records.sortedByDescending { it.date }
            }
            error("Too many pages")
        } finally { jar.clear() }
    }

    private companion object {
        const val ROOT = "https://xgfw.sdut.edu.cn/xsfw/sys/"
        const val HOME = ROOT + "swmsswsapp/*default/index.do"
    }
}
