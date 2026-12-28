package cn.bg7qvu.sdutplus.study

import android.content.Context
import cn.bg7qvu.sdutplus.login.SdutCas
import cn.bg7qvu.sdutplus.manager.SessionToken
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.webview.X5ProfileCookies
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Single attempt per expired session, including when a job and the foreground notice it together. */
internal object EnergyAuth {
    private val lock = Mutex()
    private var lastAttempt: SessionToken? = null
    private var attemptedAt = 0L
    private var backgroundPausedToken: SessionToken? = null
    internal fun pauseKey(accountStorageKey: String) =
        AcademicDataScope.accountPrefix(accountStorageKey) + "energy-cas-paused"
    private fun pauseKey(token: SessionToken) = pauseKey(token.accountStorageKey)

    @JvmStatic
    fun clearPauseForAccount(c: Context, accountStorageKey: String) {
        if (accountStorageKey.isBlank()) return
        backgroundPausedToken = null
        lastAttempt = null
        attemptedAt = 0L
        c.getSharedPreferences("learning_actions", 0).edit().remove(pauseKey(accountStorageKey)).apply()
    }

    fun verified(c: Context, token: SessionToken) {
        if (UserManager.getInstance().sessionState.isCurrent(token)) {
            backgroundPausedToken = null
            c.getSharedPreferences("learning_actions", 0).edit().remove(pauseKey(token)).apply()
        }
    }

    suspend fun restore(c: Context, token: SessionToken, manual: Boolean = false): Boolean = lock.withLock {
        val user = UserManager.getInstance()
        val prefs = c.getSharedPreferences("learning_actions", 0)
        val key = pauseKey(token)
        if (!user.sessionState.isCurrent(token)) return false
        if (manual) {
            // Manual user refresh or login retry clears transient pause flags so local CAS can retry.
            backgroundPausedToken = null
            prefs.edit().remove(key).apply()
        } else if (prefs.getBoolean(key, false) || backgroundPausedToken == token) {
            return false
        }
        val account = token.accountStorageKey
        val profile = LearningProfiles.energy(c, account)
        val credential = user.currentCasCredential() ?: return false
        fun current() = user.sessionState.isCurrent(token) && user.currentAccountStorageKey == account &&
            LearningProfiles.energy(c, account) == profile && user.currentCasCredential()?.username == credential.username
        if (!current()) return false
        val now = android.os.SystemClock.elapsedRealtime()
        val hasExistingCookie = !X5ProfileCookies.getCookie(c, profile, ENERGY_QUERY).isNullOrBlank()
        if (!manual && hasExistingCookie && lastAttempt == token && now - attemptedAt < 60000L) return true
        try {
            val cookies = SdutCas().energyCookies(credential.username, credential.password, ::current)
            if (!current() || cookies.isEmpty()) return false
            X5ProfileCookies.activate(c, profile, listOf(ENERGY_ROOT))
            for (cookie in cookies) {
                if (!current()) return false
                // A parent-domain CAS cookie must not be passed to the HTTP finance site.
                val hostOnly = CookieForEnergy.header(cookie)
                val targetUrl = "$ENERGY_ROOT${cookie.path.ifBlank { "/" }}"
                val accepted = X5ProfileCookies.setCookieAsync(c, profile, targetUrl, hostOnly)
                if (!accepted) return false
            }
            X5ProfileCookies.flush()
            backgroundPausedToken = null
            prefs.edit().remove(key).apply()
            lastAttempt = token
            attemptedAt = android.os.SystemClock.elapsedRealtime()
            current()
        } catch (e: CancellationException) {
            throw e
        } catch (_: java.io.IOException) {
            false
        } catch (_: SdutCas.InvalidCredentials) {
            if (current()) prefs.edit().putBoolean(key, true).apply()
            false
        } catch (_: Exception) {
            // Captcha or temporary portal interception pauses only automatic background retries
            // for this session token; manual refresh or a fresh session can still retry CAS.
            if (current() && !manual) backgroundPausedToken = token
            false
        }
    }
}

internal object CookieForEnergy {
    fun header(cookie: okhttp3.Cookie): String = okhttp3.Cookie.Builder()
        .name(cookie.name).value(cookie.value).hostOnlyDomain("hqfw.sdut.edu.cn")
        .path(cookie.path).secure().apply {
            if (cookie.httpOnly) httpOnly()
            if (cookie.persistent) expiresAt(cookie.expiresAt)
        }.build().toString()
}

internal suspend fun EnergyFlow.query(
    c: Context,
    token: SessionToken,
    path: List<EnergyOption>,
    manual: Boolean = false
): EnergyForm {
    return try {
        select(path)
    } catch (e: EnergyLoginRequired) {
        if (!EnergyAuth.restore(c, token, manual = manual)) throw e
        select(path, restart = true)
    }
}
