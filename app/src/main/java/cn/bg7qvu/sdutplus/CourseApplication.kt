package cn.bg7qvu.sdutplus

import android.app.Application
import cn.bg7qvu.sdutplus.manager.AppearanceSettingsManager
import cn.bg7qvu.sdutplus.manager.AppThemeCoordinator
import cn.bg7qvu.sdutplus.ui.system.GlassRuntimeGuard

class CourseApplication : Application() {
    private var mainProcess = false
    override fun onCreate() {
        super.onCreate()
        // Isolated plugin UIDs must never initialize application storage or providers.
        if (android.os.Process.myUid() != applicationInfo.uid) return
        val processName = if (android.os.Build.VERSION.SDK_INT >= 28) getProcessName() else {
            runCatching { java.io.File("/proc/self/cmdline").inputStream().use {
                val bytes = ByteArray(256)
                val count = it.read(bytes)
                String(bytes, 0, count.coerceAtLeast(0)).substringBefore('\u0000')
            } }.getOrNull()
        }
        cn.bg7qvu.sdutplus.webview.OfflineX5Engine.initialize(this, processName)
        if (processName == packageName) {
            mainProcess = true
            cn.bg7qvu.sdutplus.diagnostics.AppDiagnostics.install(this)
            cn.bg7qvu.sdutplus.academic.plugin.AcademicProviderRegistry.initialize(this)
            cn.bg7qvu.sdutplus.academic.plugin.PluginPages.initialize(this)
            GlassRuntimeGuard.initialize(this)
            AppearanceSettingsManager.initialize(this)
            AppThemeCoordinator.initialize(this)
            cn.bg7qvu.sdutplus.schedule.ScheduleReminderScheduler.get(this).start(this)
            cn.bg7qvu.sdutplus.study.LearningDeadlines.start(this)
            cn.bg7qvu.sdutplus.schedule.ClassQuietManager.get(this).start(this)
            cn.bg7qvu.sdutplus.schedule.ScheduleWidgetUpdater.start(this)
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (mainProcess) {
            AppThemeCoordinator.configurationChanged()
            cn.bg7qvu.sdutplus.schedule.ScheduleWidgetUpdater.update(this)
        }
    }
}
