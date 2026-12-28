package cn.bg7qvu.sdutplus.lysoft

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.jsoup.Jsoup
import java.net.URLEncoder
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * 1:1 Kotlin + OkHttp3 + Gson + Jsoup port of the SDUT Mobile Campus (掌上理工) protocol:
 * - RSA + AES-128-ECB asym/key handshake (`/open/security/asym/key`)
 * - 5-field API `Access-Token` & 4-field WebView `Access-Token`
 * - Pre-login tips (`/open/common/getPassTips`) & password login (`/open/auth/login`)
 * - Automatic `0006` expired-key re-handshake retry
 * - Encrypted light-app list (`/api/app/list`), systemSwitch, app click report
 * - Exact `X5LightActivity` + `AppRouterUtils` light-app jump builder
 * - Jsoup-powered springboard redirect chain probe & custom API request support
 */
class LysoftClient(
    initialConfig: CampusConfig = CampusConfig(),
    val cookieStore: PersistentCookieStore = PersistentCookieStore()
) {
    val gson: Gson = GsonBuilder().disableHtmlEscaping().create()
    private val prettyGson: Gson = GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create()

    @Volatile
    var config: CampusConfig = initialConfig
        private set

    @Volatile
    var aesKeyBase64: String? = null

    @Volatile
    var onlyCode: String? = null

    @Volatile
    var user: UserSession = UserSession()

    @Volatile
    var systemSwitch: Map<String, Any?> = emptyMap()

    private val traceIdSeq = AtomicLong(1L)
    private val traceLock = Any()
    private val traceEntries = ArrayDeque<HttpTraceEntry>()

    @Volatile
    private var cachedHttpClient: OkHttpClient? = null

    @Volatile
    private var cachedHttpKey: Pair<Int, Boolean>? = null

    val isLoggedIn: Boolean
        get() = user.isLoggedIn

    val hasSecurityContext: Boolean
        get() = !aesKeyBase64.isNullOrBlank() && !onlyCode.isNullOrBlank()

    fun updateConfig(newConfig: CampusConfig): Boolean {
        val old = config
        val serverChanged = old.normalizedBaseUrl() != newConfig.normalizedBaseUrl() ||
            old.normalizedMobileApi() != newConfig.normalizedMobileApi() ||
            old.normalizedSchoolId() != newConfig.normalizedSchoolId()
        config = newConfig
        if (serverChanged) {
            aesKeyBase64 = null
            onlyCode = null
            user = UserSession()
            systemSwitch = emptyMap()
            cookieStore.clear()
        }
        return serverChanged
    }

    fun resetSession() {
        aesKeyBase64 = null
        onlyCode = null
        user = UserSession()
        systemSwitch = emptyMap()
        cookieStore.clear()
    }

    fun clearTrace() {
        synchronized(traceLock) {
            traceEntries.clear()
        }
    }

    fun getTraceLog(): List<HttpTraceEntry> = synchronized(traceLock) {
        traceEntries.toList()
    }

    fun apiPath(suffix: String): String =
        "/${config.normalizedMobileApi()}/${suffix.trimStart('/')}"

    fun resolveUrl(pathOrUrl: String): String {
        val trimmed = pathOrUrl.trim()
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return trimmed
        }
        return "${config.normalizedBaseUrl()}/${trimmed.trimStart('/')}"
    }

    fun buildPlainAccessToken(
        includeClientVersion: Boolean = true,
        targetUser: UserSession = user
    ): String {
        val map = LinkedHashMap<String, String>()
        if (includeClientVersion) {
            map["clientVersion"] = config.normalizedClientVersion()
        }
        map["sessionKey"] = targetUser.sessionKey
        map["userId"] = targetUser.userId
        map["userType"] = targetUser.userType
        map["xxdm"] = targetUser.schoolId
        return gson.toJson(map)
    }

    fun apiAccessToken(): String {
        ensureSecurityContext()
        return LysoftCrypto.aesEncryptBase64(buildPlainAccessToken(true), aesKeyBase64.orEmpty())
    }

    fun webAccessToken(): String {
        ensureSecurityContext()
        return LysoftCrypto.aesEncryptBase64(buildPlainAccessToken(false), aesKeyBase64.orEmpty())
    }

    fun tokenSnapshotOrNull(): TokenSnapshot? {
        val key = aesKeyBase64?.takeIf { it.isNotBlank() } ?: return null
        val plainApi = buildPlainAccessToken(true)
        val plainWeb = buildPlainAccessToken(false)
        return TokenSnapshot(
            plainApiToken = plainApi,
            encryptedApiToken = LysoftCrypto.aesEncryptBase64(plainApi, key),
            plainWebToken = plainWeb,
            encryptedWebToken = LysoftCrypto.aesEncryptBase64(plainWeb, key)
        )
    }

    fun buildWebViewUserAgent(baseWebViewUa: String): String {
        var ua = baseWebViewUa
        if (!ua.contains(";lyydxy")) {
            ua += ";lyydxy"
        }
        if (config.normalizedSchoolId() == "JHYS" && !ua.contains(";hbjhart")) {
            ua += ";hbjhart"
        }
        return ua
    }

    fun ensureSecurityContext() {
        if (hasSecurityContext) return
        bootstrapSecurityKey()
    }

    fun bootstrapSecurityKey(): HandshakeResult {
        val url = resolveUrl(apiPath("/open/security/asym/key"))
        val sk = LysoftCrypto.generateAesKeyBase64()

        val pubEnvelope = executeEnvelopeRequest(
            method = "GET",
            url = url,
            headers = linkedMapOf("Asym-Key" to "public"),
            wireBody = null,
            plainRequestNote = "Handshake Step 1: GET RSA public key"
        )
        val publicKey = extractStringScalar(pubEnvelope.data, "asym public key")

        val plainJson = gson.toJson(mapOf("sk" to sk))
        val rsaBody = LysoftCrypto.rsaEncryptChunksBase64(plainJson, publicKey)

        val keyEnvelope = executeEnvelopeRequest(
            method = "POST",
            url = url,
            headers = linkedMapOf(
                "Asym-Key" to "private",
                "Content-Type" to "text/plain"
            ),
            wireBody = rsaBody,
            plainRequestNote = "RSA(UTF-8): $plainJson",
            decryptKeyForTrace = sk
        )
        val cipherOnlyCode = extractStringScalar(keyEnvelope.data, "onlyCode ciphertext")
        val negotiatedOnlyCode = LysoftCrypto.aesDecryptBase64(cipherOnlyCode, sk).trim()
        if (negotiatedOnlyCode.isEmpty()) {
            throw IllegalStateException("密钥握手返回的 onlyCode 为空")
        }

        aesKeyBase64 = sk
        onlyCode = negotiatedOnlyCode
        return HandshakeResult(
            aesKeyBase64 = sk,
            onlyCode = negotiatedOnlyCode,
            publicKeyBase64 = publicKey
        )
    }

    fun getPassTips(requireHandshake: Boolean = true): PassTips {
        val dataElement = plainHeaderGetElement(
            pathOrUrl = apiPath("/open/common/getPassTips"),
            query = emptyMap(),
            requireHandshake = requireHandshake
        )
        val obj = dataElement?.takeIf { it.isJsonObject }?.asJsonObject ?: JsonObject()
        val rawForget = obj.optString("lyyd3_forget_pass")
        val forgetParts = rawForget.split(';', limit = 2)
        val forgetTitle = if (forgetParts.size == 2) forgetParts[0].trim() else ""
        val forgetUrl = if (forgetParts.size == 2) forgetParts[1].trim() else rawForget.takeIf { it.startsWith("http") }.orEmpty()

        return PassTips(
            accountTip = obj.optString("lyyd3_account_tip").ifBlank { "请输入学号或工号" },
            passwordTip = obj.optString("lyyd3_password_tip").ifBlank { "请使用网上服务大厅密码登录" },
            passTipBanner = obj.optString("lyyd3_pass_tip"),
            forgetPassTitle = forgetTitle,
            forgetPassUrl = forgetUrl,
            smsLoginEnabled = obj.optString("lyyd3_sms_login") == "1",
            smsLoginTip = obj.optString("lyyd_sms_login_tip"),
            touristsLoginEnabled = obj.optString("is_tourists_login") == "1",
            rawJson = prettyGson.toJson(obj)
        )
    }

    fun login(userId: String, password: String): UserSession {
        val schoolCode = config.normalizedSchoolId()
        require(schoolCode.isNotEmpty()) { "请先配置学校代码 schoolId（如 SDLG）" }
        ensureSecurityContext()

        val cleanUser = userId.trim { it <= '\u0020' }
        val cleanPass = password.trim { it <= '\u0020' }
        require(cleanUser.isNotEmpty() && cleanPass.isNotEmpty()) { "请输入学号/工号和密码" }

        user = UserSession()

        val bodyMap = LinkedHashMap<String, String>().apply {
            putAll(buildCommonLoginBody())
            put("passw", cleanPass)
            put("schoolId", schoolCode)
            put("userId", cleanUser)
        }
        val plainBody = gson.toJson(bodyMap)
        val maskedTraceMap = LinkedHashMap(bodyMap).apply { put("passw", "******") }

        val dataElement = standardRequestElement(
            method = "POST",
            pathOrUrl = apiPath("/open/auth/login"),
            query = emptyMap(),
            plainBody = plainBody,
            includeAccessToken = true,
            encryptedResponse = true,
            plainRequestTraceOverride = gson.toJson(maskedTraceMap)
        )
        val obj = dataElement?.takeIf { it.isJsonObject }?.asJsonObject
            ?: throw IllegalStateException("登录响应格式异常：未返回 UserEntity 对象")

        val mapType = object : TypeToken<Map<String, Any?>>() {}.type
        val rawMap: Map<String, Any?> = gson.fromJson(obj, mapType) ?: emptyMap()

        val parsedUser = UserSession(
            userId = obj.optString("userId").ifBlank { cleanUser },
            userName = obj.optString("userName"),
            userType = obj.optString("userType"),
            schoolId = obj.optString("schoolId"),
            lyyd3SchoolId = obj.optString("lyyd3_school_id"),
            sessionKey = obj.optString("session_key"),
            deptName = obj.optString("department").ifBlank { obj.optString("bm") }.ifBlank { obj.optString("xy") },
            phone = obj.optString("mobileNo").ifBlank { obj.optString("phone") }.ifBlank { obj.optString("sjhm") },
            headIcon = obj.optString("headIcon"),
            hasPhone = obj.optBoolean("hasPhone", defaultValue = true),
            rawMap = rawMap,
            rawJson = prettyGson.toJson(obj)
        )
        user = parsedUser
        return parsedUser
    }

    fun getAppGroups(type: String = "1"): List<LightAppGroup> {
        check(isLoggedIn) { "请先登录获取有效 session_key 后再拉取轻应用列表" }
        val dataElement = standardRequestElement(
            method = "GET",
            pathOrUrl = apiPath("/api/app/list"),
            query = linkedMapOf(
                "zdlx" to "3",
                "khdbb" to config.normalizedClientVersion(),
                "type" to type
            ),
            plainBody = null,
            includeAccessToken = true,
            encryptedResponse = true
        )
        return parseAppGroups(dataElement)
    }

    fun getLightApps(type: String = "1"): List<LightAppItem> =
        getAppGroups(type).flatMap { it.apps }

    fun fetchSystemSwitch(): Map<String, Any?> {
        val el = standardRequestElement(
            method = "GET",
            pathOrUrl = apiPath("/api/systemSwitch/getInfo"),
            query = emptyMap(),
            plainBody = null,
            includeAccessToken = true,
            encryptedResponse = true
        )
        val mapType = object : TypeToken<Map<String, Any?>>() {}.type
        val parsed: Map<String, Any?> = if (el != null && el.isJsonObject) {
            gson.fromJson(el, mapType) ?: emptyMap()
        } else {
            emptyMap()
        }
        systemSwitch = parsed
        return parsed
    }

    fun recordAppClick(app: LightAppItem) {
        if (!isLoggedIn) return
        val body = gson.toJson(
            linkedMapOf(
                "yyid" to app.yyid,
                "yymc" to app.name,
                "userName" to user.userName
            )
        )
        standardRequestElement(
            method = "POST",
            pathOrUrl = apiPath("/api/app/app/sendAppClickInfo"),
            query = emptyMap(),
            plainBody = body,
            includeAccessToken = true,
            encryptedResponse = true
        )
    }

    fun buildLightAppJump(app: LightAppItem): LightAppJumpPackage {
        check(isLoggedIn) { "请先登录后再生成轻应用跳转信息" }
        ensureSecurityContext()

        val yyid = app.yyid
        val lx = app.lx
        val rawUrl = app.url.trim()
        val currentOnlyCode = onlyCode.orEmpty()

        val headerToken = if (yyid == "unifyTodo") {
            LysoftCrypto.aesEncryptBase64(buildPlainAccessToken(false), LysoftCrypto.STATIC_AES_KEY_B64)
        } else {
            webAccessToken()
        }
        val cookieToken = webAccessToken()

        val headers = LinkedHashMap<String, String>().apply {
            put("Access-Token", headerToken)
            put("Unique-Code", currentOnlyCode)
            if (yyid == "unifyTodo") {
                put("userAuthType", config.userAuthType.ifBlank { "YDXY" })
            }
        }
        val cookies = linkedMapOf(
            "accessToken" to cookieToken,
            "uniqueCode" to currentOnlyCode
        )
        val uaSuffix = if (config.normalizedSchoolId() == "JHYS") ";lyydxy;hbjhart" else ";lyydxy"
        val intercept = detectLightAppIntercept(app)

        return when (lx) {
            "2" -> {
                val encodedYyid = URLEncoder.encode(yyid, "UTF-8").replace("+", "%20")
                val springboardUrl = "${resolveUrl(apiPath("/api/lapp/springboard"))}?yyid=$encodedYyid"
                LightAppJumpPackage(
                    yyid = yyid,
                    name = app.name,
                    lx = lx,
                    mode = JumpMode.SPRINGBOARD,
                    url = springboardUrl,
                    headers = headers,
                    cookies = emptyMap(),
                    webViewUaSuffix = uaSuffix,
                    intercept = intercept,
                    app = app
                )
            }

            "4", "6" -> {
                val resolvedUrl = if (lx == "6" && rawUrl.isNotEmpty() && !rawUrl.startsWith("http", ignoreCase = true)) {
                    "${config.normalizedBaseUrl()}/${rawUrl.trimStart('/')}"
                } else {
                    rawUrl
                }
                val cookieOnly = yyid == "leavingSchool" || yyid == "leavingTask"
                val skipCookies = yyid == "YiClassroom"
                LightAppJumpPackage(
                    yyid = yyid,
                    name = app.name,
                    lx = lx,
                    mode = JumpMode.H5,
                    url = resolvedUrl,
                    headers = if (cookieOnly) emptyMap() else headers,
                    cookies = if (skipCookies) emptyMap() else cookies,
                    cookieOnlyLoad = cookieOnly,
                    skipCookieInjection = skipCookies,
                    webViewUaSuffix = uaSuffix,
                    intercept = intercept,
                    app = app
                )
            }

            "8" -> {
                val encodedToken = URLEncoder.encode(headerToken, "UTF-8")
                val sep = if (rawUrl.contains('?')) "&" else "?"
                val jumpUrl = if (rawUrl.isNotEmpty()) {
                    "${rawUrl}${sep}accessToken=$encodedToken&uniqueCode=$currentOnlyCode&yyid=$yyid"
                } else {
                    rawUrl
                }
                LightAppJumpPackage(
                    yyid = yyid,
                    name = app.name,
                    lx = lx,
                    mode = JumpMode.QUERY_SSO,
                    url = jumpUrl,
                    headers = headers,
                    cookies = emptyMap(),
                    webViewUaSuffix = uaSuffix,
                    intercept = intercept,
                    app = app
                )
            }

            "15" -> LightAppJumpPackage(
                yyid = yyid,
                name = app.name,
                lx = lx,
                mode = JumpMode.EXTERNAL_URL,
                url = rawUrl,
                headers = emptyMap(),
                cookies = emptyMap(),
                webViewUaSuffix = uaSuffix,
                intercept = intercept,
                app = app
            )

            "7" -> LightAppJumpPackage(
                yyid = yyid,
                name = app.name,
                lx = lx,
                mode = JumpMode.WECHAT_MINI_PROGRAM,
                url = rawUrl,
                headers = emptyMap(),
                cookies = emptyMap(),
                webViewUaSuffix = uaSuffix,
                intercept = parseMiniProgramIntercept(rawUrl) ?: intercept,
                app = app
            )

            "5" -> LightAppJumpPackage(
                yyid = yyid,
                name = app.name,
                lx = lx,
                mode = JumpMode.INDEPENDENT_APP,
                url = app.independentDownloadUrl.ifBlank { rawUrl },
                headers = emptyMap(),
                cookies = emptyMap(),
                webViewUaSuffix = uaSuffix,
                intercept = intercept,
                app = app
            )

            else -> LightAppJumpPackage(
                yyid = yyid,
                name = app.name,
                lx = lx,
                mode = JumpMode.NATIVE_OR_OTHER,
                url = rawUrl,
                headers = emptyMap(),
                cookies = emptyMap(),
                webViewUaSuffix = uaSuffix,
                intercept = intercept,
                app = app
            )
        }
    }

    fun probeLightAppJump(jump: LightAppJumpPackage): SpringboardProbeResult {
        require(jump.url.startsWith("http://", ignoreCase = true) || jump.url.startsWith("https://", ignoreCase = true)) {
            "该应用无有效 HTTP(S) 跳转地址：${jump.url.ifBlank { "(空)" }}"
        }
        val client = getOrCreateHttpClient()
        val ua = buildWebViewUserAgent(
            "Mozilla/5.0 (Linux; Android ${config.deviceVersion.ifBlank { "14" }}; ${config.deviceModel.ifBlank { "Android" }}) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
        )

        if (!jump.skipCookieInjection && jump.cookies.isNotEmpty()) {
            jump.url.toHttpUrlOrNull()?.let { targetHttpUrl ->
                val syntheticCookies = jump.cookies.mapNotNull { (k, v) ->
                    runCatching {
                        okhttp3.Cookie.Builder()
                            .name(k)
                            .value(v)
                            .hostOnlyDomain(targetHttpUrl.host)
                            .path("/")
                            .build()
                    }.getOrNull()
                }
                cookieStore.saveFromResponse(targetHttpUrl, syntheticCookies)
            }
        }

        val startedMs = System.currentTimeMillis()
        var currentUrl = jump.url
        val hops = mutableListOf<HttpRedirectHop>()
        var finalStatus = 0
        var finalBody = ""
        var finalRespHeaders: Map<String, List<String>> = emptyMap()
        var firstHopReqHeaders: Map<String, String> = emptyMap()

        for (hopIndex in 0..8) {
            val reqBuilder = Request.Builder()
                .url(currentUrl)
                .get()
                .header("User-Agent", ua)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")

            if (hopIndex == 0 && !jump.cookieOnlyLoad) {
                for ((k, v) in jump.headers) {
                    reqBuilder.header(k, v)
                }
            }

            val req = reqBuilder.build()
            client.newCall(req).execute().use { resp ->
                finalStatus = resp.code
                val wireReqHeaders = resp.networkResponse?.request?.headers?.toSingleValueMap()
                    ?: req.headers.toSingleValueMap()
                if (hopIndex == 0) {
                    firstHopReqHeaders = wireReqHeaders
                }
                finalRespHeaders = resp.headers.toMultimap()
                val location = resp.header("Location")

                hops += HttpRedirectHop(
                    hopIndex = hopIndex,
                    method = "GET",
                    url = currentUrl,
                    statusCode = resp.code,
                    requestHeaders = wireReqHeaders,
                    responseHeaders = finalRespHeaders,
                    location = location
                )

                if (resp.code in intArrayOf(301, 302, 303, 307, 308) && !location.isNullOrBlank() && hopIndex < 8) {
                    val resolved = req.url.resolve(location)?.toString() ?: location
                    currentUrl = resolved
                } else {
                    finalBody = resp.body?.string().orEmpty()
                    recordTrace(
                        startedMs = startedMs,
                        method = "GET",
                        url = jump.url,
                        effectiveUrl = currentUrl,
                        statusCode = finalStatus,
                        requestHeaders = firstHopReqHeaders,
                        requestBodyWire = null,
                        requestPlainNote = "WebView 跳板预检 (${jump.mode.wireName}, yyid=${jump.yyid})",
                        responseHeaders = finalRespHeaders,
                        responseBodyWire = finalBody.take(4000),
                        responsePlainPreview = "最终落点: $currentUrl (共 ${hops.size} 跳)",
                        hops = hops
                    )
                    return parseProbeHtmlWithJsoup(
                        initialUrl = jump.url,
                        finalUrl = currentUrl,
                        finalStatusCode = finalStatus,
                        html = finalBody,
                        hops = hops
                    )
                }
            }
        }

        return parseProbeHtmlWithJsoup(
            initialUrl = jump.url,
            finalUrl = currentUrl,
            finalStatusCode = finalStatus,
            html = finalBody,
            hops = hops
        )
    }

    fun sendCustomRequest(
        mode: CustomRequestMode,
        method: String,
        pathOrUrl: String,
        queryMap: Map<String, String> = emptyMap(),
        bodyText: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        includeAccessToken: Boolean = true
    ): String {
        val upperMethod = method.trim().uppercase()
        val element: JsonElement? = when (mode) {
            CustomRequestMode.STANDARD -> {
                ensureSecurityContext()
                standardRequestElement(
                    method = upperMethod,
                    pathOrUrl = pathOrUrl,
                    query = queryMap,
                    plainBody = bodyText?.takeIf { it.isNotBlank() },
                    includeAccessToken = includeAccessToken,
                    encryptedResponse = true,
                    extraHeaders = extraHeaders
                )
            }

            CustomRequestMode.USER_AUTH -> {
                ensureSecurityContext()
                userAuthRequestElement(
                    method = upperMethod,
                    pathOrUrl = pathOrUrl,
                    query = queryMap,
                    plainBody = bodyText,
                    extraHeaders = extraHeaders,
                    formFields = null
                )
            }

            CustomRequestMode.USER_AUTH_FORM -> {
                ensureSecurityContext()
                val fields: Map<String, String> = if (!bodyText.isNullOrBlank()) {
                    val mapType = object : TypeToken<Map<String, String>>() {}.type
                    gson.fromJson(bodyText, mapType) ?: emptyMap()
                } else {
                    emptyMap()
                }
                userAuthRequestElement(
                    method = "POST",
                    pathOrUrl = pathOrUrl,
                    query = queryMap,
                    plainBody = null,
                    extraHeaders = extraHeaders,
                    formFields = fields
                )
            }

            CustomRequestMode.PLAIN_HEADER -> {
                plainHeaderGetElement(
                    pathOrUrl = pathOrUrl,
                    query = queryMap,
                    requireHandshake = includeAccessToken,
                    extraHeaders = extraHeaders
                )
            }
        }
        return if (element == null || element.isJsonNull) {
            "null"
        } else if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
            element.asString
        } else {
            prettyGson.toJson(element)
        }
    }

    private fun standardRequestElement(
        method: String,
        pathOrUrl: String,
        query: Map<String, String>,
        plainBody: String?,
        includeAccessToken: Boolean,
        encryptedResponse: Boolean,
        extraHeaders: Map<String, String> = emptyMap(),
        plainRequestTraceOverride: String? = null
    ): JsonElement? {
        if (extraHeaders.keys.any { it.equals("userAuthType", ignoreCase = true) }) {
            return userAuthRequestElement(method, pathOrUrl, query, plainBody, extraHeaders, formFields = null)
        }

        var retriesLeft = 1
        while (true) {
            ensureSecurityContext()
            val key = aesKeyBase64.orEmpty()
            val upperMethod = method.uppercase()

            val baseResolved = resolveUrl(pathOrUrl)
            val finalUrl = if (upperMethod == "GET" && query.isNotEmpty()) {
                val queryJson = gson.toJson(query)
                val cipherData = LysoftCrypto.aesEncryptBase64(queryJson, key)
                baseResolved.toHttpUrl().newBuilder()
                    .addQueryParameter("data", cipherData)
                    .build()
                    .toString()
            } else {
                appendPlainQuery(baseResolved, query)
            }

            val headers = LinkedHashMap<String, String>().apply {
                put("Unique-Code", onlyCode.orEmpty())
                put("AppType", config.appType.ifBlank { "ydxy" })
                if (includeAccessToken) {
                    put("Access-Token", LysoftCrypto.aesEncryptBase64(buildPlainAccessToken(true), key))
                }
            }

            var wireBody: String? = null
            if (!plainBody.isNullOrEmpty() && upperMethod != "GET") {
                wireBody = LysoftCrypto.aesEncryptBase64(plainBody, key)
                headers["Content-Type"] = "text/plain"
            }
            headers.putAll(extraHeaders)

            val plainNote = buildString {
                if (upperMethod == "GET" && query.isNotEmpty()) {
                    append("GET query(plain): ").append(gson.toJson(query))
                }
                val bodyNote = plainRequestTraceOverride ?: plainBody
                if (!bodyNote.isNullOrEmpty()) {
                    if (isNotEmpty()) append('\n')
                    append("BODY(plain): ").append(bodyNote)
                }
            }.ifBlank { null }

            val envelope = executeEnvelopeRequest(
                method = upperMethod,
                url = finalUrl,
                headers = headers,
                wireBody = wireBody,
                plainRequestNote = plainNote,
                decryptKeyForTrace = if (encryptedResponse) key else null
            )

            if (envelope.code != "0") {
                if (envelope.code == "0006" && retriesLeft > 0) {
                    retriesLeft--
                    aesKeyBase64 = null
                    onlyCode = null
                    bootstrapSecurityKey()
                    continue
                }
                throw LysoftApiException(envelope.code, envelope.msg, envelope.data?.toString())
            }

            return decodeEnvelopeData(envelope.data, if (encryptedResponse) key else null)
        }
    }

    private fun userAuthRequestElement(
        method: String,
        pathOrUrl: String,
        query: Map<String, String>,
        plainBody: String?,
        extraHeaders: Map<String, String>,
        formFields: Map<String, String>?
    ): JsonElement? {
        val upperMethod = method.uppercase()
        val key = LysoftCrypto.STATIC_AES_KEY_B64

        val baseResolved = resolveUrl(pathOrUrl)
        val finalUrl = if (upperMethod == "GET" && query.isNotEmpty()) {
            val cipherData = LysoftCrypto.aesEncryptBase64(gson.toJson(query), key)
            baseResolved.toHttpUrl().newBuilder()
                .addQueryParameter("data", cipherData)
                .build()
                .toString()
        } else {
            appendPlainQuery(baseResolved, query)
        }

        val headers = LinkedHashMap<String, String>().apply {
            put("Access-Token", LysoftCrypto.aesEncryptBase64(buildPlainAccessToken(true), key))
            put("Unique-Code", onlyCode.orEmpty())
            put("AppType", config.appType.ifBlank { "ydxy" })
            put("userAuthType", config.userAuthType.ifBlank { "YDXY" })
        }

        val wireBody: String? = if (upperMethod != "GET") {
            if (formFields != null) {
                headers["Content-Type"] = "application/x-www-form-urlencoded"
                val form = FormBody.Builder().apply {
                    formFields.forEach { (k, v) -> add(k, v) }
                }.build()
                val buf = okio.Buffer()
                form.writeTo(buf)
                buf.readUtf8()
            } else {
                headers["Content-Type"] = "application/json"
                plainBody.orEmpty()
            }
        } else {
            null
        }
        headers.putAll(extraHeaders)

        val envelope = executeEnvelopeRequest(
            method = upperMethod,
            url = finalUrl,
            headers = headers,
            wireBody = wireBody,
            plainRequestNote = wireBody,
            decryptKeyForTrace = null
        )
        if (envelope.code != "0") {
            throw LysoftApiException(envelope.code, envelope.msg, envelope.data?.toString())
        }
        return decodeEnvelopeData(envelope.data, aesKey = null)
    }

    private fun plainHeaderGetElement(
        pathOrUrl: String,
        query: Map<String, String>,
        requireHandshake: Boolean = true,
        extraHeaders: Map<String, String> = emptyMap()
    ): JsonElement? {
        if (requireHandshake) {
            ensureSecurityContext()
        }
        val headers = LinkedHashMap<String, String>().apply {
            put("Access-Token", buildPlainAccessToken(true))
            put("Unique-Code", onlyCode.orEmpty())
            putAll(extraHeaders)
        }
        val finalUrl = appendPlainQuery(resolveUrl(pathOrUrl), query)
        val envelope = executeEnvelopeRequest(
            method = "GET",
            url = finalUrl,
            headers = headers,
            wireBody = null,
            plainRequestNote = if (query.isNotEmpty()) gson.toJson(query) else null,
            decryptKeyForTrace = null
        )
        if (envelope.code != "0") {
            throw LysoftApiException(envelope.code, envelope.msg, envelope.data?.toString())
        }
        return decodeEnvelopeData(envelope.data, aesKey = null)
    }

    private data class ParsedEnvelope(
        val code: String,
        val msg: String,
        val data: JsonElement?
    )

    private fun executeEnvelopeRequest(
        method: String,
        url: String,
        headers: Map<String, String>,
        wireBody: String?,
        plainRequestNote: String? = null,
        decryptKeyForTrace: String? = null
    ): ParsedEnvelope {
        val startedMs = System.currentTimeMillis()
        val client = getOrCreateHttpClient()

        val workingHeaders = LinkedHashMap(headers)
        if (config.userAgent.isNotBlank() && workingHeaders.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            workingHeaders["User-Agent"] = config.userAgent
        }

        var currentUrl = url
        val hops = mutableListOf<HttpRedirectHop>()
        var lastWireReqHeaders: Map<String, String> = workingHeaders
        var lastRespHeaders: Map<String, List<String>> = emptyMap()
        var statusCode = 0
        var responseText = ""

        try {
            for (hopIndex in 0..5) {
                val reqBuilder = Request.Builder().url(currentUrl)
                for ((name, value) in workingHeaders) {
                    reqBuilder.header(name, value)
                }

                val bodyBytes = wireBody?.toByteArray(Charsets.UTF_8)
                when (method.uppercase()) {
                    "GET" -> reqBuilder.get()
                    "HEAD" -> reqBuilder.head()
                    else -> {
                        val reqBody = (bodyBytes ?: ByteArray(0)).toRequestBody(null)
                        reqBuilder.method(method.uppercase(), reqBody)
                    }
                }

                val request = reqBuilder.build()
                client.newCall(request).execute().use { response ->
                    statusCode = response.code
                    lastWireReqHeaders = response.networkResponse?.request?.headers?.toSingleValueMap()
                        ?: request.headers.toSingleValueMap()
                    lastRespHeaders = response.headers.toMultimap()
                    val location = response.header("Location")

                    hops += HttpRedirectHop(
                        hopIndex = hopIndex,
                        method = method.uppercase(),
                        url = currentUrl,
                        statusCode = statusCode,
                        requestHeaders = lastWireReqHeaders,
                        responseHeaders = lastRespHeaders,
                        location = location
                    )

                    if ((statusCode == 301 || statusCode == 302) && !location.isNullOrBlank()) {
                        if (hopIndex >= 5) {
                            throw IllegalStateException("HTTP 重定向次数超过上限 (5 次)")
                        }
                        currentUrl = request.url.resolve(location)?.toString() ?: location
                        workingHeaders.keys.removeIf { it.equals("Cookie", ignoreCase = true) }
                        val setCookies = response.headers("Set-Cookie")
                        if (setCookies.isNotEmpty()) {
                            workingHeaders["Cookie"] = setCookies.last()
                        }
                    } else {
                        responseText = response.body?.string().orEmpty()
                        val envelope = parseEnvelope(responseText)
                        val decryptedPreview = buildDecryptedTracePreview(envelope, decryptKeyForTrace)
                        recordTrace(
                            startedMs = startedMs,
                            method = method.uppercase(),
                            url = url,
                            effectiveUrl = currentUrl,
                            statusCode = statusCode,
                            requestHeaders = lastWireReqHeaders,
                            requestBodyWire = wireBody,
                            requestPlainNote = plainRequestNote,
                            responseHeaders = lastRespHeaders,
                            responseBodyWire = responseText,
                            responsePlainPreview = decryptedPreview,
                            hops = hops
                        )
                        return envelope
                    }
                }
            }
            throw IllegalStateException("HTTP 重定向未正常结束")
        } catch (e: Exception) {
            if (hops.isEmpty() || responseText.isEmpty()) {
                recordTrace(
                    startedMs = startedMs,
                    method = method.uppercase(),
                    url = url,
                    effectiveUrl = currentUrl,
                    statusCode = statusCode,
                    requestHeaders = lastWireReqHeaders,
                    requestBodyWire = wireBody,
                    requestPlainNote = plainRequestNote,
                    responseHeaders = lastRespHeaders,
                    responseBodyWire = responseText,
                    responsePlainPreview = null,
                    hops = hops,
                    errorMessage = e.message ?: e.javaClass.simpleName
                )
            }
            throw e
        }
    }

    private fun parseEnvelope(rawBody: String): ParsedEnvelope {
        val clean = rawBody.removePrefix("\uFEFF").trim()
        val root = runCatching { JsonParser.parseString(clean) }.getOrNull()
        if (root == null || !root.isJsonObject || !root.asJsonObject.has("code")) {
            val preview = clean.replace(Regex("\\s+"), " ").take(280)
            throw IllegalStateException("服务端响应不是合法 JSON Envelope: $preview")
        }
        val obj = root.asJsonObject
        return ParsedEnvelope(
            code = obj.optString("code"),
            msg = obj.optString("msg"),
            data = obj.get("data")
        )
    }

    private fun decodeEnvelopeData(data: JsonElement?, aesKey: String?): JsonElement? {
        if (data == null || data.isJsonNull) return null
        if (aesKey != null && data.isJsonPrimitive && data.asJsonPrimitive.isString) {
            val trimmed = data.asString.trim()
            if (trimmed.isEmpty() || trimmed == "null") return null
            val plain = LysoftCrypto.aesDecryptBase64(trimmed, aesKey).trim()
            if (plain.isEmpty() || plain == "null") return null
            return runCatching { JsonParser.parseString(plain) }
                .getOrElse { gson.toJsonTree(plain) }
        }
        if (data.isJsonPrimitive && data.asJsonPrimitive.isString) {
            val str = data.asString.trim()
            if (str.startsWith("{") || str.startsWith("[")) {
                runCatching { JsonParser.parseString(str) }.getOrNull()?.let { return it }
            }
        }
        return data
    }

    private fun buildDecryptedTracePreview(envelope: ParsedEnvelope, decryptKey: String?): String? {
        if (envelope.code != "0") return "[code=${envelope.code}] ${envelope.msg}"
        val decoded = runCatching { decodeEnvelopeData(envelope.data, decryptKey) }.getOrNull() ?: return null
        return if (decoded.isJsonPrimitive && decoded.asJsonPrimitive.isString) {
            decoded.asString
        } else {
            prettyGson.toJson(decoded)
        }
    }

    private fun extractStringScalar(element: JsonElement?, label: String): String {
        if (element == null || element.isJsonNull || !element.isJsonPrimitive) {
            throw IllegalStateException("接口未返回预期的字符串字段 ($label)")
        }
        var text = element.asString.trim()
        if (text.length >= 2 && text.startsWith('"') && text.endsWith('"')) {
            runCatching { gson.fromJson(text, String::class.java) }.getOrNull()?.let { text = it }
        }
        return text
    }

    private fun buildCommonLoginBody(): Map<String, String> = linkedMapOf(
        "city" to "",
        "province" to "",
        "clientVersion" to config.normalizedClientVersion(),
        "serverApiVersion" to config.normalizedClientVersion(),
        "androidClientVersionCode" to config.androidVersionCode.toString(),
        "deviceModel" to config.normalizedDeviceModel(),
        "deviceType" to "1",
        "deviceVersion" to config.normalizedDeviceVersion(),
        "latitude" to config.latitude,
        "longitude" to config.longitude,
        "imei" to config.effectiveImei(),
        "deviceId" to config.deviceId.trim()
    )

    private fun parseAppGroups(element: JsonElement?): List<LightAppGroup> {
        if (element == null || element.isJsonNull) return emptyList()
        val array = when {
            element.isJsonArray -> element.asJsonArray
            element.isJsonObject -> com.google.gson.JsonArray().apply { add(element.asJsonObject) }
            else -> return emptyList()
        }

        val groups = mutableListOf<LightAppGroup>()
        val flatFallback = mutableListOf<LightAppItem>()

        for ((index, item) in array.withIndex()) {
            if (!item.isJsonObject) continue
            val obj = item.asJsonObject
            if (obj.has("DATA") && obj.get("DATA").isJsonArray) {
                val groupName = obj.optString("FLMC")
                    .ifBlank { obj.optString("MC") }
                    .ifBlank { "应用分组 ${index + 1}" }
                val groupId = obj.optString("FLBS").ifBlank { "group_$index" }
                val apps = obj.getAsJsonArray("DATA").mapNotNull { appEl ->
                    if (appEl.isJsonObject) parseAppBean(appEl.asJsonObject, groupName) else null
                }
                if (apps.isNotEmpty()) {
                    groups += LightAppGroup(groupId = groupId, groupName = groupName, apps = apps)
                }
            } else if (obj.has("YYID")) {
                parseAppBean(obj, "轻应用")?.let { flatFallback += it }
            }
        }
        if (flatFallback.isNotEmpty()) {
            groups += LightAppGroup(groupId = "flat", groupName = "轻应用", apps = flatFallback)
        }
        return groups
    }

    private fun parseAppBean(obj: JsonObject, groupName: String): LightAppItem? {
        val yyid = obj.optString("YYID")
        val name = obj.optString("YYMC")
        if (yyid.isBlank() && name.isBlank()) return null

        val rawIcon = obj.optString("TP")
            .ifBlank { obj.optString("YYSB") }
            .ifBlank { obj.optString("TB") }
            .ifBlank { obj.optString("icon") }
        val resolvedIcon = if (rawIcon.isNotBlank() && !rawIcon.startsWith("http", ignoreCase = true)) {
            resolveUrl(rawIcon)
        } else {
            rawIcon
        }

        val indepObj = obj.get("appIndependent")?.takeIf { it.isJsonObject }?.asJsonObject
        return LightAppItem(
            yyid = yyid,
            name = name.ifBlank { yyid },
            lx = obj.optString("LX"),
            url = obj.optString("URL"),
            iconUrl = resolvedIcon,
            groupName = groupName,
            independentPackageName = indepObj?.optString("packageName").orEmpty(),
            independentDownloadUrl = indepObj?.optString("downloadUrl").orEmpty(),
            rawJson = prettyGson.toJson(obj)
        )
    }

    private fun detectLightAppIntercept(app: LightAppItem): LightAppInterceptInfo? {
        val miniPrograms = mapOf(
            "miniAPP_nlsc" to ("wxa3bd76e7678003da" to "gh_1268067f3238"),
            "scan_coolstudy" to ("wx5693aa08fcffab66" to "gh_e0cc9df9a54e"),
            "lianyi_yiketang" to ("wxf9461b0f84448729" to "gh_5b57d5d8ae9a")
        )
        miniPrograms[app.yyid]?.let { (appId, userName) ->
            return LightAppInterceptInfo(
                type = "wechat_miniprogram",
                detail = "原 App 拦截拉起微信小程序 ($userName)",
                wxAppId = appId,
                wxUserName = userName
            )
        }
        if (app.yyid == "SchoolCircle") {
            return LightAppInterceptInfo(
                type = "native_school_circle",
                detail = "原 App 拦截跳转原生校友圈模块"
            )
        }
        if (app.lx == "1" && app.yyid == "yibaogao") {
            return LightAppInterceptInfo(
                type = "yibaogao_sso",
                detail = "原 App 调用 /open/appsso/singleYbg 单点跳转易报告"
            )
        }
        val bindList = systemSwitch["bindPhoneAppList"] as? List<*>
        if (bindList != null && bindList.any { it?.toString() == app.yyid } && !user.hasPhone) {
            return LightAppInterceptInfo(
                type = "require_bind_phone",
                detail = "该应用要求账号先绑定手机号"
            )
        }
        return null
    }

    private fun parseMiniProgramIntercept(rawJsonUrl: String): LightAppInterceptInfo? = runCatching {
        val obj = JsonParser.parseString(rawJsonUrl).asJsonObject
        val appId = obj.optString("appid")
        val yuanshiId = obj.optString("yuanshiID")
        LightAppInterceptInfo(
            type = "wechat_miniprogram",
            detail = "微信小程序：$yuanshiId ($appId)",
            wxAppId = appId,
            wxUserName = yuanshiId
        )
    }.getOrNull()

    private fun parseProbeHtmlWithJsoup(
        initialUrl: String,
        finalUrl: String,
        finalStatusCode: Int,
        html: String,
        hops: List<HttpRedirectHop>
    ): SpringboardProbeResult {
        val doc = runCatching { Jsoup.parse(html, finalUrl) }.getOrNull()
        val title = doc?.title()?.trim().orEmpty()
        val metaRefresh = doc?.selectFirst("meta[http-equiv~=(?i)refresh]")
            ?.attr("content")
            ?.let { content ->
                Regex("(?i)url\\s*=\\s*['\"]?([^'\";]+)").find(content)?.groupValues?.getOrNull(1)?.trim()
            }
        val ssoFormAction = doc?.selectFirst("form[action]")?.absUrl("action")?.takeIf { it.isNotBlank() }
        val snippet = doc?.body()?.text()?.replace(Regex("\\s+"), " ")?.trim()?.take(240)
            .orEmpty()
            .ifBlank { html.replace(Regex("\\s+"), " ").trim().take(240) }

        return SpringboardProbeResult(
            initialUrl = initialUrl,
            finalUrl = finalUrl,
            finalStatusCode = finalStatusCode,
            pageTitle = title,
            metaRefreshTarget = metaRefresh,
            detectedSsoFormAction = ssoFormAction,
            bodySnippet = snippet,
            hops = hops,
            cookiesSnapshot = cookieStore.describeCookies()
        )
    }

    private fun appendPlainQuery(baseUrl: String, query: Map<String, String>): String {
        if (query.isEmpty()) return baseUrl
        val httpUrl = baseUrl.toHttpUrlOrNull() ?: return baseUrl
        val builder = httpUrl.newBuilder()
        for ((k, v) in query) {
            builder.addQueryParameter(k, v)
        }
        return builder.build().toString()
    }

    private fun formatIsoUtc(epochMillis: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date(epochMillis))
    }

    private fun recordTrace(
        startedMs: Long,
        method: String,
        url: String,
        effectiveUrl: String,
        statusCode: Int,
        requestHeaders: Map<String, String>,
        requestBodyWire: String?,
        requestPlainNote: String?,
        responseHeaders: Map<String, List<String>>,
        responseBodyWire: String,
        responsePlainPreview: String?,
        hops: List<HttpRedirectHop>,
        errorMessage: String? = null
    ) {
        val now = System.currentTimeMillis()
        val entry = HttpTraceEntry(
            id = traceIdSeq.getAndIncrement(),
            timeIso = formatIsoUtc(now),
            durationMs = (now - startedMs).coerceAtLeast(0L),
            method = method,
            url = url,
            effectiveUrl = effectiveUrl,
            statusCode = statusCode,
            requestHeaders = requestHeaders,
            requestBodyWire = requestBodyWire,
            requestPlainNote = requestPlainNote,
            responseHeaders = responseHeaders,
            responseBodyWire = responseBodyWire,
            responsePlainPreview = responsePlainPreview,
            redirectHops = hops,
            errorMessage = errorMessage
        )
        synchronized(traceLock) {
            traceEntries.addFirst(entry)
            while (traceEntries.size > 100) {
                traceEntries.removeLast()
            }
        }
    }

    private fun getOrCreateHttpClient(): OkHttpClient {
        val timeoutSec = config.timeoutSeconds.coerceIn(5, 120)
        val verify = config.verifyTls
        val key = timeoutSec to verify
        cachedHttpClient?.let { existing ->
            if (cachedHttpKey == key) return existing
        }

        val builder = OkHttpClient.Builder()
            .cookieJar(cookieStore)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(timeoutSec.coerceAtMost(15).toLong(), TimeUnit.SECONDS)
            .readTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
            .writeTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)

        if (!verify) {
            applyPermissiveTls(builder)
        }

        return builder.build().also {
            cachedHttpClient = it
            cachedHttpKey = key
        }
    }

    @Suppress("CustomX509TrustManager", "TrustAllX509TrustManager")
    private fun applyPermissiveTls(builder: OkHttpClient.Builder) {
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, arrayOf<TrustManager>(trustAll), SecureRandom())
        builder.sslSocketFactory(sslContext.socketFactory, trustAll)
        builder.hostnameVerifier { _, _ -> true }
    }

    private fun okhttp3.Headers.toSingleValueMap(): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (i in 0 until size) {
            out[name(i)] = value(i)
        }
        return out
    }

    private fun JsonObject.optString(key: String): String {
        val el = get(key) ?: return ""
        return if (el.isJsonNull) "" else runCatching { el.asString }.getOrDefault(el.toString())
    }

    private fun JsonObject.optBoolean(key: String, defaultValue: Boolean): Boolean {
        val el = get(key) ?: return defaultValue
        if (el.isJsonNull) return defaultValue
        return runCatching {
            when {
                el.isJsonPrimitive && el.asJsonPrimitive.isBoolean -> el.asBoolean
                el.isJsonPrimitive && el.asJsonPrimitive.isString -> el.asString == "1" || el.asString.equals("true", true)
                el.isJsonPrimitive && el.asJsonPrimitive.isNumber -> el.asInt != 0
                else -> defaultValue
            }
        }.getOrDefault(defaultValue)
    }
}
