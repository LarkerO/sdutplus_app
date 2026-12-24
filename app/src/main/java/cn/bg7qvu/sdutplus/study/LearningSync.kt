package cn.bg7qvu.sdutplus.study

import android.app.job.*
import android.content.ComponentName
import android.content.Context
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewFeature
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.schedule.activeScheduleAccount
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

internal object LearningSync {
    private val lock = Mutex()
    val running = MutableStateFlow(false)
    private const val LOGIN_REQUIRED = "未能读取完整列表，请重新登录或手动导入"
    private val client by lazy {
        OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .callTimeout(12, TimeUnit.SECONDS).retryOnConnectionFailure(false).build()
    }
    private fun statusKey(account: String, site: LearningSite) =
        AcademicDataScope.accountPrefix(account) + "sync-" + site.name
    fun status(c: Context, account: String, site: LearningSite) =
        c.getSharedPreferences("learning_actions", Context.MODE_PRIVATE).getString(statusKey(account, site), "").orEmpty()
    fun clearStatus(c: Context, account: String, site: LearningSite) {
        c.getSharedPreferences("learning_actions", Context.MODE_PRIVATE).edit().remove(statusKey(account, site)).apply()
    }

    private suspend fun request(site: LearningSite, url: String, cookies: (String) -> String?): JSONObject {
        require(site.accepts(url))
        val cookie = cookies(url)?.takeIf { it.isNotBlank() } ?: error("未授权")
        return withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url).header("Cookie", cookie).header("Accept", "application/json")
                .header("Referer", site.entry)
            if (site == LearningSite.ETC) request.header("Authorization", "OAuth2: token").post(FormBody.Builder().build())
            client.newCall(request.build()).execute().use { response ->
                require(response.isSuccessful)
                val bytes = response.peekBody(2_000_001).bytes()
                require(bytes.size <= 2_000_000)
                JSONObject(String(bytes, Charsets.UTF_8))
            }
        }
    }

    internal suspend fun fetch(site: LearningSite, read: suspend (String) -> JSONObject): List<LearningItem> {
        if (site == LearningSite.ETC) {
            val paths = mapOf("作业" to "hw/stu/findStuUnDoHwTaskList.do", "测试" to "stuUnDoTestTaskList.do",
                "互评" to "hw/stu/findOtherUnCommentHwtList.do")
            return paths.flatMap { (kind, path) ->
                LearningFeeds.companionTasks(read("https://etcnew.sdut.edu.cn/mobile/$path"), kind)
            }
        }
        require(site == LearningSite.ZHS)
        val base = "https://cloudapi.polymas.com/student-course/stu/todo/findNoFinishTaskTotal"
        val rows = mutableListOf<LearningItem>()
        var expected: Int? = null
        for (page in 1..50) {
            val (count, batch) = LearningFeeds.wisdomPage(
                read("$base?keyword=&type=&pageNum=$page&pageSize=20"), page)
            require(expected == null || expected == count)
            expected = count
            rows.addAll(batch)
            if (rows.size == count) return rows
            require(rows.size < count && batch.isNotEmpty())
        }
        error("分页不完整")
    }

    suspend fun run(c: Context, manual: Boolean) = withContext(Dispatchers.Main.immediate) {
        if ((!manual && !campusNetworkAvailable(c)) || !lock.tryLock()) return@withContext
        running.value = true
        try {
            val user = UserManager.getInstance()
            val account = activeScheduleAccount() ?: return@withContext
            val attempts = c.getSharedPreferences("learning_actions", Context.MODE_PRIVATE)
            val attemptKey = AcademicDataScope.accountPrefix(account) + "learning-sync-attempt"
            if (!manual) {
                if (!LearningDeadlines.automatic(c, account)) return@withContext
                if (System.currentTimeMillis() - attempts.getLong(attemptKey, 0) in 0 until 30 * 60000L) return@withContext
            }
            attempts.edit().putLong(attemptKey, System.currentTimeMillis()).apply()
            val token = user.sessionState.token
            val owner = AcademicDataScope.forSchool(account, user.currentSchool ?: return@withContext)
            fun valid() = user.sessionState.isCurrent(token) && (manual || LearningDeadlines.automatic(c, account))
            for (site in LearningSite.entries) {
                if (!valid()) break
                // A login page or an unsupported response needs user intervention, not repeated polls.
                if (!manual && status(c, account, site) == LOGIN_REQUIRED) continue
                val profile = LearningProfiles.existing(c, account, site) ?: continue
                val old = withContext(Dispatchers.IO) { runCatching { LearningStore.read(c, owner, site) }.getOrNull() } ?: continue
                if (old.synced == 0L) continue
                fun current() = valid() && LearningProfiles.existing(c, account, site) == profile
                val result = try {
                    require(WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE))
                    val profiles = ProfileStore.getInstance()
                    require(profile in profiles.allProfileNames)
                    val manager = profiles.getOrCreateProfile(profile).cookieManager
                    val cookies: (String) -> String? = { url ->
                        if (current() && site.accepts(url)) manager.getCookie(url) else null
                    }
                    val rows = withTimeoutOrNull(90000L) {
                        if (site == LearningSite.CX) ChaoxingReader.read(cookies) {}
                        else fetch(site) { request(site, it, cookies) }
                    } ?: throw IOException()
                    if (!current()) continue
                    val saved = withContext(Dispatchers.IO) {
                        LearningStore.update(c, owner, token, site) { latest ->
                            if (!current() || latest.synced != old.synced) null
                            else LearningFeeds.reconcile(site, latest, rows, System.currentTimeMillis())
                        }
                    }
                    if (saved == null) continue
                    "同步成功"
                } catch (e: CancellationException) { throw e }
                catch (_: IOException) { "网络异常，保留上次数据" }
                catch (_: Exception) { LOGIN_REQUIRED }
                if (current()) {
                    c.getSharedPreferences("learning_actions", Context.MODE_PRIVATE).edit()
                        .putString(statusKey(account, site), result).apply()
                    LearningStore.revision.update { it + 1 }
                }
            }
        } finally {
            running.value = false
            lock.unlock()
        }
    }
}

class LearningSyncJob : JobService() {
    private var work: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        work = CoroutineScope(Dispatchers.Main).launch {
            try { LearningSync.run(applicationContext, false) }
            finally { if (isActive) jobFinished(params, false) }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return false
    }
    companion object {
        private const val JOB = 480052
        fun schedule(c: Context, enabled: Boolean) {
            val jobs = c.getSystemService(JobScheduler::class.java)
            if (!enabled) { jobs.cancel(JOB); return }
            if (jobs.getPendingJob(JOB) != null) return
            jobs.schedule(JobInfo.Builder(JOB, ComponentName(c, LearningSyncJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
                .setPeriodic(30 * 60000L, 10 * 60000L).build())
        }
    }
}
