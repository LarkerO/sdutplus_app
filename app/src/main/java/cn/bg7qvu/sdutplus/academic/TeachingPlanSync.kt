package cn.bg7qvu.sdutplus.academic

import android.app.job.*
import android.content.ComponentName
import android.content.Context
import cn.bg7qvu.sdutplus.manager.SessionToken
import cn.bg7qvu.sdutplus.manager.UserManager
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

internal object TeachingPlanSync {
    const val DAY = 24 * 60 * 60_000L
    const val FRESH_FOR = 6 * DAY
    private const val RETRY_AFTER = 30 * 60_000L
    private const val JOB_ID = 480_041
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val attempted = ConcurrentHashMap<String, Long>()
    private val loginTokens = ConcurrentHashMap<String, SessionToken>()
    private val running = MutableStateFlow<Set<String>>(emptySet())
    val refreshing get() = running.asStateFlow()
    internal fun due(cache: CachedTeachingPlan?, now: Long) = cache?.courses == null || cache.requirements == null ||
        cache.coursesAt <= 0 || cache.requirementsAt <= 0 || now < cache.coursesAt || now < cache.requirementsAt ||
        now - cache.coursesAt >= FRESH_FOR || now - cache.requirementsAt >= FRESH_FOR

    suspend fun foreground(context: Context, token: SessionToken, authenticated: Boolean) {
        try { schedule(context) } catch (_: RuntimeException) {
            android.util.Log.w("TeachingPlan", "Background scheduling unavailable")
        }
        val login = authenticated && loginTokens.put(token.accountStorageKey, token) != token
        refresh(context, token, force = login)
    }

    suspend fun refresh(context: Context, token: SessionToken, force: Boolean = false): String? {
        val cache = TeachingPlanCache.current(context, token) ?: return "请先登录教务"
        val ticket = cache.ticket(token) // Captured before waiting; clearing also invalidates queued reads.
        return locks.getOrPut(token.accountStorageKey) { Mutex() }.withLock {
            val sessions = UserManager.getInstance().sessionState
            if (!cache.accepts(ticket)) return@withLock "缓存设置已变化，请重新查询"
            if (!force && sessions.state.value.expired) return@withLock "教务登录已过期"
            val now = System.currentTimeMillis()
            if (!force && (!due(cache.read(), now) || attempted[token.accountStorageKey]?.let { now >= it && now - it < RETRY_AFTER } == true)) return@withLock null
            attempted[token.accountStorageKey] = now
            synchronized(running) { running.value = running.value + token.accountStorageKey }
            try {
                val reader = TeachingPlanReader.current(token)
                val override = cache.overridePlan()
                val selected = override ?: reader.plans(reader.catalog().defaults).plans.firstOrNull()
                    ?: throw AcademicException(AcademicStatus.PAGE_CHANGED, "学校未返回本专业教学执行计划")
                val courses = reader.courses(selected.id)
                val requirements = reader.requirements(selected.id)
                if (!cache.write(ticket, selected, courses, requirements, automatic = override == null))
                    return@withLock "缓存设置已变化，请重新查询"
                null
            } catch (e: CancellationException) {
                attempted.remove(token.accountStorageKey, now)
                throw e
            }
            catch (e: Exception) {
                if (sessions.isCurrent(token) && (e as? AcademicException)?.status == AcademicStatus.SESSION_EXPIRED)
                    cn.bg7qvu.sdutplus.network.CourseApiClient.getInstance().notifyCookieExpired(token, cn.bg7qvu.sdutplus.manager.RequestFeedback.Silent)
                if (e is AcademicException) e.message ?: "教学执行计划同步失败" else "教学执行计划同步失败，请稍后重试"
            } finally { synchronized(running) { running.value = running.value - token.accountStorageKey } }
        }
    }

    private fun schedule(context: Context) {
        val jobs = context.getSystemService(JobScheduler::class.java)
        if (jobs.getPendingJob(JOB_ID) != null) return
        jobs.schedule(JobInfo.Builder(JOB_ID, ComponentName(context, TeachingPlanJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).setPeriodic(DAY, 2 * 60 * 60_000L).build())
    }
}

class TeachingPlanJob : JobService() {
    private var work: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        work = CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            var retry = false
            try {
                val user = UserManager.getInstance()
                user.init(applicationContext)
                if (user.isLoggedIn) TeachingPlanSync.refresh(applicationContext, user.sessionState.token)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { retry = true }
            finally { if (isActive) jobFinished(params, retry) }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { work?.cancel(); return true }
    override fun onDestroy() { work?.cancel(); super.onDestroy() }
}
