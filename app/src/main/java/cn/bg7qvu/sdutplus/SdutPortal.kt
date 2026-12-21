package cn.bg7qvu.sdutplus

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object SdutPortal {
    private fun trusted(raw: String) = raw.toHttpUrlOrNull()?.takeIf {
        it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() &&
            it.host in setOf("jw.sdut.edu.cn", "authserver.sdut.edu.cn", "ehall.sdut.edu.cn")
    }

    fun allowed(raw: String) = trusted(raw) != null

    fun isAcademicPage(raw: String) = trusted(raw)?.let {
        it.host == "jw.sdut.edu.cn" && it.encodedPath.startsWith("/jwglxt/") &&
            !it.encodedPath.contains("login", ignoreCase = true)
    } == true

    fun isHome(raw: String) = isAcademicPage(raw) &&
        trusted(raw)?.encodedPath == "/jwglxt/xtgl/index_initMenu.html"
}
