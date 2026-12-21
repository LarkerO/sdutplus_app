package cn.bg7qvu.sdutplus.login

import cn.bg7qvu.sdutplus.academic.AcademicPasswordLoginGateway
import cn.bg7qvu.sdutplus.academic.AcademicSchoolProfiles
import org.junit.Assert.*
import org.junit.Test

class PasswordLoginGatewayFactoryTest {
    @Test fun onlySdutCanStartPasswordLogin() {
        val school = AcademicSchoolProfiles.profiles.single().school()
        assertTrue(PasswordLoginGatewayFactory.create(school) is AcademicPasswordLoginGateway)
        school.domain = "example.org"
        assertThrows(IllegalArgumentException::class.java) { PasswordLoginGatewayFactory.create(school) }
    }
}
