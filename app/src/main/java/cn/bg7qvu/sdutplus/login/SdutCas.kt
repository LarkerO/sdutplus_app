package cn.bg7qvu.sdutplus.login

import cn.bg7qvu.sdutplus.SdutPortal
import cn.bg7qvu.sdutplus.study.ENERGY_LOGIN
import cn.bg7qvu.sdutplus.study.ENERGY_QUERY
import cn.bg7qvu.sdutplus.study.ENERGY_ROOT
import cn.bg7qvu.sdutplus.academic.AcademicGatewayFactory
import cn.bg7qvu.sdutplus.academic.AcademicStatus
import cn.bg7qvu.sdutplus.model.SchoolConfig
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.jsoup.Jsoup
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import okio.ByteString.Companion.toByteString

/** One attempt, with a fresh cookie jar. Never replay a password on redirects. */
internal class SdutCas(
    client: OkHttpClient = defaultClient,
    private val jar: MatchingMemoryCookieJar = MatchingMemoryCookieJar()
) {
    class WebRequired : Exception()
    class InvalidCredentials(message: String = "统一认证账号或密码不正确") : Exception(message)
    class Verified(val cookie: String, val id: String, val name: String)
    private val http = client.newBuilder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).cookieJar(jar).callTimeout(15, TimeUnit.SECONDS).build()

    private fun checkPage(ok: Boolean) { if (!ok) throw WebRequired() }

    private suspend fun request(url: HttpUrl, referrer: HttpUrl? = null, form: FormBody? = null): Response {
        currentCoroutineContext().ensureActive()
        checkPage(SdutPortal.allowed(url.toString()))
        val builder = Request.Builder().url(url).header("Accept-Language", "zh-CN,zh;q=0.9")
        if (referrer != null) builder.header("Referer", referrer.toString())
        if (form != null) builder.header("Origin", AUTH).post(form)
        else if (referrer != null) builder.header("X-Requested-With", "XMLHttpRequest")
        return http.newCall(builder.build()).execute()
    }

    private fun location(response: Response): HttpUrl {
        checkPage(response.isRedirect)
        val next = response.request.url.resolve(response.header("Location") ?: throw WebRequired()) ?: throw WebRequired()
        return next
    }

    private fun redirect(response: Response) = location(response).also { checkPage(SdutPortal.allowed(it.toString())) }

    private fun body(response: Response): String {
        checkPage(response.isSuccessful)
        val bytes = response.peekBody(1_000_001).bytes()
        checkPage(bytes.size <= 1_000_000)
        return String(bytes, Charsets.UTF_8)
    }

    internal suspend fun academicCookie(username: String, password: String): String {
        checkPage(username.isNotBlank() && password.isNotEmpty())
        val login = request(cn.bg7qvu.sdutplus.academic.AcademicSchoolProfiles.SDUT_SSO.toHttpUrl()).use(::redirect)
        checkPage(login.host == "authserver.sdut.edu.cn" && login.encodedPath == "/authserver/login")
        val service = login.queryParameterValues("service").singleOrNull() ?: throw WebRequired()
        checkPage(SdutPortal.allowed(service) && service.toHttpUrl().host == "jw.sdut.edu.cn")
        var next = authenticate(login, username, password) { true }
        checkPage(SdutPortal.allowed(next.toString()))
        val target = "https://jw.sdut.edu.cn/jwglxt/".toHttpUrl()
        repeat(8) {
            checkPage(next.host == target.host)
            request(next).use {
                if (it.isRedirect) next = redirect(it) else {
                    checkPage(it.isSuccessful)
                    val cookie = jar.cookieHeaderFor(target, target.host)
                    checkPage(cookie.isNotBlank())
                    return cookie
                }
            }
        }
        throw WebRequired()
    }

    private suspend fun authenticate(login: HttpUrl, username: String, password: String, current: () -> Boolean): HttpUrl {
        checkPage(login.host == "authserver.sdut.edu.cn" && login.encodedPath == "/authserver/login")
        val next = request(login).use { response ->
            if (response.isRedirect) location(response) else {
                val doc = Jsoup.parse(body(response))
                val salt = doc.selectFirst("#pwdEncryptSalt")?.attr("value").orEmpty()
                val execution = doc.selectFirst("input[name=execution]")?.attr("value").orEmpty()
                checkPage(salt.toByteArray().size == 16 && execution.isNotBlank())
                val captcha = "$AUTH/authserver/checkNeedCaptcha.htl".toHttpUrl().newBuilder()
                    .addQueryParameter("username", username).addQueryParameter("_", System.currentTimeMillis().toString()).build()
                val challenge = request(captcha, login).use { JSONObject(body(it)) }
                checkPage(!challenge.optBoolean("isNeed", true))
                val form = FormBody.Builder().add("username", username).add("password", encode(password, salt))
                    .add("captcha", "").add("_eventId", "submit").add("cllt", "userNameLogin")
                    .add("dllt", "generalLogin").add("lt", "").add("execution", execution).build()
                checkPage(current())
                request(login, login, form).use { postResp ->
                    if (postResp.isRedirect) location(postResp)
                    else {
                        val html = runCatching { postResp.peekBody(512_000).string() }.getOrDefault("")
                        val tip = runCatching {
                            val parsed = Jsoup.parse(html)
                            (parsed.selectFirst("#showErrorTip")?.text().orEmpty() + " " +
                                parsed.selectFirst("#msg")?.text().orEmpty()).trim()
                        }.getOrDefault("")
                        if (tip.contains("有误") || tip.contains("不正确") || tip.contains("密码错误") ||
                            tip.contains("账号或密码") || tip.contains("用户名或密码") || tip.contains("不存在")) {
                            throw InvalidCredentials(tip.ifBlank { "统一认证账号或密码不正确" })
                        }
                        throw WebRequired()
                    }
                }
            }
        }
        checkPage(!next.queryParameter("ticket").isNullOrBlank())
        return next
    }

    // Only the single-use service redirect enters the isolated lab browser.
    suspend fun labRedirect(username: String, password: String, current: () -> Boolean): String = withContext(Dispatchers.IO) {
        val service = "https://syjxgl.sdut.edu.cn/zxcas/".toHttpUrl()
        val login = "$AUTH/authserver/login".toHttpUrl().newBuilder()
            .addQueryParameter("service", service.toString()).build()
        try {
            checkPage(current() && username.isNotBlank() && password.isNotEmpty())
            val next = authenticate(login, username, password, current)
            checkPage(current() && next.queryParameterValues("ticket").size == 1 &&
                next.newBuilder().removeAllQueryParameters("ticket").build() == service)
            next.toString()
        } finally {
            jar.clear()
        }
    }

    /** Same CAS form, separate service and jar. Do not broaden academic navigation permissions. */
    suspend fun energyCookies(username: String, password: String, current: () -> Boolean): List<Cookie> = withContext(Dispatchers.IO) {
        val callback = "$ENERGY_ROOT/login_ehall.aspx?callback=stu_elc.aspx".toHttpUrl()
        val query = ENERGY_QUERY.toHttpUrl()
        suspend fun follow(url: HttpUrl): HttpUrl {
            currentCoroutineContext().ensureActive()
            checkPage(current() && url.newBuilder().query(null).build() in listOf(
                ENERGY_LOGIN.toHttpUrl().newBuilder().query(null).build(), callback.newBuilder().query(null).build()))
            return http.newCall(Request.Builder().url(url).build()).execute().use(::location)
        }
        try {
            checkPage(username.isNotBlank() && password.isNotEmpty())
            checkPage(follow(ENERGY_LOGIN.toHttpUrl()) == callback)
            val login = follow(callback)
            checkPage(login.queryParameterValues("service").singleOrNull() == callback.toString())
            val ticket = authenticate(login, username, password, current)
            checkPage(ticket.queryParameterValues("ticket").size == 1 &&
                ticket.newBuilder().removeAllQueryParameters("ticket").build() == callback)
            checkPage(follow(ticket) == callback && follow(callback) == query)
            checkPage(current() && jar.cookieHeaderFor(query, query.host).isNotBlank())
            jar.cookiesSetBy(query.host, query.port)
        } finally {
            jar.clear()
        }
    }

    /** Separate student-affairs session, never imported into the academic browser. */
    suspend fun dormCookies(username: String, password: String, current: () -> Boolean): List<Cookie> {
        val home = "https://xgfw.sdut.edu.cn/xsfw/sys/swmsswsapp/*default/index.do".toHttpUrl()
        fun allowed(url: HttpUrl) = url.isHttps && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty() &&
            ((url.host == home.host && url.encodedPath.startsWith("/xsfw/")) ||
                (url.host == "authserver.sdut.edu.cn" && url.encodedPath == "/authserver/login"))
        suspend fun get(url: HttpUrl): Response {
            currentCoroutineContext().ensureActive()
            checkPage(current() && allowed(url))
            return http.newCall(Request.Builder().url(url).build()).execute()
        }
        try {
            var next = get(home).use(::location)
            repeat(6) {
                if (next.host == "authserver.sdut.edu.cn") return@repeat
                next = get(next).use(::location)
            }
            checkPage(allowed(next) && next.host == "authserver.sdut.edu.cn")
            val service = next.queryParameterValues("service").singleOrNull()?.toHttpUrl() ?: throw WebRequired()
            checkPage(service == home)
            next = authenticate(next, username, password, current)
            checkPage(next.queryParameterValues("ticket").size == 1 &&
                next.newBuilder().removeAllQueryParameters("ticket").build() == home)
            repeat(8) {
                checkPage(next.host == home.host)
                get(next).use { response ->
                    if (response.isRedirect) next = location(response) else {
                        checkPage(response.isSuccessful && current() && jar.cookieHeaderFor(home).isNotBlank())
                        return jar.cookiesSetBy(home.host, home.port)
                    }
                }
            }
            throw WebRequired()
        } finally { jar.clear() }
    }

    suspend fun login(school: SchoolConfig, username: String, password: String, expectedId: String? = null) =
        withContext(Dispatchers.IO) {
            checkPage(AcademicGatewayFactory.supports(school))
            val key = "cas-validation-" + UUID.randomUUID()
            try {
                val cookie = academicCookie(username, password)
                AcademicGatewayFactory.importCookie(school, key, cookie)
                val identity = AcademicGatewayFactory.create(school, key).validateSession()
                checkPage(identity.status == AcademicStatus.SUCCESS && identity.studentId.isNotBlank() &&
                    (expectedId == null || identity.studentId == expectedId))
                Verified(cookie, identity.studentId, identity.studentName)
            } finally {
                AcademicGatewayFactory.invalidate(school, key)
                jar.clear()
            }
        }

    private companion object {
        const val AUTH = "https://authserver.sdut.edu.cn"
        val defaultClient by lazy { OkHttpClient() }
        val random = SecureRandom()
        const val alphabet = "ABCDEFGHJKMNPQRSTWXYZabcdefhijkmnprstwxyz2345678"
        fun noise(length: Int) = buildString { repeat(length) { append(alphabet[random.nextInt(alphabet.length)]) } }
        fun encode(password: String, salt: String): String {
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(salt.toByteArray(), "AES"), IvParameterSpec(noise(16).toByteArray()))
            return cipher.doFinal((noise(64) + password).toByteArray()).toByteString().base64()
        }
    }
}
