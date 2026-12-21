package cn.bg7qvu.sdutplus.study

import android.content.Context
import androidx.webkit.ProfileStore
import cn.bg7qvu.sdutplus.login.SdutCas
import cn.bg7qvu.sdutplus.manager.SessionToken
import cn.bg7qvu.sdutplus.manager.UserManager
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume

/** Single attempt per expired session, including when a job and the foreground notice it together. */
internal object EnergyAuth {
    private val lock = Mutex()
    private var lastAttempt: SessionToken? = null
    private var attemptedAt = 0L
    private fun pauseKey(token: SessionToken) = AcademicDataScope.accountPrefix(token.accountStorageKey) + "energy-cas-paused"

    fun verified(c: Context, token: SessionToken) {
        if (UserManager.getInstance().sessionState.isCurrent(token)) {
            c.getSharedPreferences("learning_actions", 0).edit().remove(pauseKey(token)).apply()
        }
    }

    suspend fun restore(c: Context, token: SessionToken): Boolean = lock.withLock {
        val user = UserManager.getInstance()
        val prefs = c.getSharedPreferences("learning_actions", 0)
        val key = pauseKey(token)
        if (!user.sessionState.isCurrent(token) || prefs.getBoolean(key, false)) return false
        if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.MULTI_PROFILE)) return false
        val account = token.accountStorageKey
        val profile = LearningProfiles.energy(c, account)
        val credential = user.currentCasCredential() ?: return false
        fun current() = user.sessionState.isCurrent(token) && user.currentAccountStorageKey == account &&
            LearningProfiles.energy(c, account) == profile && user.currentCasCredential()?.username == credential.username
        if (!current()) return false
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastAttempt == token && now - attemptedAt < 60000L) return true
        try {
            val cookies = SdutCas().energyCookies(credential.username, credential.password, ::current)
            if (!current()) return false
            val manager = ProfileStore.getInstance().getOrCreateProfile(profile).cookieManager
            for (cookie in cookies) {
                if (!current()) return false
                // A parent-domain CAS cookie must not be passed to the HTTP finance site.
                val hostOnly = CookieForEnergy.header(cookie)
                val accepted = suspendCancellableCoroutine<Boolean> { cont ->
                    manager.setCookie(ENERGY_ROOT, hostOnly) { cont.resume(it) }
                }
                if (!accepted) return false
            }
            lastAttempt = token
            attemptedAt = android.os.SystemClock.elapsedRealtime()
            current()
        } catch (e: CancellationException) { throw e }
        catch (e: java.io.IOException) { false }
        catch (_: Exception) {
            if (current()) prefs.edit().putBoolean(key, true).apply()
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

internal suspend fun EnergyFlow.query(c: Context, token: SessionToken, path: List<EnergyOption>): EnergyForm {
    return try {
        select(path)
    } catch (e: EnergyLoginRequired) {
        if (!EnergyAuth.restore(c, token)) throw e
        select(path, restart = true)
    }
}
