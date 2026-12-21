package cn.bg7qvu.sdutplus.academic

import cn.bg7qvu.sdutplus.model.SchoolConfig
import org.junit.Assert.*
import org.junit.Test

class AcademicGatewayReadinessTest {
    @Test fun onlyTheSdutNewZhengfangIdentityCanOpenAnAdapter() {
        val profile = AcademicSchoolProfiles.profiles.single()
        val school = profile.school()
        assertTrue(AcademicGatewayFactory.supports(school))
        assertEquals(AcademicSchoolProfiles.SDUT_SSO, AcademicGatewayFactory.loginUrl(school))
        for (type in AcademicSystem.entries.filter { it != AcademicSystem.ZF }) {
            assertFalse(AcademicGatewayFactory.hasSelectedAdapter(profile.school().apply { academicSystem = type.id }))
        }
        for (other in listOf(profile.school().apply { protocol = "http" },
            profile.school().apply { basePath = "/jsxsd" }, profile.school().apply { id = "unregistered" })) {
            assertFalse(AcademicGatewayFactory.supports(other))
            assertThrows(AcademicException::class.java) { AcademicGatewayFactory.createStudy(other, "test") }
        }
    }
}
