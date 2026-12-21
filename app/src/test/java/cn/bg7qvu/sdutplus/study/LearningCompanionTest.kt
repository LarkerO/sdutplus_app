package cn.bg7qvu.sdutplus.study

import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class LearningCompanionTest {
    private fun session(reply: (Request) -> String): CompanionSession {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val result = reply(request)
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("mock")
            if (result.startsWith("redirect:")) response.code(302).header("Location", result.removePrefix("redirect:"))
            else response.code(200)
            response.body(result.toResponseBody()).build()
        }.build()
        return CompanionSession(client)
    }

    @Test fun mobileLoginRedirectAndSeparateWebLogin() = runBlocking {
        val paths = mutableListOf<String>()
        val session = session { request ->
            val path = request.url.encodedPath
            paths += path
            if (path.startsWith("/mobile/")) assertEquals("OAuth2: token", request.header("Authorization"))
            val form = request.body as? FormBody
            fun value(name: String) = requireNotNull(form).run { value((0 until size).first { name(it) == name }) }
            when (path) {
                "/mobile/getSessionId.do" -> {
                    assertEquals("1.8.3", value("appVersion"))
                    """{"sessionid":"synthetic"}"""
                }
                "/mobile/login_check.do" -> {
                    assertEquals("sample", value("j_username"))
                    assertEquals("demo", value("j_password"))
                    "redirect:loginSuccess.do"
                }
                "/mobile/loginSuccess.do" -> {
                    assertEquals("GET", request.method)
                    """{"status":1,"datas":{"userinfo":{}}}"""
                }
                "/mobile/stuUnDoTestTaskList.do" -> """{"status":1,"datas":{"testList":[{"title":"模拟测试"}]}}"""
                "/meol/index.do" -> "<input value='mock' name='logintoken'>"
                "/meol/loginCheck.do" -> {
                    assertEquals("mock", value("logintoken"))
                    assertEquals("sample", value("IPT_LOGINUSERNAME"))
                    "redirect:/meol/personal.do"
                }
                else -> """{"status":1,"datas":{"hwtList":[]}}"""
            }
        }
        assertEquals("模拟测试", session.read(" sample ", "demo").single().title)
        assertEquals(8, paths.size)
        assertEquals("JSESSIONID", session.cookies().single().name)
        assertTrue(session.loadForRequest(LearningSite.ETC.entry.toHttpUrl()).isEmpty())
    }

    @Test fun rejectedLoginDoesNotRetryOrReadLists() = runBlocking {
        var calls = 0
        val session = session {
            when (++calls) {
                1 -> "{}"
                2 -> "redirect:loginFailed.do"
                else -> """{"status":2,"datas":{"errorMessage":"模拟失败"}}"""
            }
        }
        assertTrue(runCatching { session.read("sample", "demo") }.exceptionOrNull() is CompanionSession.Rejected)
        assertEquals(3, calls)
    }

    @Test fun refusesExternalLoginRedirect() = runBlocking {
        var calls = 0
        val session = session { if (++calls == 1) "{}" else "redirect:https://example.org/mobile/loginSuccess.do" }
        assertTrue(runCatching { session.read("sample", "demo") }.isFailure)
        assertEquals(2, calls)
    }
}
