package cn.bg7qvu.sdutplus.lysoft

/**
 * Domain and protocol models mirroring the Mobile Campus (掌上理工) protocol entities
 * (`SchoolEntity`, `UserEntity`, `YDAPPInfo`, `AppBean`).
 */
data class CampusConfig(
    val baseUrl: String = DEFAULT_BASE_URL,
    val mobileApi: String = DEFAULT_MOBILE_API,
    val schoolId: String = DEFAULT_SCHOOL_ID,
    val clientVersion: String = DEFAULT_CLIENT_VERSION,
    val androidVersionCode: Int = DEFAULT_ANDROID_VERSION_CODE,
    val appType: String = "ydxy",
    val userAuthType: String = "YDXY",
    val deviceId: String = "0123456789abcdef",
    val imei: String = "",
    val deviceModel: String = "Android",
    val deviceVersion: String = "14",
    val userAgent: String = "Dalvik/2.1.0 (Linux; U; Android 14; Android Build/UP1A.231005.007)",
    val latitude: String = "",
    val longitude: String = "",
    val timeoutSeconds: Int = 30,
    val verifyTls: Boolean = true,
    val recordClickOnOpen: Boolean = false
) {
    fun normalizedBaseUrl(): String = baseUrl.trim().trimEnd('/')
    fun normalizedMobileApi(): String = mobileApi.trim().trim('/').ifEmpty { DEFAULT_MOBILE_API }
    fun normalizedSchoolId(): String = schoolId.trim()
    fun normalizedClientVersion(): String = normalizeVersionName(clientVersion)
    fun normalizedDeviceModel(): String = normalizeDeviceField(deviceModel)
    fun normalizedDeviceVersion(): String = normalizeDeviceField(deviceVersion)
    fun effectiveImei(): String = imei.trim().ifEmpty { deviceId.trim() }

    companion object {
        const val DEFAULT_BASE_URL = "http://mcp.sdut.edu.cn:8080"
        const val DEFAULT_MOBILE_API = "mobileapi_ydxy"
        const val DEFAULT_SCHOOL_ID = "SDLG"
        const val DEFAULT_CLIENT_VERSION = "3.2.0"
        const val DEFAULT_ANDROID_VERSION_CODE = 62

        fun normalizeVersionName(versionName: String): String {
            val value = versionName.trim().replace(' ', '_')
            val pos = value.indexOf('_')
            return if (pos >= 0 && pos + 1 < value.length) {
                value.substring(pos + 1)
            } else {
                value
            }
        }

        fun normalizeDeviceField(value: String): String =
            value.trim().replace(' ', '_')
    }
}

data class HandshakeResult(
    val aesKeyBase64: String,
    val onlyCode: String,
    val publicKeyBase64: String
)

data class PassTips(
    val accountTip: String = "请输入学号或工号",
    val passwordTip: String = "请使用网上服务大厅密码登录",
    val passTipBanner: String = "",
    val forgetPassTitle: String = "",
    val forgetPassUrl: String = "",
    val smsLoginEnabled: Boolean = false,
    val smsLoginTip: String = "",
    val touristsLoginEnabled: Boolean = false,
    val rawJson: String = ""
)

data class UserSession(
    val userId: String = "",
    val userName: String = "",
    val userType: String = "",
    val schoolId: String = "",
    val lyyd3SchoolId: String = "",
    val sessionKey: String = "",
    val deptName: String = "",
    val phone: String = "",
    val headIcon: String = "",
    val hasPhone: Boolean = true,
    val rawMap: Map<String, Any?> = emptyMap(),
    val rawJson: String = ""
) {
    val isLoggedIn: Boolean
        get() = sessionKey.isNotBlank()
}

data class TokenSnapshot(
    val plainApiToken: String,
    val encryptedApiToken: String,
    val plainWebToken: String,
    val encryptedWebToken: String
)

data class LightAppGroup(
    val groupId: String,
    val groupName: String,
    val apps: List<LightAppItem>
)

