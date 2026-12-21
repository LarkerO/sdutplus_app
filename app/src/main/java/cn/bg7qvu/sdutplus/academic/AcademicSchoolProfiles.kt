package cn.bg7qvu.sdutplus.academic

import cn.bg7qvu.sdutplus.model.SchoolConfig
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** School deployment defaults, separate from reusable protocol packages. */
object AcademicSchoolProfiles {
    data class Profile(val id: String, val name: String, val system: AcademicSystem,
        val address: AcademicAddress, val loginUrl: String, val aliases: List<AcademicAddress> = emptyList(),
        val loginAliases: List<String> = emptyList(), val webLoginUrl: String? = null,
        val webVpnTargetBaseUrl: String? = null, val authPrefixes: List<String> = emptyList(),
        val matchAuthorityRoot: Boolean = true) {
        fun school() = SchoolConfig(id, name, address.domain, address.protocol).apply {
            basePath = address.basePath
            academicSystem = system.id
            if (id == "sdut") {
                scheduleGnmkdm = "N2151"
                schedulePath = "/kbcx/xskbcx_cxXsgrkb.html"
                gradesPath = "/cjcx/cjcx_cxXsgrcj.html"
            }
            allowedAcademicHosts.add(address.domain)
            (listOf(loginUrl) + listOfNotNull(webLoginUrl) + authPrefixes).forEach { authUrl ->
                authUrl.toHttpUrlOrNull()?.let { login ->
                    val authority = login.host + if (login.port == if (login.isHttps) 443 else 80) "" else ":${login.port}"
                    if (authority != address.domain && authority !in allowedAcademicHosts) allowedAcademicHosts.add(authority)
                }
            }
        }
    }
    const val SDUT_SSO = "https://jw.sdut.edu.cn/sso/ddlogin"
    val profiles = listOf(
        Profile("sdut", "山东理工大学", AcademicSystem.ZF,
            AcademicAddress("https", "jw.sdut.edu.cn", "/jwglxt"), SDUT_SSO,
            webLoginUrl = SDUT_SSO, authPrefixes = listOf("https://authserver.sdut.edu.cn/", "https://jw.sdut.edu.cn/sso/"))
    )
    fun detect(input: String): Profile? {
        val url = input.trim().let { if (it.contains("://")) it else "https://$it" }.toHttpUrlOrNull() ?: return null
        if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null || url.encodedPath.any { it in "%\\" }) return null
        return profiles.firstOrNull { p ->
            (listOf(p.address) + p.aliases).any { address ->
                val endpoint = "${address.protocol}://${address.domain}${address.basePath}".toHttpUrlOrNull()!!
                val path = withoutSession(url).encodedPath
                sameAuthority(url, endpoint) && (p.matchAuthorityRoot && path == "/" || path == address.basePath || path.startsWith(address.basePath + "/"))
            } || (listOf(p.loginUrl) + p.loginAliases).any { sameLogin(url, it.toHttpUrlOrNull()!!) }
        }
    }
    private fun withoutSession(url: HttpUrl): HttpUrl = url.newBuilder()
        .encodedPath(url.encodedPath.replace(Regex(";jsessionid=[A-Za-z0-9]+(?=/|$)"), "")).build()
    private fun sameAuthority(a: HttpUrl, b: HttpUrl) = a.scheme == b.scheme && a.host == b.host && a.port == b.port
    private fun sameLogin(actual: HttpUrl, expected: HttpUrl): Boolean {
        if (!sameAuthority(actual, expected) || withoutSession(actual).encodedPath != expected.encodedPath) return false
        if (actual.queryParameterNames != expected.queryParameterNames) return false
        return expected.queryParameterNames.all { key ->
            val values = actual.queryParameterValues(key)
            if (values.size != 1) false else if (key == "service") {
                val service = values.single()?.toHttpUrlOrNull()
                service != null && service.username.isEmpty() && service.password.isEmpty() &&
                    withoutSession(service) == expected.queryParameter(key)?.toHttpUrlOrNull()
            } else values.single() == expected.queryParameter(key)
        }
    }
}
