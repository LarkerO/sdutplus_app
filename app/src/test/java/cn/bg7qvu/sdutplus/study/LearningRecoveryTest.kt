package cn.bg7qvu.sdutplus.study

import android.Manifest
import android.app.*
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.Context
import android.os.Build
import cn.bg7qvu.sdutplus.academic.AcademicSchoolProfiles
import cn.bg7qvu.sdutplus.manager.UserManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24,33], application = Application::class)
class LearningRecoveryTest {
    @Test fun restoreDeliverOnceAndCancelOnLogout() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val manager = app.getSystemService(AlarmManager::class.java)
        val jobs = app.getSystemService(JobScheduler::class.java)
        val notifications = shadowOf(app.getSystemService(NotificationManager::class.java))
        ShadowAlarmManager.setAutoSchedule(false)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        notifications.setNotificationsEnabled(true)
        if (Build.VERSION.SDK_INT >= 33) shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val user = UserManager.getInstance()
        user.init(app)
        val school = AcademicSchoolProfiles.profiles.single().school()
        user.currentSchool = school
        user.studentId = "synthetic-learner"
        user.saveCookieLogin("synthetic-only")
        val account = user.currentAccountStorageKey
        val owner = AcademicDataScope.forSchool(account, school)
        val site = LearningSite.ETC
        val hour = 3600000L
        val now = 1800000000000L
        val task = LearningItem("c","模拟课","t","任务","作业",WorkState.OPEN,now + 25*hour,site.entry)
        val store = AcademicSnapshotStore.from(app,user.sessionState)
        fun save(data: LearningData) = assertTrue(store.save(owner,"learning-v1",site.name,data.json(),user.sessionState.token))
        val original = LearningData(listOf(task),synced=now)
        save(original)
        LearningProfiles.get(app,account,site)
        app.getSharedPreferences("learning_actions",Context.MODE_PRIVATE).edit()
            .putBoolean(AcademicDataScope.accountPrefix(account)+"auto",true).commit()
        fun alarms() = shadowOf(manager).scheduledAlarms.filter {
            shadowOf(it.operation).savedIntent.component?.className == LearningDeadlineReceiver::class.java.name
        }
        fun jobs() = jobs.allPendingJobs.filter { it.service.className == LearningSyncJob::class.java.name }
        LearningDeadlines.reconcile(app) { now }
        assertEquals(now + hour,alarms().single().triggerAtMs)
        assertEquals(JobInfo.NETWORK_TYPE_ANY,jobs().single().networkType)
        assertTrue(jobs().single().isPersisted)
        manager.cancel(requireNotNull(alarms().single().operation))
        LearningDeadlines.reconcile(app) { now }
        assertEquals(now + hour,alarms().single().triggerAtMs)
        LearningDeadlines.reconcile(app) { now + hour }
        val alert = notifications.getNotification(LearningDeadlines.CHANNEL,480051)
        assertNotNull(alert)
        LearningDeadlines.reconcile(app) { now + hour }
        assertSame(alert,notifications.getNotification(LearningDeadlines.CHANNEL,480051))
        assertEquals(now + 23*hour,alarms().single().triggerAtMs)
        save(original.copy(hidden=setOf("c")))
        LearningDeadlines.reconcile(app) { now + hour }
        assertTrue(alarms().isEmpty())
        save(original)
        LearningDeadlines.reconcile(app) { now + hour }
        assertEquals(1,alarms().size)
        user.clearLoginState()
        LearningDeadlines.reconcile(app) { now + hour }
        assertTrue(alarms().isEmpty())
        assertTrue(jobs().isEmpty())
    }
}
