package cn.bg7qvu.sdutplus.academic

import cn.bg7qvu.sdutplus.SdutPortal
import cn.bg7qvu.sdutplus.ui.screen.sportsUrl
import cn.bg7qvu.sdutplus.academic.plugin.PluginPageRegistry
import cn.bg7qvu.sdutplus.schedule.ScheduleWeeks
import cn.bg7qvu.sdutplus.schedule.SdutCalendar
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class SdutStudyTest {
    private val school = AcademicSchoolProfiles.profiles.single().school()

    @Test fun packagedProtocolBindsOnlyNewZhengfang() {
        val packages = cn.bg7qvu.sdutplus.academic.plugin.BundledAcademicProviders.load {
            java.io.File("src/main/assets", it).readBytes()
        }
        assertEquals(setOf("org.zf.protocol.zf"), packages.keys)
        val bound = cn.bg7qvu.sdutplus.academic.plugin.GenericAcademicProtocols.bind(packages.values.single(), school)
        assertTrue("auth.validate" in bound.manifest.capabilities)
        assertFalse(AcademicGatewayFactory.supports(school.apply { domain = "example.org" }))
    }

    @Test fun gradesAndExamsUseSchoolFields() {
        val grade = AcademicStudyParser.jsonGrades(
            """{"items":[{"kcmc":"大学英语","bfzcj":87,"jd":3.7,"xf":2,"xnm":2026,"xqm":3}]}"""
        ).single()
        assertEquals("87", grade.score)
        assertEquals("2026-2027-1", grade.term)
        val exam = AcademicStudyParser.jsonExams(
            """{"items":[{"kcmc":"高数","kssj":"2027-01-08(08:30-10:30)","cdmc":"3-101","zwh":"25"}]}"""
        ).single()
        assertEquals("25", exam.seat)
        assertEquals("3-101", exam.location)
    }

    @Test fun portalAndNavigationAreSchoolOnly() {
        assertEquals("sdut", school.id)
        assertTrue(AcademicGatewayFactory.supports(school))
        assertEquals("https://jw.sdut.edu.cn/sso/ddlogin", AcademicGatewayFactory.loginUrl(school))
        assertTrue(SdutPortal.allowed("https://authserver.sdut.edu.cn/authserver/login"))
        assertFalse(SdutPortal.allowed("https://jw.sdut.edu.cn.example.org/"))
        assertFalse(SdutPortal.allowed("http://jw.sdut.edu.cn/"))
        assertFalse(SdutPortal.isAcademicPage("https://jw.sdut.edu.cn/jwglxt/xtgl/login_slogin.html"))
        assertTrue(SdutPortal.isHome("https://jw.sdut.edu.cn:443/jwglxt/xtgl/index_initMenu.html?xh=1"))
        val tabs = listOf("app.schedule", "app.tasks", "app.grades", "app.services", "app.settings")
        assertEquals(tabs, PluginPageRegistry().pinned())
        val four = org.json.JSONObject().put("pinned", org.json.JSONArray(tabs - "app.services"))
        assertEquals(tabs, PluginPageRegistry(four).pinned())
        val previous = org.json.JSONObject().put("pinned", org.json.JSONArray(tabs - "app.services" - "app.tasks"))
        assertEquals(tabs, PluginPageRegistry(previous).pinned())
        assertEquals("2026-08-31", SdutCalendar.firstMonday("2026-2027-1"))
    }

    @Test fun sportsOriginRequiresExplicitHttpChoice() {
        assertTrue(sportsUrl("https://tcenter.sdut.edu.cn/#/login"))
        assertFalse(sportsUrl("https://tcenter.sdut.edu.cn.example.org/"))
        assertFalse(sportsUrl("https://tcenter.sdut.edu.cn:8080/"))
        assertFalse(sportsUrl("http://tcenter.sdut.edu.cn/"))
        assertTrue(sportsUrl("http://tcenter.sdut.edu.cn/", "http://tcenter.sdut.edu.cn"))
    }

    @Test fun personalScheduleUsesCorrectMenuAndTerm() = runBlocking {
        val session = AcademicSessionStore().session(school.id, "fixture", school.fullBasePath)
        val calls = mutableListOf<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            calls.add(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"kbList":[{"kcmc":"高等数学","jc":"第3-4节","xqj":"2","zcd":"1-3周，6-10周(双)","xqmc":"西校区","cdmc":"3-101"}]}""".toResponseBody()).build()
        }.build()
        val reader = AcademicStudyReader(school, session, AcademicHttpTransport(school, session, client))
        reader.catalog()
        val row = reader.schedule(AcademicTerm("2026-2027-2")).single()
        assertEquals("西校区 3-101", row.location)
        assertEquals(3 to 4, row.startPeriod to row.endPeriod)
        assertEquals(setOf(1, 2, 3, 6, 8, 10), ScheduleWeeks.parse(row.weeks).weeks)
        val req = calls.single()
        assertEquals("https://jw.sdut.edu.cn/jwglxt/kbcx/xskbcx_cxXsgrkb.html?gnmkdm=N2151", req.url.toString())
        assertEquals("XMLHttpRequest", req.header("X-Requested-With"))
        assertEquals("xnm=2026&xqm=12&kzlx=ck&xsdm=", Buffer().also { req.body!!.writeTo(it) }.readUtf8())
    }

    @Test fun expiredSessionDoesNotReplayAQueryOrReturnAnEmptySchedule() = runBlocking {
        for (status in listOf(302, 901, 200)) {
            val session = AcademicSessionStore().session(school.id, "fixture", school.fullBasePath)
            var calls = 0
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                calls++
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status).message("expired")
                    .header("Location", "https://authserver.sdut.edu.cn/authserver/login")
                    .body("<html>用户登录</html>".toResponseBody()).build()
            }.build()
            val reader = AcademicStudyReader(school, session, AcademicHttpTransport(school, session, client))
            val failure = runCatching { reader.schedule(AcademicTerm("2026-2027-1")) }.exceptionOrNull()
            assertEquals(AcademicStatus.SESSION_EXPIRED, (failure as AcademicException).status)
            assertEquals(1, calls)
        }
    }

    @Test fun rejectBrokenPayloadButAllowAuthoritativeEmptySchedule() {
        assertTrue(AcademicStudyReader.sdutSchedule("""{"kbList":[]}""").isEmpty())
        listOf("<html>login</html>", "{}", """{"success":false,"kbList":[]}""",
            """{"kbList":[{"kcmc":"英语","xqj":2,"jcs":"1-2","zcd":"待定"}]}""").forEach {
            assertThrows(AcademicException::class.java) { AcademicStudyReader.sdutSchedule(it) }
        }
    }
}
