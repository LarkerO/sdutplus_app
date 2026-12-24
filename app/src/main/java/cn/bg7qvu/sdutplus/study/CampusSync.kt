package cn.bg7qvu.sdutplus.study

import android.app.job.*
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import cn.bg7qvu.sdutplus.academic.AcademicStudyReader
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.schedule.activeScheduleAccount
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import org.json.JSONArray
import org.json.JSONObject

/** Read-only campus queries share account-scoped disk caches across UI and scheduled jobs. */
internal object CampusSync {
    private val lock = Mutex()
    val revision = MutableStateFlow(0)
    val running = MutableStateFlow(false)
    private fun prefs(c: Context) = c.getSharedPreferences("learning_actions", Context.MODE_PRIVATE)
    private fun key(account: String) = AcademicDataScope.accountPrefix(account) + "campus-auto"
    fun automatic(c: Context, account: String) = prefs(c).getBoolean(key(account), true)
    fun setAutomatic(c: Context, account: String, enabled: Boolean) {
        prefs(c).edit().putBoolean(key(account), enabled).apply()
        CampusSyncJob.schedule(c, activeScheduleAccount() == account && enabled)
    }
    private fun term() = AcademicStudyReader.calendarTerm().id
    fun cached(c: Context, kind: String, requestedAccount: String = UserManager.getInstance().currentAccountStorageKey): AcademicSnapshot? {
        val user = UserManager.getInstance()
        val account = activeScheduleAccount()?.takeIf { it == requestedAccount } ?: return null
        val school = user.currentSchool ?: return null
        return AcademicSnapshotStore.from(c, user.sessionState)
            .read(AcademicDataScope.forSchool(account, school), kind, term())
    }
    fun runTotals(data: JSONObject) = RunTotals(data.getInt("count"), data.getString("km").toBigDecimal())
    fun dormRecords(data: JSONObject): List<DormRecord> {
        val rows = data.getJSONArray("rows")
        return List(rows.length()) { i -> rows.getJSONObject(i).let {
            DormRecord(it.getString("date"), it.getString("room"), it.getString("score"), it.getString("level"), it.getString("violation"))
        } }
    }

    suspend fun refresh(c: Context, manual: Boolean = false, only: String? = null) = withContext(Dispatchers.IO) {
        if ((!manual && !campusNetworkAvailable(c)) || !lock.tryLock()) return@withContext
        running.value = true
        try {
            val user = UserManager.getInstance()
            val token = user.sessionState.token
            val account = activeScheduleAccount() ?: return@withContext
            val school = user.currentSchool ?: return@withContext
            val owner = AcademicDataScope.forSchool(account, school)
            val store = AcademicSnapshotStore.from(c, user.sessionState)
            val semester = term()
            fun valid() = user.sessionState.isCurrent(token) && activeScheduleAccount() == account &&
                (manual || automatic(c, account))
            val credential = user.currentCasCredential()
            val student = user.studentId.orEmpty()
            for (kind in listOf("campus-run", "campus-dorm").filter { only == null || it == only }) {
                if (!valid()) break
                val status = AcademicDataScope.accountPrefix(account) + kind + "-status"
                val attempt = status + "-attempt"
                // Throttle failures too: foreground entry must not repeatedly submit a rejected login.
                if (!manual && System.currentTimeMillis() - prefs(c).getLong(attempt, 0) in 0 until 3600000L) continue
                prefs(c).edit().putLong(attempt, System.currentTimeMillis()).apply()
                val message = try {
                    check(credential != null && student.isNotBlank())
                    val data = withTimeout(90000L) {
                        if (kind == "campus-run") CampusRun().query(credential, student, ::valid).let {
                            JSONObject().put("count", it.count).put("km", it.km.toPlainString())
                        } else DormRecords().query(credential, student, ::valid).let { records ->
                            JSONObject().put("rows", JSONArray().apply { records.forEach {
                                put(JSONObject().put("date", it.date).put("room", it.room).put("score", it.score)
                                    .put("level", it.level).put("violation", it.violation))
                            } })
                        }
                    }
                    check(store.save(owner, kind, semester, data, token, ::valid))
                    ""
                } catch (e: TimeoutCancellationException) {
                    "查询超时，保留上次结果"
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    if (credential == null) "请先使用统一认证账号密码登录沙梨+"
                    else "查询失败，请检查网络或统一认证状态；保留上次结果"
                }
                synchronized(user.sessionState) {
                    if (valid()) {
                        prefs(c).edit().putString(status, message).apply()
                        revision.update { it + 1 }
                    }
                }
            }
        } finally { running.value = false; lock.unlock() }
    }
    fun status(c: Context, account: String, kind: String) = prefs(c)
        .getString(AcademicDataScope.accountPrefix(account) + kind + "-status", "").orEmpty()
}

class CampusSyncJob : JobService() {
    private var work: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        work = CoroutineScope(Dispatchers.Main).launch {
            try { CampusSync.refresh(applicationContext) }
            finally { if (isActive) jobFinished(params, false) }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean { work?.cancel(); return true }
    companion object {
        private const val ID = 480054
        fun schedule(c: Context, enabled: Boolean) {
            val jobs = c.getSystemService(JobScheduler::class.java)
            if (!enabled) { jobs.cancel(ID); return }
            if (jobs.getPendingJob(ID) == null) jobs.schedule(
                JobInfo.Builder(ID, ComponentName(c, CampusSyncJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
                    .setPeriodic(3600000L).build())
        }
    }
}

internal fun campusNetworkAvailable(c: Context): Boolean {
    val manager = c.getSystemService(ConnectivityManager::class.java)
    return manager.getNetworkCapabilities(manager.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
}
