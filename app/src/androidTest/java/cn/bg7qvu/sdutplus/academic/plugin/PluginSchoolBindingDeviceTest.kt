package cn.bg7qvu.sdutplus.academic.plugin

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PluginSchoolBindingDeviceTest : PluginSchoolBindingChecks() {
    override fun testContext(): Context = ApplicationProvider.getApplicationContext()
}
