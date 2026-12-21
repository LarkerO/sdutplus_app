package cn.bg7qvu.sdutplus.academic.plugin

import cn.bg7qvu.sdutplus.academic.AcademicSchoolProfiles
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl

/** School transport limits are shared by all calls in the current account session. */
internal object PluginRequestPacing {
    internal fun intervalMillis(url: HttpUrl): Long = 0L

    fun await(operation: PluginOperation, url: HttpUrl) {
        val interval = intervalMillis(url)
        if (interval == 0L) return
        operation.requireActive()
        // Host bridge calls already run synchronously on a Binder worker. Reuse the account's
        // monotonic request clock, then recheck cancellation before a request can be sent.
        runBlocking { operation.session.paceRequest(interval) }
        operation.requireActive()
    }
}
