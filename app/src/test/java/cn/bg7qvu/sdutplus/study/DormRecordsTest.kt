package cn.bg7qvu.sdutplus.study

import cn.bg7qvu.sdutplus.manager.CasCredential
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DormRecordsTest {
    @Test fun initializesRolePaginatesAndRejectsForeignStudent() = runBlocking {
        suspend fun attempt(student: String): Pair<Result<List<DormRecord>>, List<String>> {
            val paths = mutableListOf<String>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val req = chain.request()
                paths += req.url.encodedPath.substringAfterLast('/')
                val form = req.body as FormBody
                assertEquals(1, form.size)
                assertEquals("data", form.name(0))
                val data = JSONObject(form.value(0))
                val response = when (paths.last()) {
                    "getUserRoles.do" -> """{"code":"0","data":[{"ROLEID":"fixture"}]}"""
                    "setAppRole.do" -> {
                        assertEquals("fixture", data.getString("ROLEID"))
                        """{"code":"0","data":null}"""
                    }
                    else -> {
                        assertEquals(50, data.getInt("PAGESIZE"))
                        if (data.getInt("PAGENUM") == 1) {
                            val rows = org.json.JSONArray()
                            repeat(50) { rows.put(JSONObject().put("XSBH", student).put("JCRQ", "2026-12-01")
                                .put("SSLMC", "样例楼").put("FJH", "样例房间").put("FS", "95")) }
                            JSONObject().put("code", "0").put("data", rows).toString()
                        } else """{"code":"0","data":[]}"""
                    }
                }
                Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("mock")
                    .body(response.toResponseBody()).build()
            }.build()
            val api = DormRecords(client) { _, _ -> emptyList() }
            return runCatching { api.query(CasCredential("fixture", "fake"), "fixture") { true } } to paths
        }
        val (result, paths) = attempt("fixture")
        assertEquals(50, result.getOrThrow().size)
        assertEquals("95", result.getOrThrow().first().score)
        assertEquals(listOf("getUserRoles.do", "setAppRole.do",
            "getStudentDormHygieneInfoDz.do", "getStudentDormHygieneInfoDz.do"), paths)
        assertTrue(attempt("other-fixture").first.isFailure)
    }
}
