package cn.bg7qvu.sdutplus.utils

import android.content.Context
import cn.bg7qvu.sdutplus.login.SdutCas
import kotlinx.coroutines.*
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import cn.bg7qvu.sdutplus.login.PasswordLoginCallback
import cn.bg7qvu.sdutplus.login.PasswordLoginGatewayFactory
import cn.bg7qvu.sdutplus.manager.SessionToken
import cn.bg7qvu.sdutplus.manager.UserManager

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
                if (user.loginMode == "cas") {
                    val credential = requireNotNull(user.currentCasCredential())
                    val target = requireNotNull(user.currentSchool)
                    val id = user.studentId
                    val job = CoroutineScope(Dispatchers.Main.immediate).launch {
                        val outcome = try {
                            val verified = SdutCas().login(target, credential.username, credential.password, id)
                            if (user.currentCasCredential() == null) LoginRecoveryOutcome.Failure(RecoveryFailure.NoPassword)
                            else LoginRecoveryOutcome.Cookie(verified.cookie)
                        } catch (e: CancellationException) { throw e }
                        catch (_: java.io.IOException) { LoginRecoveryOutcome.Failure(RecoveryFailure.Network) }
                        catch (_: Exception) {
                            user.pauseCasRenewal(expected)
                            LoginRecoveryOutcome.Failure(RecoveryFailure.VerificationRequired, "请在学校网页完成统一认证")
                        }
                        done(outcome)
                    }
                    return@renew { job.cancel() }
                }
                val school = requireNotNull(user.currentSchool)
                val gateway = PasswordLoginGatewayFactory.create(school)
                fun complete(outcome: LoginRecoveryOutcome) {
                    gateway.clearSensitiveState()
                    onMain { done(outcome) }
                }
                gateway.login(school, user.username, user.accountPassword, object : PasswordLoginCallback {
                    override fun onSuccess(cookie: String) = complete(LoginRecoveryOutcome.Cookie(cookie))
                    override fun onCaptchaRequired(imageBytes: ByteArray) = complete(LoginRecoveryOutcome.Failure(RecoveryFailure.VerificationRequired))
                    override fun onCaptchaInvalid() = complete(LoginRecoveryOutcome.Failure(RecoveryFailure.VerificationRequired))
                    override fun onInvalidCredentials() = complete(LoginRecoveryOutcome.Failure(RecoveryFailure.CredentialsRejected))
                    override fun onWebLoginRequired(message: String) = complete(LoginRecoveryOutcome.Failure(RecoveryFailure.VerificationRequired, message))
                    override fun onError(message: String) = complete(LoginRecoveryOutcome.Failure(RecoveryFailure.Login, message))
                })
                val cancel: () -> Unit = { gateway.clearSensitiveState() }
                cancel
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
