package cn.bg7qvu.sdutplus.manager

import android.content.Context
import android.content.SharedPreferences

enum class StartupPage(val route: String, val label: String) {
    Schedule("schedule", "课表"),
    Tasks("tasks", "待办"),
    Grades("grades", "成绩"),
    Services("services", "功能"),
    Settings("settings", "设置");

    companion object {
        fun decode(value: String?): StartupPage = entries.firstOrNull { it.route == value } ?: Schedule
    }
}

/** Legacy built-in preference, read only during migration to the page registry. */
class StartupPagePreferences(private val preferences: SharedPreferences) {
    fun readExplicit(): StartupPage? = runCatching {
        val value = preferences.getString(KEY, null)
        StartupPage.entries.firstOrNull { it.route == value }
    }.getOrNull()

    companion object {
        private const val KEY = "startup_page"
        fun from(context: Context) = StartupPagePreferences(context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE))
    }
}
