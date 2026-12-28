package cn.bg7qvu.sdutplus.lysoft

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import cn.bg7qvu.sdutplus.manager.CasCredential
import cn.bg7qvu.sdutplus.manager.SessionToken
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.utils.SessionRecoveryResult
import cn.bg7qvu.sdutplus.utils.SessionRenewer
import cn.bg7qvu.sdutplus.webview.X5ProfileCookies
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

data class CampusUiState(
    val user: UserSession = UserSession(),
    val passTips: PassTips = PassTips(),
    val searchQuery: String = "",
    val groups: List<LightAppGroup> = emptyList(),
    val favoriteIds: Set<String> = emptySet(),
    val isBusy: Boolean = false,
    val isRefreshingApps: Boolean = false,
    val openingAppId: String? = null,
    val bannerMessage: String? = null,
    val needsUnifiedRelogin: Boolean = false,
    val activeWebViewJump: LightAppJumpPackage? = null,
    val webViewGeneration: Long = 0,
    val isRecoveringSession: Boolean = false,
    val resetWebCookies: Boolean = false
) {
    val isLoggedIn: Boolean get() = user.isLoggedIn
    val apps: List<LightAppItem> get() = groups.flatMap { it.apps }.distinctBy { it.yyid }
    val favorites: List<LightAppItem> get() = apps.filter { it.yyid in favoriteIds }.sortedBy(::servicePriority)
    val visibleGroups: List<LightAppGroup> get() = serviceSections(groups, searchQuery)
}

/**
 * Account-scoped Mobile Campus (掌上理工) session & directory coordinator that reuses
 * SDUT+'s Unified Authentication (`CasCredential` + `SessionRenewer`) instead of maintaining
 * a separate login screen or separate password store.
 */
