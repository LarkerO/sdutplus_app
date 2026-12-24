package cn.bg7qvu.sdutplus.academic

import android.content.Context
import android.content.SharedPreferences
import cn.bg7qvu.sdutplus.manager.SessionStateStore
import cn.bg7qvu.sdutplus.manager.SessionToken
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.study.AcademicDataScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

internal data class CachedTeachingPlan(val plan: TeachingPlan, val courses: List<PlanCourse>?,
    val requirements: List<PlanRequirement>?, val coursesAt: Long, val requirementsAt: Long)
internal data class PlanCacheTicket(val token: SessionToken, val version: Long)

/** Account/configuration scoped, with a persistent barrier against writes after clear or rebinding. */
internal class TeachingPlanCache(private val prefs: SharedPreferences, private val sessions: SessionStateStore,
    private val scope: AcademicDataScope, private val now: () -> Long = System::currentTimeMillis) {
    private val prefix = scope.prefix
    private fun key(suffix: String) = prefix + suffix
    val revision get() = changes.asStateFlow()
    fun ticket(token: SessionToken) = synchronized(sessions) { PlanCacheTicket(token, prefs.getLong(key("version"), 0)) }
    fun accepts(ticket: PlanCacheTicket) = sessions.isCurrent(ticket.token) && ticket.token.accountStorageKey == scope.account &&
        prefs.getLong(key("version"), 0) == ticket.version
    private fun plan(name: String) = runCatching { prefs.getString(key(name), null)?.let { TeachingPlanParser.plan(JSONObject(it)) } }.getOrNull()
    fun overridePlan() = synchronized(sessions) { plan("override") }
    fun activePlan() = synchronized(sessions) { plan("override") ?: plan("automatic") }

    fun read(id: String? = activePlan()?.id): CachedTeachingPlan? = synchronized(sessions) {
        if (id == null) return@synchronized null
        runCatching {
            val root = JSONObject(prefs.getString(key("bundle:$id"), null) ?: return@synchronized null)
            fun <T> rows(name: String, parse: (JSONObject) -> T): List<T>? = root.optJSONArray(name)?.let { a ->
                (0 until a.length()).map { parse(a.getJSONObject(it)) }
            }
            CachedTeachingPlan(TeachingPlanParser.plan(root.getJSONObject("plan")), rows("courses", TeachingPlanParser::course),
                rows("requirements", TeachingPlanParser::requirement), root.optLong("coursesAt"), root.optLong("requirementsAt"))
        }.getOrNull()
    }

    fun write(ticket: PlanCacheTicket, plan: TeachingPlan, courses: List<PlanCourse>? = null,
        requirements: List<PlanRequirement>? = null, automatic: Boolean = false): Boolean = synchronized(sessions) {
        if (!accepts(ticket)) return@synchronized false
        val previous = read(plan.id)
        val rows = courses ?: previous?.courses
        val nodes = requirements ?: previous?.requirements
        val root = JSONObject().put("plan", plan.json())
            .put("coursesAt", if (courses != null) now() else previous?.coursesAt ?: 0L)
            .put("requirementsAt", if (requirements != null) now() else previous?.requirementsAt ?: 0L)
        rows?.let { root.put("courses", JSONArray(it.map(PlanCourse::json))) }
        nodes?.let { root.put("requirements", JSONArray(it.map(PlanRequirement::json))) }
        val edit = prefs.edit().putString(key("bundle:${plan.id}"), root.toString())
        if (automatic) edit.putString(key("automatic"), plan.json().toString())
        val saved = edit.commit()
        if (saved) changes.value++
        saved
    }

    fun choose(token: SessionToken, plan: TeachingPlan?): Boolean = synchronized(sessions) {
        if (!sessions.isCurrent(token) || token.accountStorageKey != scope.account) return@synchronized false
        val edit = prefs.edit().putLong(key("version"), prefs.getLong(key("version"), 0) + 1)
        if (plan == null) edit.remove(key("override")) else edit.putString(key("override"), plan.json().toString())
        val saved = edit.commit()
        if (saved) changes.value++
        saved
    }

    fun clear(token: SessionToken): Boolean = synchronized(sessions) {
        if (!sessions.isCurrent(token) || token.accountStorageKey != scope.account) return@synchronized false
        val edit = prefs.edit().putLong(key("version"), prefs.getLong(key("version"), 0) + 1)
        prefs.all.keys.filter { it.startsWith(key("bundle:")) || it == key("automatic") }.forEach(edit::remove)
        val saved = edit.commit()
        if (saved) changes.value++
        saved
    }

    companion object {
        private val changes = MutableStateFlow(0L)
        fun current(context: Context, token: SessionToken): TeachingPlanCache? {
            val user = UserManager.getInstance()
            return synchronized(user.sessionState) {
                val school = user.currentSchool
                if (school == null || !AcademicGatewayFactory.supports(school) || !user.sessionState.isCurrent(token)) null
                else TeachingPlanCache(context.getSharedPreferences("teaching_plan_cache", Context.MODE_PRIVATE),
                    user.sessionState, AcademicDataScope.forSchool(token.accountStorageKey, school))
            }
        }
        @JvmStatic fun removeAccount(context: Context, account: String) {
            val prefs = context.getSharedPreferences("teaching_plan_cache", Context.MODE_PRIVATE)
            synchronized(UserManager.getInstance().sessionState) {
                val edit = prefs.edit()
                prefs.all.keys.filter { it.startsWith(AcademicDataScope.accountPrefix(account)) }.forEach(edit::remove)
                edit.commit(); changes.value++
            }
        }
    }
}
