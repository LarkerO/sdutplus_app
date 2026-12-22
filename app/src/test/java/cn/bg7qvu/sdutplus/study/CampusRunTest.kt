package cn.bg7qvu.sdutplus.study

import cn.bg7qvu.sdutplus.manager.CasCredential
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class CampusRunTest {
    @Test fun eitherDistanceOrCountDeterminesHighestTier() {
        assertNull(RunTotals(29, "89.99".toBigDecimal()).score(true))
        assertEquals(60, RunTotals(30, "0".toBigDecimal()).score(false))
        assertEquals(70, RunTotals(0, "100".toBigDecimal()).score(true))
        assertEquals(60, RunTotals(0, "100".toBigDecimal()).score(false))
        assertEquals(100, RunTotals(0, "150".toBigDecimal()).score(false))
        assertEquals(90, RunTotals(38, "0".toBigDecimal()).score(true))
        assertEquals(100, RunTotals(40, "0".toBigDecimal()).score(false))
    }

    @Test fun queryUsesOnlyLoginAndTwoTotalsAndRejectsMalformedTotals() = runBlocking {
        suspend fun attempt(count: String, active: Boolean = true): Pair<Result<RunTotals>, List<String>> {
            val paths = mutableListOf<String>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val req = chain.request()
                assertEquals("sports2.sdut.edu.cn", req.url.host)
                assertEquals("POST", req.method)
                assertTrue(req.url.queryParameter("sign")!!.matches(Regex("[0-9a-f]{32}")))
                paths += req.url.encodedPath
                val data = when {
                    paths.size == 1 -> """{"id":"sample","userCode":"fixture"}"""
                    paths.size == 2 -> count
                    else -> "115.25"
                }
                Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("mock")
                    .body("""{"code":1,"data":$data}""".toResponseBody()).build()
            }.build()
            return runCatching { CampusRun(client).query(CasCredential("fixture", "fake"), "fixture") { active } } to paths
        }
        val (ok, paths) = attempt("32")
        assertEquals(RunTotals(32, "115.25".toBigDecimal()), ok.getOrThrow())
        assertEquals(listOf("/api/user/login", "/api/run/getRunCnt", "/api/run/getRunLengthKm"), paths)
        assertTrue(attempt("32.1").first.isFailure)
        assertTrue(attempt("-1").first.isFailure)
        assertTrue(attempt("32", false).second.isEmpty())
    }
}
