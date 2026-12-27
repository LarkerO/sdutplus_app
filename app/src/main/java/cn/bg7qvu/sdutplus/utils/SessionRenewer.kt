package cn.bg7qvu.sdutplus.utils

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import cn.bg7qvu.sdutplus.login.SdutCas
import cn.bg7qvu.sdutplus.manager.SessionToken
import cn.bg7qvu.sdutplus.manager.UserManager
import kotlinx.coroutines.*

/** All entry points share one recovery operation; Android callbacks are serialized on main. */
object SessionRenewer {
    private val handler = Handler(Looper.getMainLooper())
    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else handler.post(action)
    }
    private val coordinator by lazy {
        val user = UserManager.getInstance()
        SessionRecoveryCoordinator(
            sessions = user.sessionState,
            now = SystemClock::elapsedRealtime,
            canRestore = { user.currentSchool != null && user.canAutoRelogin() },
            install = { expected, cookie -> user.saveCookieIfCurrent(expected, cookie) },
            login = renew@{ expected, done ->
                val credential = user.currentCasCredential()
                val target = user.currentSchool
                if (credential == null || target == null) {
                    onMain { done(LoginRecoveryOutcome.Failure(RecoveryFailure.NoPassword)) }
                    return@renew {}
                }
                val id = user.studentId
                val job = CoroutineScope(Dispatchers.Main.immediate).launch {
                    val outcome = try {
                        val verified = SdutCas().login(target, credential.username, credential.password, id)
                        if (user.currentCasCredential() == null) LoginRecoveryOutcome.Failure(RecoveryFailure.NoPassword)
                        else LoginRecoveryOutcome.Cookie(verified.cookie)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: java.io.IOException) {
                        LoginRecoveryOutcome.Failure(RecoveryFailure.Network)
                    } catch (_: SdutCas.InvalidCredentials) {
                        user.pauseCasRenewal(expected)
                        LoginRecoveryOutcome.Failure(RecoveryFailure.CredentialsRejected, "统一认证密码可能已变更，请重新登录")
                    } catch (_: Exception) {
                        user.pauseCasRenewal(expected)
                        LoginRecoveryOutcome.Failure(RecoveryFailure.VerificationRequired, "请重新登录统一身份认证")
                    }
                    done(outcome)
                }
                return@renew { job.cancel() }
            }
        )
    }

    val state get() = coordinator.state

    @JvmStatic fun canRenew(): Boolean = coordinator.canAttempt(UserManager.getInstance().sessionState.token)

    fun sessionChanged() = onMain { coordinator.sessionChanged() }

    fun request(
        expected: SessionToken,
        manual: Boolean = false,
        onDone: (SessionRecoveryResult) -> Unit = {}
    ) = onMain { coordinator.request(expected, manual, onDone) }

    /** Compatibility for the existing background service; UI uses the typed result above. */
    @JvmStatic fun renew(context: Context, onDone: (Boolean) -> Unit) {
        request(UserManager.getInstance().sessionState.token) { onDone(it is SessionRecoveryResult.Recovered) }
    }
}
