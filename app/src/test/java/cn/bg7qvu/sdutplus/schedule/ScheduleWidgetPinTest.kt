package cn.bg7qvu.sdutplus.schedule

import android.app.Application
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Bundle
import cn.bg7qvu.sdutplus.ui.system.GlassToaster
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAppWidgetManager

@Implements(AppWidgetManager::class)
class SchedulePinManager : ShadowAppWidgetManager() {
    var provider: ComponentName? = null
    var callback: PendingIntent? = null
    @Implementation override fun requestPinAppWidget(provider: ComponentName, extras: Bundle?, successCallback: PendingIntent?): Boolean {
        this.provider = provider
        callback = successCallback
        return true
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class, shadows = [SchedulePinManager::class])
class ScheduleWidgetPinTest {
    @Test fun pinRequestsCarryAnExplicitRefreshCallbackAndDoNotClaimAlreadyAdded() {
        val app = RuntimeEnvironment.getApplication() as Application
        val manager = AppWidgetManager.getInstance(app)
        shadowOf(manager).setRequestPinAppWidgetSupported(true)
        val shadow = Shadow.extract<SchedulePinManager>(manager)
        for (style in ScheduleWidgetStyle.entries) {
            ScheduleWidgetUpdater.requestPin(app, style)
            assertEquals(ComponentName(app, style.provider), shadow.provider)
            val callback = requireNotNull(shadow.callback)
            assertTrue(callback.isImmutable)
            assertEquals(ComponentName(app, style.provider), shadowOf(callback).savedIntent.component)
            assertEquals(ScheduleWidgetUpdater.ACTION_REFRESH, shadowOf(callback).savedIntent.action)
            assertTrue(requireNotNull(GlassToaster.current.value).message.contains("确认添加"))
        }
    }
    @Test fun unsupportedLaunchersGetManualInstructions() {
        val app = RuntimeEnvironment.getApplication() as Application
        shadowOf(AppWidgetManager.getInstance(app)).setRequestPinAppWidgetSupported(false)
        ScheduleWidgetUpdater.requestPin(app)
        assertTrue(requireNotNull(GlassToaster.current.value).message.contains("长按桌面"))
    }
}
