package cn.bg7qvu.sdutplus.study

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import java.util.UUID

/** Never reuse a retired profile, even when WebView still holds it during an exit animation. */
internal object LearningProfiles {
    private fun prefs(context: Context) = context.getSharedPreferences("learning_profiles", Context.MODE_PRIVATE)
    private fun key(account: String, site: LearningSite) = AcademicDataScope.accountPrefix(account) + site.name

    fun existing(context: Context, account: String, site: LearningSite): String? =
        prefs(context).getString(key(account, site), null)

    @Synchronized
    fun get(context: Context, account: String, site: LearningSite): String {
        val storage = prefs(context)
        val id = key(account, site)
        return storage.getString(id, null) ?: ("learning-" + UUID.randomUUID()).also {
            storage.edit().putString(id, it).apply()
        }
    }

    @JvmStatic fun clear(context: Context, account: String) {
        LearningSite.entries.forEach { retire(context, account, it) }
    }

    @Synchronized
    fun retire(context: Context, account: String, site: LearningSite) {
        val storage = prefs(context)
        val id = key(account, site)
        val name = storage.getString(id, null) ?: return
        storage.edit().remove(id).putBoolean("old:$name", true).apply()
        val app = context.applicationContext
        Handler(Looper.getMainLooper()).post { clean(app) }
    }

    fun clean(context: Context) {
        val storage = prefs(context)
        for (id in storage.all.keys.filter { it.startsWith("old:learning-") }) {
            runCatching {
                if (!WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) return
                val profiles = ProfileStore.getInstance()
                val name = id.removePrefix("old:")
                if (name !in profiles.allProfileNames || profiles.deleteProfile(name)) storage.edit().remove(id).apply()
            }
        }
    }
}
