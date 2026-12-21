package cn.bg7qvu.sdutplus.schedule

import cn.bg7qvu.sdutplus.manager.UserManager

/** Local cached schedules remain useful after server expiry; logout and account removal do not. */
internal fun activeScheduleAccount(user: UserManager = UserManager.getInstance()): String? {
    val session = user.sessionState.state.value
    if (user.currentSchool == null ||
        (!user.isLoggedIn && !(session.expired && user.hasSavedCookie())) ||
        session.token.accountStorageKey != user.currentAccountStorageKey ||
        user.savedAccounts.none { it.key == user.currentAccountKey }) return null
    return user.currentAccountStorageKey
}
