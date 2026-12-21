package cn.bg7qvu.sdutplus.academic.plugin

import okhttp3.HttpUrl
import cn.bg7qvu.sdutplus.academic.AcademicRedirects

/** Preserve registered CAS service parameters while using TLS for an advertised HTTP callback. */
internal object PluginRedirects {
    fun upgradeToHttps(current: HttpUrl, next: HttpUrl, enabled: Boolean): HttpUrl =
        if (enabled && current.isHttps && !next.isHttps && next.port == 80)
            next.newBuilder().scheme("https").port(443).build()
        else AcademicRedirects.preferVerifiedHttps(current, next)
}
