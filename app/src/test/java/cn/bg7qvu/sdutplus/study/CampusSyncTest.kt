package cn.bg7qvu.sdutplus.study

import android.app.Application
import android.app.job.JobScheduler
import cn.bg7qvu.sdutplus.academic.AcademicSchoolProfiles
import cn.bg7qvu.sdutplus.academic.AcademicStudyReader
import cn.bg7qvu.sdutplus.manager.UserManager
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class CampusSyncTest {
    private val context get() = RuntimeEnvironment.getApplication() as Application
    private val user get() = UserManager.getInstance()
    @Before fun setup() {
        user.init(context)
        user.clearLoginState()
        user.currentSchool = AcademicSchoolProfiles.profiles.single().school()
        user.studentId = "synthetic-campus-student"
        user.saveCookieLogin("SESSION=synthetic-only")
    }
    @Test fun failurePreservesSuccessfulCacheAndAccountSwitchCannotReadIt() = runBlocking {
        val token = user.sessionState.token
        val owner = AcademicDataScope.forSchool(token.accountStorageKey, requireNotNull(user.currentSchool))
        val data = JSONObject().put("count", 12).put("km", "45.6")
        assertTrue(AcademicSnapshotStore.from(context, user.sessionState).save(owner, "campus-run",
            AcademicStudyReader.calendarTerm().id, data, token))
        // Cookie-only login has no saved CAS credentials; no network should be attempted.
        CampusSync.refresh(context, manual = true, only = "campus-run")
        assertEquals(12, CampusSync.runTotals(requireNotNull(CampusSync.cached(context, "campus-run")).data).count)
        assertTrue(CampusSync.status(context, token.accountStorageKey, "campus-run").contains("统一认证"))
        user.studentId = "synthetic-other-student"
        user.saveCookieLogin("SESSION=synthetic-other")
        assertNull(CampusSync.cached(context, "campus-run"))
    }
    @Test fun disablingAutomaticQueriesCancelsOnlyCampusJob() = runBlocking {
        val account = user.currentAccountStorageKey
        CampusSync.setAutomatic(context, account, true)
        val jobs = context.getSystemService(JobScheduler::class.java)
        assertTrue(jobs.allPendingJobs.any { it.service.className == CampusSyncJob::class.java.name })
        CampusSync.setAutomatic(context, account, false)
        assertFalse(jobs.allPendingJobs.any { it.service.className == CampusSyncJob::class.java.name })
        CampusSync.refresh(context)
        assertEquals("", CampusSync.status(context, account, "campus-run"))
    }
}
