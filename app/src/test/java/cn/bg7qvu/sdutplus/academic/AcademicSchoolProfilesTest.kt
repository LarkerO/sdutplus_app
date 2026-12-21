package cn.bg7qvu.sdutplus.academic

import cn.bg7qvu.sdutplus.academic.plugin.GenericAcademicProtocols
import org.junit.Assert.*
import org.junit.Test

class AcademicSchoolProfilesTest {
    @Test fun onlyUniversityPortalAndAcademicRootResolveToSdut() {
        val profile = AcademicSchoolProfiles.profiles.single()
        assertEquals("sdut", profile.id)
        assertEquals(profile, AcademicSchoolProfiles.detect("https://jw.sdut.edu.cn/jwglxt/"))
        assertEquals(profile, AcademicSchoolProfiles.detect("https://jw.sdut.edu.cn:443/sso/ddlogin"))
        assertNull(AcademicSchoolProfiles.detect("https://jw.sdut.edu.cn.example.org/jwglxt"))
        assertNull(AcademicSchoolProfiles.detect("https://user@jw.sdut.edu.cn/jwglxt"))
        assertNull(AcademicSchoolProfiles.detect("http://jw.sdut.edu.cn/jwglxt"))
    }

    @Test fun authenticationRulesDoNotAllowCourseMutation() {
        val school = AcademicSchoolProfiles.profiles.single().school()
        assertEquals(AcademicSystem.ZF.id, school.academicSystem)
        assertTrue("authserver.sdut.edu.cn" in school.allowedAcademicHosts)
        val rules = GenericAcademicProtocols.network(school)
        for (i in 0 until rules.length()) {
            val rule = rules.getJSONObject(i)
            assertFalse(rule.getJSONArray("purposes").toString().contains("mutation"))
            if (rule.getString("origin") != school.baseUrl) {
                assertEquals("https://authserver.sdut.edu.cn", rule.getString("origin"))
                assertEquals("""["auth"]""", rule.getJSONArray("purposes").toString())
            }
        }
    }
}
