package cn.bg7qvu.sdutplus.academic.plugin

import android.content.Context
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = android.app.Application::class)
class PluginSchoolBindingTest : PluginSchoolBindingChecks() {
    override fun testContext(): Context = RuntimeEnvironment.getApplication()
}
