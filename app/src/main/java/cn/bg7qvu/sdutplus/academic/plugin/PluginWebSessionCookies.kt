package cn.bg7qvu.sdutplus.academic.plugin

import android.content.Context
import android.os.Looper
import cn.bg7qvu.sdutplus.academic.AcademicSession
import cn.bg7qvu.sdutplus.webview.X5ProfileCookies
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/** Web profiles and native-only login both remain scoped to the service account.
 * Cookie values stay in the host and are never returned through the JS bridge. */
object PluginWebSessionCookies {
    fun jar(app: Context, pkg: PluginPackage, session: AcademicSession, active: () -> Boolean): CookieJar {
        val prefix = "service:${pkg.manifest.id}:"
        if (!session.key.schoolId.startsWith(prefix)) return session.cookies
        val accounts = PluginServiceAccounts(app)
        val serverId = session.key.schoolId.removePrefix(prefix)
        val server = accounts.server(pkg, serverId)
        if (server.getString("authentication") != "web") return session.cookies
        val origin = server.getString("origin")
        val additionalOrigins = PluginJson.strings(server.optJSONArray("cookieOrigins")).toSet()
        val current = { active() && accounts.current(pkg, session) }
        if (PluginEmbeddedBrowser.enabled(pkg, serverId)) {
            return ScopedWebCookieJar(origin, current,
                { url -> PluginEmbeddedBrowser.cookie(app, pkg, session, current, "read", url) },
                { url, cookie -> PluginEmbeddedBrowser.cookie(app, pkg, session, current, "write", url, cookie); Unit }, additionalOrigins)
        }
        fun <T> main(block: () -> T): T = if (Looper.myLooper() == Looper.getMainLooper()) block()
            else runBlocking { withContext(Dispatchers.Main) { block() } }
        val legacyProfile by lazy { accounts.profile(pkg, serverId, session.key.accountKey) }
        fun legacy() = PluginLegacyWebSessions.enabled(app, legacyProfile)
        if (legacy()) {
            return ScopedWebCookieJar(origin, current,
                { url -> PluginLegacyWebSessions.header(app, pkg, legacyProfile, additionalOrigins + origin, current, url) },
                { url, value -> PluginLegacyWebSessions.set(app, pkg, legacyProfile, additionalOrigins + origin, current, url, value) },
                additionalOrigins)
        }
        fun <T> access(block: (String) -> T): T = main {
            synchronized(PluginServiceAccounts.lock) {
                if (!current()) throw PluginException(PluginErrorCode.STALE_CONTEXT, "服务账号已改变")
                val profileName = profileName(app, pkg, session, active)
                block(profileName)
            }
        }
        return ScopedWebCookieJar(origin, current,
            { url -> access { name -> X5ProfileCookies.getCookie(app, name, url).orEmpty() } },
            { url, cookie -> access { name -> X5ProfileCookies.setCookie(app, name, url, cookie); X5ProfileCookies.flush() } }, additionalOrigins)
    }

    internal fun profileName(app: Context, pkg: PluginPackage, session: AcademicSession, active: () -> Boolean): String =
        synchronized(PluginServiceAccounts.lock) {
            val accounts = PluginServiceAccounts(app)
            val serverId = session.key.schoolId.removePrefix("service:${pkg.manifest.id}:")
            val current = { active() && accounts.current(pkg, session) }
            if (!current()) throw PluginException(PluginErrorCode.STALE_CONTEXT, "服务账号已改变")
            val server = accounts.server(pkg, serverId)
            val name = accounts.profile(pkg, serverId, session.key.accountKey)
            if (PluginLegacyWebSessions.enabled(app, name))
                throw PluginException(PluginErrorCode.UNSUPPORTED, "此账号使用兼容网页会话。请退出此服务账号并重新登录，再启用脚本。")
            X5ProfileCookies.ensureProfile(app, name)
            val native = NativeWebCookieStore(NativePluginVault(app,
                PluginStorageScope.session(session, pkg.manifest.id, !pkg.official)),
                PluginJson.strings(server.optJSONArray("cookieOrigins")).toSet() + server.getString("origin"), current)
            native.migrate({ url, cookie -> X5ProfileCookies.setCookie(app, name, url, cookie) }, X5ProfileCookies::flush)
            name
        }
}

/** Testable boundary: exact origin, exact request path, live account, no shared jar. */
internal class ScopedWebCookieJar(
    origin: String, private val active: () -> Boolean,
    private val read: (String) -> String, private val write: (String, String) -> Unit,
    additionalOrigins: Set<String> = emptySet()
) : CookieJar {
    private val gates = (additionalOrigins + origin).map(::PluginWebGate)
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        if (!active()) throw PluginException(PluginErrorCode.STALE_CONTEXT, "服务账号已改变")
        if (gates.none { it.owns(url.toString()) }) return emptyList()
        val header = read(url.toString())
        if (header.length > 32768) throw PluginException(PluginErrorCode.RESOURCE_LIMIT, "服务会话过大")
        return header.split(';').mapNotNull { item ->
            Cookie.parse(url, item.trim() + "; Path=" + url.encodedPath + if (url.isHttps) "; Secure" else "")
        }
    }
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!active() || gates.none { it.owns(url.toString()) }) return
        cookies.forEach { if (active()) write(url.toString(), it.toString()) }
    }
}
