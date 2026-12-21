package cn.bg7qvu.sdutplus.academic.plugin

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import cn.bg7qvu.sdutplus.BuildConfig
import org.junit.Assume.assumeTrue
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PluginSchoolBindingDeviceTest : PluginSchoolBindingChecks() {
    override suspend fun verifyExtensionLogin(school: cn.bg7qvu.sdutplus.model.SchoolConfig) {
        val account = "dev:binding-${java.util.UUID.randomUUID()}"
        val adapter = cn.bg7qvu.sdutplus.academic.AcademicGatewayFactory.create(school, account) as PluginAcademicAdapter
        try {
            val login = adapter.login(cn.bg7qvu.sdutplus.academic.Credentials("synthetic", "synthetic"))
            org.junit.Assert.assertEquals(cn.bg7qvu.sdutplus.academic.AcademicStatus.SUCCESS, login.status)
            org.junit.Assert.assertEquals("synthetic", login.studentId)
            org.junit.Assert.assertEquals("1.2.1", adapter.version)
        } finally {
            adapter.clearLoginState()
            cn.bg7qvu.sdutplus.academic.AcademicGatewayFactory.invalidate(school, account)
        }
    }
    override fun testContext(): Context {
        assumeTrue(BuildConfig.UI_PREVIEW)
        return ApplicationProvider.getApplicationContext()
    }
}
