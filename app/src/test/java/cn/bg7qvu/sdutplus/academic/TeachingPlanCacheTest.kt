package cn.bg7qvu.sdutplus.academic

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import cn.bg7qvu.sdutplus.manager.SessionStateStore
import cn.bg7qvu.sdutplus.study.AcademicDataScope
import cn.bg7qvu.sdutplus.study.AcademicSnapshotStore
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class TeachingPlanCacheTest {
    private val sessions = SessionStateStore()
    private val scope = AcademicDataScope("fixture", "sdut", "https://example.test/academic")
    private val own = TeachingPlan("own", "示例专业", "示例年级", "160", "80", "示例校区")
    private val other = own.copy(id = "other", name = "其他专业")
    private lateinit var context: Context
    private lateinit var cache: TeachingPlanCache
    private var now = 1_000_000L
    @Before fun setup() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("plan_fixture", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("academic_snapshots", Context.MODE_PRIVATE).edit().clear().commit()
        sessions.replace("fixture")
        cache = store()
    }
    private fun store(otherScope: AcademicDataScope = scope) = TeachingPlanCache(
        context.getSharedPreferences("plan_fixture", Context.MODE_PRIVATE), sessions, otherScope) { now }
    private fun complete(plan: TeachingPlan = own) = cache.write(cache.ticket(sessions.token), plan, emptyList(), emptyList(), automatic = true)

    @Test fun completeCacheSurvivesRecreationAndManualBrowsingDoesNotChangeBinding() {
        assertTrue(complete())
        assertTrue(cache.write(cache.ticket(sessions.token), other, courses = emptyList()))
        assertEquals(own, store().activePlan())
        assertEquals(emptyList<PlanCourse>(), store().read()!!.courses)
        assertNotNull(store().read("other"))
        assertFalse(TeachingPlanSync.due(store().read(), now))
    }
    @Test fun manualChoiceSurvivesSyncAndClearButLateResponsesCannotRecreateCache() {
        complete()
        val old = cache.ticket(sessions.token)
        assertTrue(cache.choose(sessions.token, other))
        assertFalse(cache.write(old, own, emptyList(), emptyList(), true))
        assertEquals(other, cache.activePlan())
        assertNull(cache.read())
        assertTrue(cache.write(cache.ticket(sessions.token), other, emptyList(), emptyList()))
        val inFlight = cache.ticket(sessions.token)
        assertTrue(cache.clear(sessions.token))
        assertEquals(other, cache.overridePlan())
        assertNull(cache.read())
        assertFalse(cache.write(inFlight, other, emptyList(), emptyList()))
        assertTrue(store().write(store().ticket(sessions.token), other, emptyList(), emptyList()))
        assertEquals(other, cache.read()!!.plan)
    }
    @Test fun accountSchoolAndEndpointAreIsolatedAndOldSessionsCannotWrite() {
        complete()
        assertNull(store(scope.copy(account = "other")).read("own"))
        assertNull(store(scope.copy(school = "other")).read("own"))
        assertNull(store(scope.copy(endpoint = "https://other.test")).read("own"))
        val old = cache.ticket(sessions.token)
        sessions.replace("other")
        assertFalse(cache.write(old, own, emptyList(), emptyList()))
        assertFalse(cache.choose(sessions.token, other))
        assertFalse(cache.clear(sessions.token))
    }
    @Test fun missingOldAndFutureCachesNeedRefreshAndHalfManualRefreshDoesNotHideStaleRequirements() {
        assertTrue(TeachingPlanSync.due(null, now))
        cache.write(cache.ticket(sessions.token), own, courses = emptyList(), automatic = true)
        assertTrue(TeachingPlanSync.due(cache.read(), now))
        complete()
        val saved = now
        now += TeachingPlanSync.FRESH_FOR
        assertTrue(TeachingPlanSync.due(cache.read(), now))
        cache.write(cache.ticket(sessions.token), own, courses = emptyList())
        assertTrue(TeachingPlanSync.due(cache.read(), now))
        complete()
        assertFalse(TeachingPlanSync.due(cache.read(), now))
        assertTrue(TeachingPlanSync.due(cache.read(), saved))
    }
    @Test fun returningToAutomaticUsesLastOwnPlanUntilTheNextDefaultQuery() {
        complete()
        cache.choose(sessions.token, other)
        cache.write(cache.ticket(sessions.token), other, emptyList(), emptyList())
        cache.choose(sessions.token, null)
        assertEquals(own, cache.activePlan())
    }
    @Test fun clearingBrowsingSnapshotsDoesNotDeleteGradesOrManualData() {
        val snapshots = AcademicSnapshotStore.from(context, sessions)
        snapshots.save(scope, "teaching-selected", "", own.json(), sessions.token)
        snapshots.save(scope, "teaching-courses", "own", JSONObject(), sessions.token)
        snapshots.save(scope, "grades", "", JSONObject().put("keep", true), sessions.token)
        assertTrue(snapshots.removeTeachingPlans(scope, sessions.token))
        assertNull(snapshots.read(scope, "teaching-selected"))
        assertNull(snapshots.read(scope, "teaching-courses", "own"))
        assertTrue(snapshots.read(scope, "grades")!!.data.getBoolean("keep"))
    }
    @Test fun loginAndSessionRestorationHaveDistinctSignals() {
        sessions.replace("fixture")
        assertFalse(sessions.state.value.authenticated)
        sessions.replace("fixture", authenticated = true)
        assertTrue(sessions.state.value.authenticated)
        sessions.expire(sessions.token)
        assertTrue(sessions.state.value.authenticated)
        assertTrue(sessions.state.value.expired)
    }
}
