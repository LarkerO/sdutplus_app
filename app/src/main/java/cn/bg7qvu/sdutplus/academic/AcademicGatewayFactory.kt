package cn.bg7qvu.sdutplus.academic

import cn.bg7qvu.sdutplus.model.SchoolConfig
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import cn.bg7qvu.sdutplus.academic.plugin.AcademicProviderRegistry

object AcademicGatewayFactory {
    private val sessions = AcademicSessionStore()

    /** Borrow only an existing login; plugins cannot create or select its account. */
    internal fun sharedSession(school: SchoolConfig, accountStorageKey: String): AcademicSession? =
        sessions.existing(school.id, accountStorageKey, school.fullBasePath)

    fun supports(school: SchoolConfig): Boolean = school.id == "sdut" &&
        school.fullBasePath.trimEnd('/') == "https://jw.sdut.edu.cn/jwglxt" &&
        school.academicSystem == AcademicSystem.ZF.id

    fun hasSelectedAdapter(school: SchoolConfig): Boolean = supports(school)

    suspend fun detect(school: SchoolConfig, accountStorageKey: String): AcademicSystem? =
        AcademicSystem.ZF.takeIf { supports(school) }

    fun create(school: SchoolConfig, accountStorageKey: String): AcademicProtocolAdapter {
        if (!supports(school)) throw AcademicException(AcademicStatus.UNSUPPORTED, "仅支持山东理工大学新正方教务系统")
        AcademicProviderRegistry.prepareBuiltinSchool(school)
        val session = sessions.session(school.id, accountStorageKey, school.getFullBasePath())
        AcademicProviderRegistry.adapter(school, session)?.let { return it }
        throw AcademicException(AcademicStatus.UNSUPPORTED, "内置新正方组件加载失败，请检查安装包")
    }

    internal fun createBuiltin(school: SchoolConfig, session: AcademicSession): AcademicProtocolAdapter {
        AcademicProviderRegistry.builtinAdapter(school, session)?.let { return it }
        throw AcademicException(AcademicStatus.UNSUPPORTED, "本校暂无可用的预装教务协议插件")
    }

    fun createStudy(school: SchoolConfig, accountStorageKey: String): AcademicStudyAdapter {
        if (!supports(school)) throw AcademicException(AcademicStatus.UNSUPPORTED, "仅支持山东理工大学新正方教务系统")
        AcademicProviderRegistry.prepareBuiltinSchool(school)
        val session = sessions.session(school.id, accountStorageKey, school.fullBasePath)
        return AcademicStudyReader(school, session, AcademicHttpTransport(school, session))
    }

    fun invalidate(school: SchoolConfig, accountStorageKey: String) {
        sessions.invalidate(school.id, accountStorageKey)
    }

    /** Import the configured school's Cookie header from the login browser. */
    fun importCookie(school: SchoolConfig, accountStorageKey: String, header: String, replace: Boolean = true, username: String = "") {
        val session = if (replace && !cn.bg7qvu.sdutplus.login.PasswordLoginGatewayFactory.usesPluginAuthentication(school)) sessions.replace(school.id, accountStorageKey, school.fullBasePath)
            else sessions.session(school.id, accountStorageKey, school.fullBasePath)
        if (username.isNotBlank()) session.username = username
        if (!replace && session.cookieHeader().isNotBlank()) return
        importBrowserCookie(school, session, header)
    }

    /** Merge completed browser login cookies without replacing the adapter's pending continuation. */
    internal fun importBrowserCookie(school: SchoolConfig, session: AcademicSession, header: String) {
        val url = school.getFullBasePath().trimEnd('/').toHttpUrlOrNull() ?: return
        val parsed = header.split(';').mapNotNull { part ->
            val separator = part.indexOf('=')
            if (separator <= 0) return@mapNotNull null
            runCatching { Cookie.Builder().name(part.substring(0, separator).trim())
                .value(part.substring(separator + 1).trim()).hostOnlyDomain(url.host).path(url.encodedPath.trimEnd('/').ifBlank { "/" })
                .apply { if (url.isHttps) secure() }.build() }.getOrNull()
        }
        session.cookies.saveFromResponse(url, parsed)
    }

    fun accountKey(school: SchoolConfig, username: String): String =
        (school.id + "::" + username.trim()).replace(Regex("[^A-Za-z0-9_.-]"), "_")

    fun loginUrl(school: SchoolConfig): String = AcademicSchoolProfiles.SDUT_SSO

    fun detectAndApply(school: SchoolConfig, html: String): AcademicSystem? =
        AcademicSystem.ZF.takeIf { supports(school) }
}
