package cn.bg7qvu.sdutplus.study

import android.app.*
import android.content.*
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import cn.bg7qvu.sdutplus.MainActivity
import cn.bg7qvu.sdutplus.R
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.schedule.activeScheduleAccount
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class DeadlineMode(val label: String, vararg val hours: Int) {
    BOTH("1 天和 2 小时", 24, 2), SHORT("仅 2 小时", 2), OFF("关闭")
}

internal data class Deadline(val site: LearningSite, val work: LearningItem, val at: Long) {
    val key by lazy { AcademicDataScope.digest(listOf(site.name, at.toString(), work.due.toString()) + work.key) }
}

internal object DeadlinePlan {
    fun build(data: Map<LearningSite, LearningData>, mode: DeadlineMode, now: Long): List<Deadline> =
        data.flatMap { (site, snapshot) ->
            snapshot.visible().filter { it.due != null && it.status(now) == WorkState.OPEN }.flatMap { item ->
                mode.hours.map { Deadline(site, item, requireNotNull(item.due) - it * 3600000L) }
            }
        }.sortedBy { it.at }

    // Only previously scheduled events can fire. A late import must not backfill missed alerts.
    fun ready(plan: List<Deadline>, scheduled: Set<String>, now: Long) =
        plan.filter { it.at in (now - 3600000L)..now && it.key in scheduled }.distinctBy { it.key }
}

internal object LearningDeadlines {
    const val CHANNEL = "learning_due"
    private const val EXTRA = "cn.bg7qvu.sdutplus.LEARNING_OWNER"
    val navigation = MutableStateFlow<String?>(null)
    fun accept(intent: Intent?) {
        val requested = intent?.getStringExtra(EXTRA) ?: return
        intent.removeExtra(EXTRA)
        navigation.value = requested
    }
    private const val ID = 480051
    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val user get() = UserManager.getInstance()
    private fun storage(c: Context) = c.getSharedPreferences("learning_actions", Context.MODE_PRIVATE)
    private fun key(account: String) = AcademicDataScope.accountPrefix(account)

    fun mode(c: Context, account: String) = DeadlineMode.entries.getOrNull(
        storage(c).getInt(key(account) + "mode", 0)) ?: DeadlineMode.BOTH

    fun setMode(c: Context, account: String, mode: DeadlineMode) {
        storage(c).edit().putInt(key(account) + "mode", mode.ordinal).apply()
        refresh(c)
    }

    fun automatic(c: Context, account: String) = storage(c).getBoolean(key(account) + "auto", false)

    fun setAutomatic(c: Context, account: String, value: Boolean) {
        storage(c).edit().putBoolean(key(account) + "auto", value).apply()
        refresh(c)
    }

    @JvmStatic fun remove(c: Context, account: String) {
        val prefs = storage(c)
        val edit = prefs.edit()
        prefs.all.keys.filter { it.startsWith(key(account)) }.forEach { edit.remove(it) }
        edit.apply()
        refresh(c)
    }

    fun enabled(c: Context): Boolean = NotificationManagerCompat.from(c).areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < 26 || c.getSystemService(NotificationManager::class.java)
            .getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE)

    fun start(app: Application) {
        scope.launch { user.sessionState.state.collect { reconcile(app) } }
    }

    fun refresh(context: Context) {
        val app = context.applicationContext
        scope.launch { reconcile(app) }
    }

    private fun alarm(c: Context) = PendingIntent.getBroadcast(c, ID, Intent(c, LearningDeadlineReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    suspend fun reconcile(c: Context, clock: () -> Long = System::currentTimeMillis) = withContext(Dispatchers.IO) {
        lock.withLock {
            val token = user.sessionState.token
            val account = activeScheduleAccount()
            val prefs = storage(c)
            val alarms = c.getSystemService(AlarmManager::class.java)
            val manager = c.getSystemService(NotificationManager::class.java)
            val previous = prefs.getString("owner", null)
            val owner = account?.let(::key)
            if (previous != owner) {
                alarms.cancel(alarm(c))
                manager.cancel(CHANNEL, ID)
                prefs.edit().putString("owner", owner).remove("scheduled").apply()
            }
            val school = user.currentSchool
            if (account == null || school == null) {
                CampusSyncJob.schedule(c, false)
                EnergyJob.schedule(c, false)
                LearningSyncJob.schedule(c, false)
                return@withLock
            }
            val revision = LearningStore.revision.value
            val data = LearningStore.load(c, AcademicDataScope.forSchool(account, school))
            val now = clock()
            val selected = mode(c, account)
            val plan = DeadlinePlan.build(data, selected, now)
            val future = plan.filter { it.at > now }
            val keys = future.mapTo(mutableSetOf()) { it.key }
            synchronized(user.sessionState) {
                if (!user.sessionState.isCurrent(token) || selected != mode(c, account) ||
                    revision != LearningStore.revision.value) return@synchronized
                CampusSyncJob.schedule(c, CampusSync.automatic(c, account))
                EnergyJob.schedule(c, EnergyStore.read(c, account).automatic)
                LearningSyncJob.schedule(c, automatic(c, account) && data.any { (site, source) ->
                    source.synced > 0 && LearningProfiles.existing(c, account, site) != null
                })
                val pending = alarm(c)
                alarms.cancel(pending)
                if (selected == DeadlineMode.OFF || !enabled(c) || plan.isEmpty()) {
                    manager.cancel(CHANNEL, ID)
                    prefs.edit().remove("scheduled").apply()
                    return@synchronized
                }
                val ready = DeadlinePlan.ready(plan, prefs.getStringSet("scheduled", emptySet()).orEmpty(), now)
                prefs.edit().putStringSet("scheduled", keys).commit()
                if (ready.isNotEmpty()) notify(c, manager, ready, key(account))
                future.firstOrNull()?.let {
                    try {
                        if (Build.VERSION.SDK_INT >= 31 && !alarms.canScheduleExactAlarms())
                            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, it.at, pending)
                        else alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, it.at, pending)
                    } catch (_: SecurityException) {
                        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, it.at, pending)
                    }
                }
            }
        }
    }

    private fun notify(c: Context, manager: NotificationManager, events: List<Deadline>, owner: String) {
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "作业截止提醒", NotificationManager.IMPORTANCE_DEFAULT))
        val lines = events.joinToString("\n", limit = 5, truncated = "…") { event ->
            val task = event.work
            "${event.site.label} · ${task.course} · ${task.title} · ${learningTime(requireNotNull(task.due))} 截止"
        }
        val click = PendingIntent.getActivity(c, ID, Intent(c, MainActivity::class.java)
            .putExtra(EXTRA, owner)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val message = NotificationCompat.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_course_reminder)
            .setContentTitle("${events.size} 项学习任务即将截止").setContentText(lines)
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines)).setContentIntent(click)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true).build()
        try { manager.notify(CHANNEL, ID, message) } catch (_: SecurityException) { /* Permission changed. */ }
    }
}

class LearningDeadlineReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { LearningDeadlines.reconcile(context.applicationContext) }
            finally { result.finish() }
        }
    }
}