class AccountLysoftController(
    context: Context,
    val accountStorageKey: String
) {
    data class PersistedSecrets(
        val aesKeyBase64: String? = null,
        val onlyCode: String? = null,
        val user: UserSession = UserSession(),
        val passTips: PassTips? = null,
        val cachedGroupsType1: List<LightAppGroup> = emptyList(),
        val cachedGroupsType2: List<LightAppGroup> = emptyList()
    )

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = GsonBuilder().disableHtmlEscaping().create()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val protocolMutex = Mutex()

    val cookieStore = PersistentCookieStore(loadCookies(), ::saveCookies)
    val client = LysoftClient(defaultDeviceConfig(appContext), cookieStore)

    private var openId = 0L
    private var pendingLoginApp: LightAppItem? = null
    private var lastSyncedToken: SessionToken? = null

    private val springboardRecovery = SpringboardSessionRecovery(
        relogin = { userId, password ->
            client.resetSession()
            client.login(userId, password)
        },
        rebuild = client::buildLightAppJump
    )

    private val _uiState: MutableStateFlow<CampusUiState>
    val uiState: StateFlow<CampusUiState>

    init {
        val saved = loadSecrets()
        val cachedGroups = selectAvailableServiceGroups(saved.cachedGroupsType1, saved.cachedGroupsType2)
        client.aesKeyBase64 = saved.aesKeyBase64
        client.onlyCode = saved.onlyCode
        client.user = saved.user
        _uiState = MutableStateFlow(
            CampusUiState(
                user = saved.user,
                passTips = saved.passTips ?: PassTips(),
                groups = cachedGroups,
                favoriteIds = loadFavorites() ?: defaultFavoriteIds(cachedGroups)
            )
        )
        uiState = _uiState.asStateFlow()
    }

    fun profileName(): String = "lysoft_${accountStorageKey.ifBlank { "default" }}"

    fun updateSearchQuery(value: String) {
        _uiState.update { it.copy(searchQuery = value) }
    }

    fun dismissBanner() {
        _uiState.update { it.copy(bannerMessage = null) }
    }

    fun toggleFavorite(app: LightAppItem) {
        val current = _uiState.value
        val ids = if (app.yyid in current.favoriteIds) current.favoriteIds - app.yyid else current.favoriteIds + app.yyid
        saveFavorites(ids)
        _uiState.update { it.copy(favoriteIds = ids) }
    }

    fun closeWebView() {
        _uiState.update { it.copy(activeWebViewJump = null, webViewGeneration = it.webViewGeneration + 1) }
    }

    /**
     * Triggered when `[功能][其他]` or `[设置] -> 校园档案` enters composition, or when
     * the app's Unified Authentication `SessionToken` is renewed.
     */
    fun ensureSynced(sessionToken: SessionToken) {
        val state = _uiState.value
        val tokenRenewed = lastSyncedToken != null && lastSyncedToken != sessionToken
        lastSyncedToken = sessionToken

        if (tokenRenewed && (state.needsUnifiedRelogin || pendingLoginApp != null || !state.isLoggedIn)) {
            syncWithUnifiedAuth(forceRefresh = true)
            return
        }
        if (!state.isLoggedIn || state.groups.isEmpty() || state.passTips.forgetPassUrl.isBlank()) {
            syncWithUnifiedAuth(forceRefresh = false)
        }
    }

    fun refreshApps() {
        syncWithUnifiedAuth(forceRefresh = true)
    }

    fun refreshProfile() {
        syncWithUnifiedAuth(forceRefresh = true, forceReloginProfile = true)
    }

    private fun syncWithUnifiedAuth(forceRefresh: Boolean, forceReloginProfile: Boolean = false) {
        if (_uiState.value.isBusy) return
        val resumeApp = pendingLoginApp
        _uiState.update {
            it.copy(
                isBusy = true,
                isRefreshingApps = forceRefresh,
                bannerMessage = null
            )
        }
        scope.launch {
            val outcome = kotlinx.coroutines.withContext(Dispatchers.IO) {
                protocolMutex.withLock {
                    runCatching {
                        var tips = _uiState.value.passTips
                        if (tips.forgetPassUrl.isBlank()) {
                            runCatching { client.getPassTips(requireHandshake = true) }
                                .onSuccess { tips = it }
                        }

                        val cred = resolveUnifiedCredential()
                        if (cred == null) {
                            return@runCatching SyncPayload(
                                tips = tips,
                                user = client.user,
                                groups = _uiState.value.groups,
                                jump = null,
                                missingUnifiedCredential = !client.isLoggedIn || forceRefresh
                            )
                        }

                        val accountMismatch = client.isLoggedIn &&
                            client.user.userId.isNotBlank() &&
                            !client.user.userId.equals(cred.username.trim(), ignoreCase = true)
                        if (!client.isLoggedIn || accountMismatch || forceReloginProfile) {
                            if (accountMismatch) client.resetSession()
                            val loggedIn = client.login(cred.username, cred.password)
                            check(loggedIn.isLoggedIn) { "统一认证账号需要进一步验证，请先在网上服务大厅完成验证" }
                            runCatching { client.fetchSystemSwitch() }
                        }

                        val groups = if (forceRefresh || _uiState.value.groups.isEmpty()) {
                            fetchGroupsWithAutoRenewal(cred)
                        } else {
                            _uiState.value.groups
                        }

                        val jump = resumeApp?.let { target ->
                            buildJumpWithAutoRenewal(target, cred)
                        }

                        SyncPayload(
                            tips = tips,
                            user = client.user,
                            groups = groups,
                            jump = jump,
                            missingUnifiedCredential = false
                        )
                    }
                }
            }

            outcome.onSuccess { payload ->
                if (payload.missingUnifiedCredential) {
                    requestAppUnifiedRecovery("登录凭据不可用或已过期，请重新验证统一登录")
                } else {
                    pendingLoginApp = null
                    if (payload.jump != null) {
                        springboardRecovery.beginOpen(++openId)
                    }
                    _uiState.update { current ->
                        val available = selectAvailableServiceGroups(payload.groups, current.groups)
                        val favs = loadFavorites() ?: defaultFavoriteIds(available)
                        val msg = when {
                            forceRefresh && payload.groups.none { it.apps.isNotEmpty() } && available.any { it.apps.isNotEmpty() } ->
                                "暂未获取到新服务，已保留上次列表"
                            available.none { it.apps.isNotEmpty() } && payload.user.isLoggedIn ->
                                "校园服务暂未返回数据，请稍后刷新重试"
                            else -> null
                        }
                        current.copy(
                            user = payload.user,
                            passTips = payload.tips,
                            groups = available,
                            favoriteIds = favs,
                            needsUnifiedRelogin = false,
                            activeWebViewJump = payload.jump ?: current.activeWebViewJump,
                            webViewGeneration = if (payload.jump != null) current.webViewGeneration + 1 else current.webViewGeneration,
                            resetWebCookies = payload.jump != null,
                            bannerMessage = msg
                        )
                    }
                }
            }.onFailure { error ->
                handleProtocolFailure(error, resumeApp)
            }

            _uiState.update {
                it.copy(
                    isBusy = it.isRecoveringSession,
                    isRefreshingApps = false,
                    openingAppId = null
                )
            }
            persist()
        }
    }

    fun openLightApp(app: LightAppItem) {
        if (!app.isWebOpenable) {
            _uiState.update { it.copy(bannerMessage = "此服务需要在学校官方客户端或微信小程序中使用") }
            return
        }
        if (_uiState.value.isBusy) return
        _uiState.update { it.copy(openingAppId = app.yyid, isBusy = true, bannerMessage = null) }
        scope.launch {
            val result = kotlinx.coroutines.withContext(Dispatchers.IO) {
                protocolMutex.withLock {
                    runCatching {
                        val cred = resolveUnifiedCredential()
                        if (!client.isLoggedIn) {
                            if (cred == null) {
                                return@runCatching null
                            }
                            val loggedIn = client.login(cred.username, cred.password)
                            check(loggedIn.isLoggedIn) { "统一认证账号需要进一步验证，请重试" }
                            runCatching { client.fetchSystemSwitch() }
                        }
                        buildJumpWithAutoRenewal(app, cred)
                    }
                }
            }

            result.onSuccess { jump ->
                if (jump == null) {
                    pendingLoginApp = app
                    requestAppUnifiedRecovery("登录状态已失效，请重新验证统一登录后继续打开「${app.name}」")
                } else if (jump.url.isBlank()) {
                    _uiState.update { it.copy(bannerMessage = "该服务暂未提供可用地址") }
                } else {
                    pendingLoginApp = null
                    springboardRecovery.beginOpen(++openId)
                    _uiState.update {
                        it.copy(
                            user = client.user,
                            needsUnifiedRelogin = false,
                            activeWebViewJump = jump,
                            webViewGeneration = it.webViewGeneration + 1,
                            resetWebCookies = false
                        )
                    }
                    if (client.config.recordClickOnOpen) {
                        scope.launch(Dispatchers.IO) {
                            runCatching { client.recordAppClick(app) }
                        }
                    }
                }
            }.onFailure { error ->
                handleProtocolFailure(error, app)
            }

            _uiState.update {
                it.copy(
                    isBusy = it.isRecoveringSession,
                    openingAppId = null
                )
            }
            persist()
        }
    }

    fun recoverSpringboardSession(code: String, expectedGeneration: Long) {
        val state = _uiState.value
        val jump = state.activeWebViewJump ?: return
        if (!isSpringboardSessionExpired(code) || jump.mode != JumpMode.SPRINGBOARD ||
            state.webViewGeneration != expectedGeneration || state.isRecoveringSession
        ) {
            return
        }
        val recoveryOpenId = openId
        _uiState.update { it.copy(isBusy = true, isRecoveringSession = true, bannerMessage = null) }
        scope.launch {
            val result = kotlinx.coroutines.withContext(Dispatchers.IO) {
                protocolMutex.withLock {
                    val cred = resolveUnifiedCredential()
                    springboardRecovery.recover(
                        id = recoveryOpenId,
                        code = code,
                        app = jump.app,
                        userId = cred?.username.orEmpty(),
                        password = cred?.password.orEmpty()
                    )
                }
            }
            val stillOpen = _uiState.value.webViewGeneration == expectedGeneration &&
                _uiState.value.activeWebViewJump != null
            when (result) {
                is SpringboardSessionRecovery.Outcome.Recovered -> {
                    _uiState.update { current ->
                        current.copy(
                            user = result.user,
                            needsUnifiedRelogin = false,
                            activeWebViewJump = if (stillOpen) result.jump else current.activeWebViewJump,
                            webViewGeneration = if (stillOpen) current.webViewGeneration + 1 else current.webViewGeneration,
                            resetWebCookies = stillOpen
                        )
                    }
                }
                SpringboardSessionRecovery.Outcome.MissingCredentials -> {
                    failSpringboardAndRequestUnifiedAuth(
                        if (stillOpen) jump.app else null,
                        "统一登录凭据已失效，请重新验证后继续打开轻应用"
                    )
                }
                SpringboardSessionRecovery.Outcome.AlreadyTried -> {
                    failSpringboardAndRequestUnifiedAuth(
                        if (stillOpen) jump.app else null,
                        "自动续登后服务仍返回失效状态，请重新验证统一登录后重试"
                    )
                }
                is SpringboardSessionRecovery.Outcome.Failed -> {
                    failSpringboardAndRequestUnifiedAuth(
                        if (stillOpen) jump.app else null,
                        "自动续登未完成，请检查校园网或重新验证统一登录"
                    )
                }
                SpringboardSessionRecovery.Outcome.Ignored -> Unit
            }
            _uiState.update { it.copy(isBusy = false, isRecoveringSession = false) }
            persist()
        }
    }

    private fun failSpringboardAndRequestUnifiedAuth(app: LightAppItem?, message: String) {
        client.resetSession()
        pendingLoginApp = app
        _uiState.update {
            it.copy(
                user = UserSession(),
                activeWebViewJump = null,
                webViewGeneration = it.webViewGeneration + 1
            )
        }
        requestAppUnifiedRecovery(message)
    }

    private fun requestAppUnifiedRecovery(message: String) {
        val userManager = UserManager.getInstance()
        val expected = userManager.sessionState.token
        _uiState.update {
            it.copy(
                needsUnifiedRelogin = true,
                bannerMessage = message
            )
        }
        if (SessionRenewer.canRenew()) {
            SessionRenewer.request(expected) { res ->
                if (res is SessionRecoveryResult.Recovered) {
                    syncWithUnifiedAuth(forceRefresh = true)
                }
            }
        }
    }

    private fun handleProtocolFailure(error: Throwable, attemptedApp: LightAppItem?) {
        val isCredentialRejected = error is LysoftApiException && (
            isSpringboardSessionExpired(error.apiCode) ||
                error.apiMessage.contains("密码") ||
                error.apiMessage.contains("认证") ||
                error.apiMessage.contains("登录")
            )
        if (isCredentialRejected) {
            client.resetSession()
            pendingLoginApp = attemptedApp
            requestAppUnifiedRecovery(error.message?.take(120) ?: "统一身份认证状态已失效，请重新登录")
            return
        }
        val msg = when (error) {
            is LysoftApiException -> error.apiMessage.ifBlank { "校园服务暂时不可用，请稍后重试" }
            is IOException -> "网络连接失败，请确认处于校园网或连接正常后重试"
            else -> error.message?.take(160) ?: "操作未完成，请稍后重试"
        }
        _uiState.update { it.copy(bannerMessage = msg) }
    }

    private fun fetchGroupsWithAutoRenewal(cred: CasCredential): List<LightAppGroup> {
        return try {
            client.getAppGroups("1")
        } catch (e: LysoftApiException) {
            if (isSpringboardSessionExpired(e.apiCode) || !client.isLoggedIn) {
                client.resetSession()
                val renewed = client.login(cred.username, cred.password)
                check(renewed.isLoggedIn) { "重新登录未完成，请重新验证统一身份认证" }
                client.getAppGroups("1")
            } else {
                throw e
            }
        }
    }

    private fun buildJumpWithAutoRenewal(app: LightAppItem, cred: CasCredential?): LightAppJumpPackage {
        return try {
            client.buildLightAppJump(app)
        } catch (e: Exception) {
            if (cred != null) {
                client.resetSession()
                val renewed = client.login(cred.username, cred.password)
                check(renewed.isLoggedIn) { "重新登录未完成，请重新验证统一身份认证" }
                client.buildLightAppJump(app)
            } else {
                throw e
            }
        }
    }

    private fun resolveUnifiedCredential(): CasCredential? {
        val um = UserManager.getInstance()
        um.currentCasCredential()?.let { return it }
        val accountKey = um.currentAccountKey
        if (accountKey.isNotBlank()) {
            CasCredential.load(appContext, accountKey)?.let { return it }
        }
        return null
    }

    private fun persist() {
        val state = _uiState.value
        saveSecrets(
            PersistedSecrets(
                aesKeyBase64 = client.aesKeyBase64,
                onlyCode = client.onlyCode,
                user = client.user,
                passTips = state.passTips,
                cachedGroupsType1 = state.groups
            )
        )
    }

    fun clearRuntimeSessionOnLogout() {
        client.resetSession()
        pendingLoginApp = null
        X5ProfileCookies.deleteProfile(appContext, profileName())
        val saved = loadSecrets()
        saveSecrets(
            saved.copy(
                aesKeyBase64 = null,
                onlyCode = null,
                user = UserSession()
            )
        )
        saveCookies(emptyList())
        _uiState.update {
            it.copy(
                user = UserSession(),
                activeWebViewJump = null,
                webViewGeneration = it.webViewGeneration + 1
            )
        }
    }

    fun wipeAccountData() {
        client.resetSession()
        pendingLoginApp = null
        X5ProfileCookies.deleteProfile(appContext, profileName())
        prefs.edit()
            .remove(keySecrets())
            .remove(keyCookies())
            .remove(keyFavorites())
            .apply()
    }

    private fun keySecrets() = "secrets_$accountStorageKey"
    private fun keyCookies() = "cookies_$accountStorageKey"
    private fun keyFavorites() = "favorites_$accountStorageKey"

    private fun loadFavorites(): Set<String>? =
        prefs.getStringSet(keyFavorites(), null)?.toSet()

    private fun saveFavorites(ids: Set<String>) {
        prefs.edit().putStringSet(keyFavorites(), ids.toSet()).apply()
    }

    private fun loadSecrets(): PersistedSecrets {
        val raw = prefs.getString(keySecrets(), null) ?: return PersistedSecrets()
        return runCatching {
            gson.fromJson(raw, PersistedSecrets::class.java) ?: PersistedSecrets()
        }.getOrElse { PersistedSecrets() }
    }

    private fun saveSecrets(secrets: PersistedSecrets) {
        prefs.edit().putString(keySecrets(), gson.toJson(secrets)).apply()
    }

    private fun loadCookies(): List<PersistentCookieStore.StoredCookieRecord> {
        val raw = prefs.getString(keyCookies(), null) ?: return emptyList()
        return runCatching {
            val type = object : TypeToken<List<PersistentCookieStore.StoredCookieRecord>>() {}.type
            gson.fromJson<List<PersistentCookieStore.StoredCookieRecord>>(raw, type) ?: emptyList()
        }.getOrElse { emptyList() }
    }

    private fun saveCookies(records: List<PersistentCookieStore.StoredCookieRecord>) {
        prefs.edit().putString(keyCookies(), gson.toJson(records)).apply()
    }

    private data class SyncPayload(
        val tips: PassTips,
        val user: UserSession,
        val groups: List<LightAppGroup>,
        val jump: LightAppJumpPackage?,
        val missingUnifiedCredential: Boolean
    )

    companion object {
        internal const val PREFS_NAME = "lysoft_campus_state_v1"

        @SuppressLint("HardwareIds")
        internal fun defaultDeviceConfig(context: Context): CampusConfig {
            val androidId = runCatching {
                Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            }.getOrNull()?.takeIf { it.isNotBlank() }?.trim() ?: "9f62c8a41e3b705d"
            val release = Build.VERSION.RELEASE?.ifBlank { "14" } ?: "14"
            val model = Build.MODEL?.ifBlank { "Android" } ?: "Android"
            val buildId = Build.ID?.ifBlank { "UP1A.231005.007" } ?: "UP1A.231005.007"
            val dalvikUa = "Dalvik/2.1.0 (Linux; U; Android $release; $model Build/$buildId)"

            return CampusConfig(
                baseUrl = CampusConfig.DEFAULT_BASE_URL,
                mobileApi = CampusConfig.DEFAULT_MOBILE_API,
                schoolId = CampusConfig.DEFAULT_SCHOOL_ID,
                clientVersion = CampusConfig.DEFAULT_CLIENT_VERSION,
                androidVersionCode = CampusConfig.DEFAULT_ANDROID_VERSION_CODE,
                deviceId = androidId,
                imei = "",
                deviceModel = CampusConfig.normalizeDeviceField(model),
                deviceVersion = CampusConfig.normalizeDeviceField(release),
                userAgent = dalvikUa,
                verifyTls = true
            )
        }
    }
}

object LysoftSessionManager {
    private val controllers = ConcurrentHashMap<String, AccountLysoftController>()

    @JvmStatic
    fun forAccount(context: Context, accountStorageKey: String): AccountLysoftController {
        val key = accountStorageKey.ifBlank { "default" }
        return controllers.getOrPut(key) {
            AccountLysoftController(context.applicationContext, key)
        }
    }

    @JvmStatic
    fun onLogout(context: Context?, accountStorageKey: String?) {
        if (context == null) return
        val key = accountStorageKey?.takeIf { it.isNotBlank() } ?: "default"
        controllers[key]?.clearRuntimeSessionOnLogout()
            ?: X5ProfileCookies.deleteProfile(context, "lysoft_$key")
    }

    @JvmStatic
    fun removeAccount(context: Context?, accountStorageKey: String?) {
        if (context == null || accountStorageKey.isNullOrBlank()) return
        val removed = controllers.remove(accountStorageKey)
        if (removed != null) {
            removed.wipeAccountData()
        } else {
            AccountLysoftController(context.applicationContext, accountStorageKey).wipeAccountData()
        }
    }
}
