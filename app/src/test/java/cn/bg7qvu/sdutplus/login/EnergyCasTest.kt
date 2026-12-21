package cn.bg7qvu.sdutplus.login

import cn.bg7qvu.sdutplus.study.*
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class EnergyCasTest {
    private val callback = "$ENERGY_ROOT/login_ehall.aspx?callback=stu_elc.aspx"
    private val service = "https://authserver.sdut.edu.cn/authserver/login?service=https%3a%2f%2fhqfw.sdut.edu.cn%2flogin_ehall.aspx%3fcallback%3dstu_elc.aspx"
    private val requests = mutableListOf<Request>()
    private val jar = MatchingMemoryCookieJar()
    private fun attempt(captcha: Boolean = false, login: String = service, returnTo: String = callback,
                        switchAccount: Boolean = false) = runBlocking {
        var current = true
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            requests += req
            val response = Response.Builder().request(req).protocol(Protocol.HTTP_1_1).message("mock")
            fun page(html: String) = response.code(200).body(html.toResponseBody()).build()
            fun move(url: String) = response.code(302).header("Location", url).body("".toResponseBody()).build()
            when {
                req.url.toString() == ENERGY_LOGIN -> move("/login_ehall.aspx?callback=stu_elc.aspx")
                req.url.toString() == callback -> if (requests.size == 2) move(login) else move("/stu_elc.aspx")
                req.url.encodedPath.endsWith("checkNeedCaptcha.htl") -> {
                    if (switchAccount) current = false
                    page("""{"isNeed":$captcha}""")
                }
                req.method == "POST" -> move("$returnTo&ticket=sample")
                req.url.queryParameter("ticket") != null -> {
                    jar.saveFromResponse(req.url, listOf(Cookie.Builder().name("mock").value("sample")
                        .domain("sdut.edu.cn").path("/").httpOnly().build()))
                    move(callback)
                }
                else -> {
                    jar.saveFromResponse(req.url, listOf(Cookie.Builder().name("auth").value("sample")
                        .hostOnlyDomain(req.url.host).build()))
                    page("""<input id="pwdEncryptSalt" value="abcdefghijklmnop"><input name="execution" value="demo">""")
                }
            }
        }.build()
        runCatching { SdutCas(client, jar).energyCookies("synthetic", "fake-password") { current } }
    }

    @Test fun completesBothCallbacksAndScopesCookiesToHqfw() {
        val cookie = attempt().getOrThrow().single()
        assertEquals("mock", cookie.name)
        val header = CookieForEnergy.header(cookie)
        assertTrue(header.contains("secure", true) && header.contains("httponly", true))
        assertFalse(header.contains("domain", true))
        assertTrue(jar.cookiesSetBy("hqfw.sdut.edu.cn", 443).isEmpty())
        assertEquals("authserver.sdut.edu.cn", requests.single { it.method == "POST" }.url.host)
        assertEquals(callback, requests.last().url.toString())
        assertFalse(requests.any { it.url.host == "jw.sdut.edu.cn" })
    }

    @Test fun noPostAfterAccountSwitch() {
        assertTrue(attempt(switchAccount = true).isFailure)
        assertFalse(requests.any { it.method == "POST" })
    }

    @Test fun captchaStopsBeforeSubmitting() {
        assertTrue(attempt(captcha = true).isFailure)
        assertFalse(requests.any { it.method == "POST" })
    }

    @Test fun differentServiceIsRejectedBeforeCredentials() {
        assertTrue(attempt(login = service.replace("hqfw", "other")).isFailure)
        assertEquals(2, requests.size)
    }

    @Test fun neverFollowsUnexpectedTicketRedirect() {
        assertTrue(attempt(returnTo = callback.replace("hqfw", "other")).isFailure)
        assertEquals("POST", requests.last().method)
    }
}
