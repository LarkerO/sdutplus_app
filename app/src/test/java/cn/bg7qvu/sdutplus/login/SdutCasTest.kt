package cn.bg7qvu.sdutplus.login

import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class SdutCasTest {
    @org.junit.Test fun labRedirectIsRestrictedToTheLabCallback() = kotlinx.coroutines.runBlocking {
        val service = "https://syjxgl.sdut.edu.cn/zxcas/"
        suspend fun attempt(target: String) = runCatching {
            val client = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                org.junit.Assert.assertEquals(service, request.url.queryParameter("service"))
                okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(302).message("mock").header("Location", target)
                    .body(okhttp3.ResponseBody.create(null, "")).build()
            }.build()
            SdutCas(client).labRedirect("fixture", "fixture") { true }
        }
        org.junit.Assert.assertTrue(attempt(service + "?ticket=sample").isSuccess)
        org.junit.Assert.assertTrue(attempt("https://example.org/?ticket=sample").isFailure)
        org.junit.Assert.assertTrue(attempt(service + "?ticket=a&ticket=b").isFailure)
    }

    @Test fun dormSessionIsIsolatedAndRejectsUnexpectedRedirects() = runBlocking {
        val home = "https://xgfw.sdut.edu.cn/xsfw/sys/swmsswsapp/*default/index.do"
        suspend fun attempt(target: String): Result<List<Cookie>> {
            val memory = MatchingMemoryCookieJar()
            var calls = 0
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val req = chain.request()
                val response = Response.Builder().protocol(Protocol.HTTP_1_1).request(req).message("mock")
                when (++calls) {
                    1 -> response.code(302).header("Location",
                        "https://authserver.sdut.edu.cn/authserver/login?service=" +
                            java.net.URLEncoder.encode(home, "UTF-8"))
                    2 -> response.code(302).header("Location", target)
                    else -> {
                        assertEquals("xgfw.sdut.edu.cn", req.url.host)
                        memory.saveFromResponse(req.url, listOf(Cookie.Builder().name("fixture").value("sample")
                            .hostOnlyDomain(req.url.host).path("/xsfw").build()))
                        response.code(200)
                    }
                }.body("".toResponseBody()).build()
            }.build()
            return runCatching { SdutCas(client, memory).dormCookies("fixture", "fake") { true } }.also {
                assertTrue(memory.loadForRequest(home.toHttpUrl()).isEmpty())
            }
        }
        assertEquals(1, attempt(home + "?ticket=sample").getOrThrow().size)
        assertTrue(attempt("https://example.org/?ticket=sample").isFailure)
        assertTrue(attempt(home + "?ticket=a&ticket=b").isFailure)
    }

    private val login = "https://authserver.sdut.edu.cn/authserver/login?service=https%3A%2F%2Fjw.sdut.edu.cn%2Fsso%2Fddlogin"
    private val jar = MatchingMemoryCookieJar()
    private val requests = mutableListOf<Request>()
    private fun attempt(first: String = login, captcha: Boolean = false, rejected: Boolean = false) = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            requests += req
            val response = Response.Builder().protocol(Protocol.HTTP_1_1).message("mock").request(req)
            fun page(html: String) = response.code(200).body(html.toResponseBody()).build()
            fun move(url: String) = response.code(302).header("Location", url).body("".toResponseBody()).build()
            when {
                requests.size == 1 -> move(first)
                req.url.encodedPath.endsWith("checkNeedCaptcha.htl") -> page("""{"isNeed":$captcha}""")
                req.method == "POST" -> if (rejected) page("登录被拦截")
                    else move("https://jw.sdut.edu.cn/sso/ddlogin?ticket=mock")
                req.url.host == "jw.sdut.edu.cn" -> {
                    jar.saveFromResponse(req.url, listOf(Cookie.Builder().name("demo").value("synthetic")
                        .hostOnlyDomain(req.url.host).path("/jwglxt").build()))
                    page("ok")
                }
                else -> page("""<input value="abcdefghijklmnop" id="pwdEncryptSalt"><input name="execution" value="sample">""")
            }
        }.build()
        runCatching { SdutCas(client, jar).academicCookie("synthetic", "fake-password") }
    }

    @Test fun sendsOneEncodedFormAndCollectsAcademicSession() {
        assertEquals("demo=synthetic", attempt().getOrThrow())
        val post = requests.single { it.method == "POST" }
        assertEquals("authserver.sdut.edu.cn", post.url.host)
        val form = post.body as FormBody
        val values = (0 until form.size).associate { form.name(it) to form.value(it) }
        assertEquals("sample", values["execution"])
        assertEquals("userNameLogin", values["cllt"])
        assertTrue(values.getValue("password").length > 64)
        assertFalse(values.getValue("password").contains("fake-password"))
    }

    @Test fun challengeStopsBeforePassword() {
        assertTrue(attempt(captcha = true).exceptionOrNull() is SdutCas.WebRequired)
        assertFalse(requests.any { it.method == "POST" })
    }

    @Test fun rejectedFormIsNeverReplayed() {
        assertTrue(attempt(rejected = true).exceptionOrNull() is SdutCas.WebRequired)
        assertEquals(1, requests.count { it.method == "POST" })
    }

    @Test fun explicitCredentialRejectionDoesNotTriggerWebFallback() = runBlocking {
        val localRequests = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            localRequests += req
            val response = Response.Builder().protocol(Protocol.HTTP_1_1).message("mock").request(req)
            when {
                localRequests.size == 1 -> response.code(302).header("Location", login).body("".toResponseBody()).build()
                req.url.encodedPath.endsWith("checkNeedCaptcha.htl") -> response.code(200).body("""{"isNeed":false}""".toResponseBody()).build()
                req.method == "POST" -> response.code(200).body("""<html><span id="showErrorTip">您提供的用户名或者密码有误</span></html>""".toResponseBody()).build()
                else -> response.code(200).body("""<input value="abcdefghijklmnop" id="pwdEncryptSalt"><input name="execution" value="sample">""".toResponseBody()).build()
            }
        }.build()
        val error = runCatching { SdutCas(client, MatchingMemoryCookieJar()).academicCookie("synthetic", "wrong-password") }.exceptionOrNull()
        assertTrue(error is SdutCas.InvalidCredentials)
    }

    @Test fun untrustedServiceIsRejectedBeforeOpeningLogin() {
        assertTrue(attempt(first = login.replace("jw.sdut.edu.cn", "example.org")).isFailure)
        assertEquals(1, requests.size)
    }
}
