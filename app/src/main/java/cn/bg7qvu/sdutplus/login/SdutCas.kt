package cn.bg7qvu.sdutplus.login

import cn.bg7qvu.sdutplus.SdutPortal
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

    private fun redirect(response: Response): HttpUrl {
        checkPage(response.isRedirect)
        val next = response.request.url.resolve(response.header("Location") ?: throw WebRequired()) ?: throw WebRequired()
        checkPage(SdutPortal.allowed(next.toString()))
        return next
    }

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
        var next = request(login).use { response ->
            if (response.isRedirect) redirect(response) else {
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
                request(login, login, form).use(::redirect)
            }
        }
        checkPage(!next.queryParameter("ticket").isNullOrBlank())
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
