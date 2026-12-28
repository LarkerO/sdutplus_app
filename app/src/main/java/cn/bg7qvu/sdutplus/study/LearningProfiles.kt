package cn.bg7qvu.sdutplus.study

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import cn.bg7qvu.sdutplus.webview.X5ProfileCookies
import java.util.UUID

/** Never reuse a retired profile, even when WebView still holds it during an exit animation. */
internal object LearningProfiles {
    private fun prefs(context: Context) = context.getSharedPreferences("learning_profiles", Context.MODE_PRIVATE)
    private fun key(account: String, site: LearningSite) = AcademicDataScope.accountPrefix(account) + site.name

    fun existing(context: Context, account: String, site: LearningSite): String? =
        prefs(context).getString(key(account, site), null)

    fun get(context: Context, account: String, site: LearningSite) = get(context, key(account, site))

    // Never reuse an HTTP session. Queue deletion even if Android kills the process.
    fun temporary(context: Context): String = ("learning-" + UUID.randomUUID()).also {
        prefs(context).edit().putBoolean("old:$it", true).apply()
    }

    fun clearSports(context: Context, account: String) = retire(context, AcademicDataScope.accountPrefix(account) + "sports")

    fun energy(context: Context, account: String) = get(context, AcademicDataScope.accountPrefix(account) + "energy")

    @Synchronized
    private fun get(context: Context, id: String): String {
        val storage = prefs(context)
        return storage.getString(id, null) ?: ("learning-" + UUID.randomUUID()).also {
            storage.edit().putString(id, it).apply()
            X5ProfileCookies.ensureProfile(context, it)
        }
    }

    @JvmStatic fun clear(context: Context, account: String) {
        retire(context, AcademicDataScope.accountPrefix(account) + "energy")
        clearSports(context, account)
        LearningSite.entries.forEach { retire(context, account, it) }
    }

    fun retire(context: Context, account: String, site: LearningSite) = retire(context, key(account, site))

    @Synchronized
    private fun retire(context: Context, id: String) {
        val storage = prefs(context)
        val name = storage.getString(id, null) ?: return
        storage.edit().remove(id).putBoolean("old:$name", true).apply()
        val app = context.applicationContext
        Handler(Looper.getMainLooper()).post { clean(app) }
    }

    fun clean(context: Context) {
        val storage = prefs(context)
        for (id in storage.all.keys.filter { it.startsWith("old:learning-") }) {
            runCatching {
                val name = id.removePrefix("old:")
                X5ProfileCookies.deleteProfile(context, name)
                if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                    val profiles = ProfileStore.getInstance()
                    if (name in profiles.allProfileNames) {
                        profiles.deleteProfile(name)
                    }
                }
                storage.edit().remove(id).apply()
            }
        }
    }
}
