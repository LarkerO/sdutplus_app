package cn.bg7qvu.sdutplus.academic

import cn.bg7qvu.sdutplus.SdutPortal
import org.junit.Assert.*
import org.junit.Test

class AcademicWebLoginCompletionTest {
    private val completion = "https://jw.sdut.edu.cn/jwglxt/xtgl/index_initMenu.html"

    @Test fun onlyTheExactTeachingHomeCompletesUnifiedLogin() {
        assertTrue(SdutPortal.isHome("$completion?xh=synthetic#home"))
        for (page in listOf(
            AcademicSchoolProfiles.SDUT_SSO,
            "https://authserver.sdut.edu.cn/authserver/login",
            completion.replace("https:", "http:"),
            completion.replace(".edu.cn/", ".edu.cn:8443/"),
            completion.replace("jw.sdut.edu.cn", "jw.sdut.edu.cn.evil.test"),
            completion.replace("https://", "https://user@"),
            "$completion/extra", "$completion;jsessionid=SYNTHETIC"
        )) assertFalse(page, SdutPortal.isHome(page))
    }

    @Test fun browserCookiesReplaceStaleValuesWithoutReplacingThePendingSession() {
        val school = AcademicSchoolProfiles.profiles.single().school()
        val session = AcademicSessionStore().session(school.id, "synthetic", school.fullBasePath)
        AcademicGatewayFactory.importBrowserCookie(school, session, "JSESSIONID=before-login; retained=synthetic")
        val epoch = session.epoch
        AcademicGatewayFactory.importBrowserCookie(school, session, "JSESSIONID=after-login; route=synthetic")
        assertEquals(epoch, session.epoch)
        assertTrue(session.cookieHeader().contains("JSESSIONID=after-login"))
        assertFalse(session.cookieHeader().contains("before-login"))
        assertTrue(session.cookieHeader().contains("retained=synthetic"))
        assertTrue(session.cookieHeader().contains("route=synthetic"))
    }
}
