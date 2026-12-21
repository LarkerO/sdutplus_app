package cn.bg7qvu.sdutplus.academic.plugin

import android.content.Context
import cn.bg7qvu.sdutplus.academic.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** Exercise the packaged SDUT login and native reader without contacting the school. */
abstract class PluginSchoolBindingChecks {
    protected abstract fun testContext(): Context
    private val school = AcademicSchoolProfiles.profiles.single().school()

    @Before fun initialize() {
        AcademicProviderRegistry.initialize(testContext())
    }

    @Test fun studyUsesTheSessionEstablishedByBundledZhengfang() {
        val account = "fixture:study"
        try {
            val login = AcademicGatewayFactory.create(school, account) as PluginAcademicAdapter
            assertEquals("org.zf.protocol.zf", login.pinned.manifest.id)
            assertTrue(login.pinned.bundled)
            assertTrue("auth.validate" in login.pinned.manifest.capabilities)
            AcademicGatewayFactory.importCookie(school, account, "JSESSIONID=synthetic")
            assertTrue(AcademicGatewayFactory.createStudy(school, account) is AcademicStudyReader)
            assertSame(login.session, AcademicGatewayFactory.sharedSession(school, account))
            assertEquals("https://jw.sdut.edu.cn/jwglxt", login.session.baseUrl.trimEnd('/'))
            assertTrue(login.session.cookieHeader().contains("JSESSIONID=synthetic"))
        } finally {
            AcademicGatewayFactory.invalidate(school, account)
        }
    }

    @Test fun invalidatingOneAccountDoesNotClearTheOtherAccount() {
        val first = "fixture:first"
        val second = "fixture:second"
        try {
            AcademicGatewayFactory.importCookie(school, first, "JSESSIONID=one")
            AcademicGatewayFactory.importCookie(school, second, "JSESSIONID=two")
            val retired = AcademicGatewayFactory.sharedSession(school, first)!!
            val active = AcademicGatewayFactory.sharedSession(school, second)!!
            assertNotSame(retired, active)
            assertEquals("JSESSIONID=one", retired.cookieHeader())
            AcademicGatewayFactory.invalidate(school, first)
            assertTrue(retired.cookieHeader().isEmpty())
            assertEquals("JSESSIONID=two", active.cookieHeader())
            assertSame(active, AcademicGatewayFactory.sharedSession(school, second))
        } finally {
            AcademicGatewayFactory.invalidate(school, first)
            AcademicGatewayFactory.invalidate(school, second)
        }
    }

    @Test fun changedSchoolOrEndpointCannotUseTheBundledLoginOrReader() {
        for (invalid in listOf(
            AcademicSchoolProfiles.profiles.single().school().apply { domain = "jw.sdut.edu.cn.example.org" },
            AcademicSchoolProfiles.profiles.single().school().apply { basePath = "/other" },
            AcademicSchoolProfiles.profiles.single().school().apply { academicSystem = "zf_old" }
        )) {
            assertNull(AcademicProviderRegistry.resolve(invalid))
            for (operation in listOf<() -> Any>(
                { AcademicGatewayFactory.create(invalid, "fixture") },
                { AcademicGatewayFactory.createStudy(invalid, "fixture") }
            )) {
                val error = assertThrows(AcademicException::class.java) { operation() }
                assertEquals(AcademicStatus.UNSUPPORTED, error.status)
            }
        }
    }
}
