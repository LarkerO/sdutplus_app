package cn.bg7qvu.sdutplus.lysoft

fun isSpringboardSessionExpired(code: String): Boolean = code.trim().matches(Regex("100[0-9]"))

/** One credential renewal for each explicit app opening, independent of server msg text. */
class SpringboardSessionRecovery(
    private val relogin: (String, String) -> UserSession,
    private val rebuild: (LightAppItem) -> LightAppJumpPackage
) {
    sealed interface Outcome {
        data object Ignored : Outcome
        data object AlreadyTried : Outcome
        data object MissingCredentials : Outcome
        data class Recovered(val user: UserSession, val jump: LightAppJumpPackage) : Outcome
        data class Failed(val error: Throwable) : Outcome
    }

    private val lock = Any()
    private var currentOpenId = 0L
    private var attempted = false

    fun beginOpen(id: Long) = synchronized(lock) { currentOpenId = id; attempted = false }

    fun recover(id: Long, code: String, app: LightAppItem, userId: String, password: String): Outcome {
        if (!isSpringboardSessionExpired(code)) return Outcome.Ignored
        synchronized(lock) {
            if (id != currentOpenId) return Outcome.Ignored
            if (attempted) return Outcome.AlreadyTried
            attempted = true
        }
        if (userId.isBlank() || password.isBlank()) return Outcome.MissingCredentials
        return try {
            val user = relogin(userId, password)
            check(user.isLoggedIn) { "重新登录未完成，请手动登录" }
            Outcome.Recovered(user, rebuild(app))
        } catch (error: Exception) {
            Outcome.Failed(error)
        }
    }
}