data class LightAppItem(
    val yyid: String,
    val name: String,
    val lx: String,
    val url: String,
    val iconUrl: String,
    val groupName: String = "",
    val independentPackageName: String = "",
    val independentDownloadUrl: String = "",
    val rawJson: String = ""
) {
    val lxBadge: String
        get() = when (lx) {
            "2" -> "LX=2 跳板单点"
            "4" -> "LX=4 H5应用"
            "6" -> "LX=6 校内H5"
            "8" -> "LX=8 参数单点"
            "15" -> "LX=15 外部链接"
            "7" -> "LX=7 微信小程序"
            "5" -> "LX=5 独立APK"
            "1" -> "LX=1 原生模块"
            else -> "LX=$lx"
        }

    val isWebOpenable: Boolean
        get() = lx in setOf("2", "4", "6", "8", "15")
}

enum class JumpMode(val wireName: String, val label: String) {
    SPRINGBOARD("springboard", "跳板单点 (LX=2)"),
    H5("h5", "H5 轻应用 (LX=4/6)"),
    QUERY_SSO("query_sso", "URL 参数单点 (LX=8)"),
    EXTERNAL_URL("external_url", "外部浏览器 (LX=15)"),
    WECHAT_MINI_PROGRAM("wechat_miniprogram", "微信小程序 (LX=7)"),
    INDEPENDENT_APP("independent_app", "独立 App (LX=5)"),
    NATIVE_OR_OTHER("native_or_other", "原生模块 (LX=1/其他)")
}

data class LightAppInterceptInfo(
    val type: String,
    val detail: String,
    val wxAppId: String = "",
    val wxUserName: String = ""
)

data class LightAppJumpPackage(
    val yyid: String,
    val name: String,
    val lx: String,
    val mode: JumpMode,
    val url: String,
    val headers: Map<String, String>,
    val cookies: Map<String, String>,
    val cookieOnlyLoad: Boolean = false,
    val skipCookieInjection: Boolean = false,
    val webViewUaSuffix: String = ";lyydxy",
    val intercept: LightAppInterceptInfo? = null,
    val app: LightAppItem
)

data class HttpRedirectHop(
    val hopIndex: Int,
    val method: String,
    val url: String,
    val statusCode: Int,
    val requestHeaders: Map<String, String>,
    val responseHeaders: Map<String, List<String>>,
    val location: String? = null
)

data class HttpTraceEntry(
    val id: Long,
    val timeIso: String,
    val durationMs: Long,
    val method: String,
    val url: String,
    val effectiveUrl: String,
    val statusCode: Int,
    val requestHeaders: Map<String, String>,
    val requestBodyWire: String?,
    val requestPlainNote: String?,
    val responseHeaders: Map<String, List<String>>,
    val responseBodyWire: String,
    val responsePlainPreview: String?,
    val redirectHops: List<HttpRedirectHop> = emptyList(),
    val errorMessage: String? = null
)

data class SpringboardProbeResult(
    val initialUrl: String,
    val finalUrl: String,
    val finalStatusCode: Int,
    val pageTitle: String,
    val metaRefreshTarget: String?,
    val detectedSsoFormAction: String?,
    val bodySnippet: String,
    val hops: List<HttpRedirectHop>,
    val cookiesSnapshot: List<String>
)

enum class CustomRequestMode(val wireName: String, val description: String) {
    STANDARD("standard", "standard：协商 AES 加密请求与响应"),
    USER_AUTH("userauth", "userauth：静态 AES Key + 明文 JSON"),
    USER_AUTH_FORM("userauth_form", "userauth_form：静态 Key + Form 表单"),
    PLAIN_HEADER("plain_header", "plain_header：明文 Token 头 + 明文 GET")
}

class LysoftApiException(
    val apiCode: String,
    val apiMessage: String,
    val payload: Any? = null
) : RuntimeException("[$apiCode] ${apiMessage.ifBlank { "接口返回异常" }}")
