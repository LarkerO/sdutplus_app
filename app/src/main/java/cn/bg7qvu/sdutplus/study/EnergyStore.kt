package cn.bg7qvu.sdutplus.study

import android.app.job.*
import android.content.ComponentName
import android.content.Context
import cn.bg7qvu.sdutplus.manager.SessionToken
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.schedule.activeScheduleAccount
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import org.json.JSONArray
import org.json.JSONObject

internal data class EnergyState(val meters: List<Meter> = emptyList(), val monitor: Boolean = false, val limit: Int = 10) {
    val alerts get() = meters.filter { monitor && it.kwh < limit }.sortedBy { it.kwh }
    val automatic get() = monitor && meters.isNotEmpty()
    fun put(meter: Meter) = copy(meters = meters.filterNot { it.choices == meter.choices } + meter)

    fun encode(): String {
        val rows = JSONArray()
        for (meter in meters) {
            val path = JSONArray()
            meter.choices.forEach { path.put(JSONArray().put(it.value).put(it.label)) }
            rows.put(JSONObject().put("path", path).put("kwh", meter.kwh)
                .put("updated", meter.updated).put("failed", meter.failed))
        }
        return JSONObject().put("meters", rows).put("monitor", monitor).put("limit", limit).toString()
    }

    companion object {
        fun decode(text: String): EnergyState {
            val data = JSONObject(text)
            val rows = data.getJSONArray("meters")
            val meters = List(rows.length()) { index ->
                val row = rows.getJSONObject(index)
                val path = List(4) {
                    val choice = row.getJSONArray("path").getJSONArray(it)
                    EnergyOption(choice.getString(0), choice.getString(1))
                }
                Meter(path, row.getDouble("kwh"), row.getLong("updated"), row.getBoolean("failed"))
            }
            return EnergyState(meters, data.getBoolean("monitor"), data.getInt("limit"))
        }
    }
}

internal object EnergyStore {
    val revision = MutableStateFlow(0)
    val refreshing = MutableStateFlow(false)
    private val lock = Mutex()
    private fun prefs(c: Context) = c.getSharedPreferences("learning_actions", Context.MODE_PRIVATE)
    private fun key(account: String) = AcademicDataScope.accountPrefix(account) + "energy"

    fun read(c: Context, account: String) = runCatching {
        prefs(c).getString(key(account), null)?.let(EnergyState::decode)
    }.getOrNull() ?: EnergyState()

    fun update(c: Context, token: SessionToken, change: (EnergyState) -> EnergyState) {
        val sessions = UserManager.getInstance().sessionState
        synchronized(sessions) {
            if (!sessions.isCurrent(token)) return
            val account = token.accountStorageKey
            val next = change(read(c, account))
            prefs(c).edit().putString(key(account), next.encode()).apply()
            revision.update { it + 1 }
            EnergyJob.schedule(c, next.automatic)
        }
    }

    suspend fun refresh(c: Context, token: SessionToken, manual: Boolean): Boolean {
        if (!lock.tryLock()) return false
        var loginRequired = false
        refreshing.value = true
        try {
            val account = token.accountStorageKey
            fun valid() = UserManager.getInstance().sessionState.isCurrent(token) &&
                (manual || read(c, account).automatic)
            for (old in read(c, account).meters) {
                if (!valid()) break
                if (!manual && System.currentTimeMillis() - old.updated in 0 until 3600000L) continue
                val meter = try {
                    if (loginRequired) old.copy(failed = true) else {
                        val browser = EnergyBrowser(energyView(c.applicationContext, account))
                        try {
                            browser.flow.query(c, token, old.choices).reading(old.choices)
                        } finally { browser.close() }
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: EnergyLoginRequired) { loginRequired = true; old.copy(failed = true) }
                catch (_: Exception) { old.copy(failed = true) }
                if (valid()) update(c, token) { state ->
                    state.copy(meters = state.meters.map { if (it == old) meter else it })
                }
            }
        } finally {
            refreshing.value = false
            lock.unlock()
        }
        return loginRequired
    }
}

class EnergyJob : JobService() {
    private var work: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        work = CoroutineScope(Dispatchers.Main).launch {
            try {
                val token = UserManager.getInstance().sessionState.token
                if (activeScheduleAccount() == token.accountStorageKey) EnergyStore.refresh(applicationContext, token, false)
            } finally { if (isActive) jobFinished(params, false) }
        }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return false
    }
    companion object {
        private const val JOB = 480053
        fun schedule(c: Context, enabled: Boolean) {
            val jobs = c.getSystemService(JobScheduler::class.java)
            if (!enabled) { jobs.cancel(JOB); return }
            if (jobs.getPendingJob(JOB) != null) return
            jobs.schedule(JobInfo.Builder(JOB, ComponentName(c, EnergyJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
                .setPeriodic(3600000L).build())
        }
    }
}
