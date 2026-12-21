package cn.bg7qvu.sdutplus.study

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.jsoup.Jsoup
import java.util.concurrent.TimeUnit

/** One isolated login attempt. Only publish its cookies after the user confirms import. */
internal class CompanionSession(base: OkHttpClient = client) : CookieJar {
    private val jar = mutableListOf<Cookie>()
    private val http = base.newBuilder().cookieJar(this).followRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(15, TimeUnit.SECONDS).build()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        for (cookie in cookies) {
            jar.removeAll { it.name == cookie.name && it.path == cookie.path && it.domain == cookie.domain }
            if (cookie.expiresAt > System.currentTimeMillis()) jar.add(cookie)
        }
    }

    override fun loadForRequest(url: HttpUrl) = jar.filter {
        it.matches(url) && it.expiresAt > System.currentTimeMillis()
    }.sortedByDescending { it.path.length }

    fun cookies() = jar.toList()

    private fun request(path: String, form: FormBody? = null, login: Boolean = false): String {
        val url = (ROOT + path).toHttpUrl()
        val builder = Request.Builder().url(url)
        if (form != null) builder.post(form)
        if (path.startsWith("/mobile/")) builder.header("Authorization", "OAuth2: token")
            .header("Accept", "application/json, text/plain, */*")
        else if (form != null) builder.header("Referer", LearningSite.ETC.entry)
        http.newCall(builder.build()).execute().use { response ->
            if (login && response.code in listOf(301, 302, 303)) {
                val next = requireNotNull(url.resolve(response.header("Location").orEmpty()))
                require(next.scheme == url.scheme && next.host == url.host && next.port == url.port &&
                    next.username.isEmpty() && next.password.isEmpty() && next.encodedPath.startsWith("/mobile/"))
                response.close()
                return request(next.toString().removePrefix(ROOT))
            }
            if (path == "/meol/loginCheck.do" && response.isRedirect) return ""
            require(response.isSuccessful)
            val body = response.peekBody(2_000_001).bytes()
            require(body.size <= 2_000_000)
            return String(body, Charsets.UTF_8)
        }
    }

    class Rejected : Exception()

    suspend fun read(username: String, password: String) = withContext(Dispatchers.IO) {
        val user = username.trim()
        val pass = password.trim()
        require(user.isNotEmpty() && pass.isNotEmpty())
        fun device() = FormBody.Builder().add("deviceName", "Android").add("devicePlatform", "Android")
            .add("deviceUuid", "").add("deviceVersion", "").add("appVersion", "1.8.3").add("loginType", "")
        val start = JSONObject(request("/mobile/getSessionId.do", device().build()))
        start.optString("sessionid").takeIf { it.isNotBlank() && it != "null" }?.let { id ->
            require(id.matches(Regex("[a-zA-Z0-9._-]{1,256}")))
            val mobile = "$ROOT/mobile/".toHttpUrl()
            saveFromResponse(mobile, listOf(Cookie.Builder().hostOnlyDomain(mobile.host)
                .path("/mobile").name("JSESSIONID").value(id).secure().httpOnly().build()))
        }
        val result = JSONObject(request("/mobile/login_check.do",
            device().add("j_username", user).add("j_password", pass).build(), login = true))
        val data = result.optJSONObject("datas")
        if (result.optInt("status") != 1 || data == null ||
            (data.optString("errorMessage").isNotBlank() && !data.has("userinfo"))) throw Rejected()
        val rows = LearningSync.fetch(LearningSite.ETC) { url ->
            JSONObject(request(url.removePrefix(ROOT), FormBody.Builder().build()))
        }
        // The web session is only needed for opening course links.
        try {
            val token = Jsoup.parse(request("/meol/index.do")).selectFirst("input[name=logintoken]")
                ?.attr("value").orEmpty().ifBlank { System.currentTimeMillis().toString() }
            request("/meol/loginCheck.do", FormBody.Builder().add("logintoken", token)
                .add("IPT_LOGINUSERNAME", user).add("IPT_LOGINPASSWORD", pass).build())
        } catch (_: java.io.IOException) {
            // Web login is optional.
        } catch (_: IllegalArgumentException) {
            // An unsupported web response must not discard mobile tasks.
        }
        rows
    }

    private companion object {
        const val ROOT = "https://etcnew.sdut.edu.cn"
        val client by lazy { OkHttpClient() }
    }
}
