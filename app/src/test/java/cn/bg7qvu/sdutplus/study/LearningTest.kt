package cn.bg7qvu.sdutplus.study

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LearningTest {
    private val site = LearningSite.ZHS
    private val now = 1800000000000L
    private val work = LearningItem("c1", "样例课", "t1", "作业一", "作业", WorkState.OPEN, now + 1, site.entry)

    @Test fun unknownClosedAndHiddenDoNotCount() {
        val data = LearningData(listOf(work, work.copy(id="2", state=WorkState.UNKNOWN),
            work.copy(id="3", state=WorkState.DONE), work.copy(id="4", due=null),
            work.copy(id="5", due=now), work.copy(id="6", state=WorkState.CLOSED)))
        assertEquals(2, data.pending(now))
        assertEquals(1, data.pending(now + 1))
        assertNull(data.visible().last().due)
        assertEquals(0, data.copy(hidden=setOf("c1")).pending(now))
        assertEquals(WorkState.UNKNOWN, data.rows[1].status(now + 1))
    }

    @Test fun mergeOnlyWithinCourseAndKind() {
        val data = LearningData().merge(listOf(work, work.copy(courseId="c2"), work.copy(kind="考试")), now)
        val next = data.merge(listOf(work.copy(state=WorkState.DONE, due=null)), now+1)
        assertEquals(3, next.rows.size)
        assertEquals(2, next.pending(now))
        assertEquals(now+1, next.synced)
        assertEquals(next, LearningData.read(site, JSONObject(next.json().toString())))
    }

    @Test fun missingIdDoesNotCollapseDifferentDueDates() {
        val unknown = work.copy(id="")
        val data = LearningData().merge(listOf(unknown,unknown,unknown.copy(due=now+2)),now)
        assertEquals(2,data.rows.size)
    }

    @Test fun lateSummaryCannotReopenCompletedAiTaskInSameScan() {
        val page = LearningData().merge(listOf(work.copy(state=WorkState.DONE)), now)
        val scan = page.merge(listOf(work), now, collecting=true)
        assertEquals(0, scan.pending(now))
        assertEquals(1, scan.merge(listOf(work), now).pending(now))
    }

    @Test fun courseProgressDoesNotAddPendingWork() {
        val course = work.copy(state=WorkState.COURSE, kind="AI课", title="样例课", progress="35%")
        val data = LearningData().merge(listOf(work.copy(course=""),course),now)
        assertEquals("样例课",data.visible().single().course)
        assertEquals(1,data.pending(now))
        assertEquals(data.copy(hidden=setOf("c1")), LearningData.read(site,data.copy(hidden=setOf("c1")).json()))
    }

    @Test fun platformNavigationAndSavedLinksAreScoped() {
        assertTrue(site.accepts("https://learn.polymas.com/path"))
        assertFalse(site.accepts("http://onlineweb.zhihuishu.com/"))
        assertFalse(site.accepts("https://zhihuishu.com.example.org/"))
        assertFalse(site.accepts(LearningSite.CX.entry))
        assertTrue(site.accepts("https://authserver.sdut.edu.cn/",true))
        assertFalse(site.accepts("https://authserver.sdut.edu.cn/"))
        assertEquals(site.entry,site.link("javascript:void(0)"))
        assertEquals("https://learn.polymas.com/course?courseId=3",
            site.link("https://learn.polymas.com/course?other=omit&courseId=3#fragment"))
    }

    @Test fun badImportIsRejectedBeforeMerge() {
        assertTrue(runCatching { LearningData.parse(site, JSONArray().put(work.json()).put(JSONObject())) }.isFailure)
        assertTrue(runCatching { LearningData.parse(site, JSONArray().put(work.json().put("kind","其他"))) }.isFailure)
    }

    @Test fun chaoxingRecognizesReturnedSubmittedAndUnknownTasks() {
        val courses = JSONObject("""{"channelList":[{"content":{"id":22,"course":{"data":[{"id":1,"name":"样例课"}]}}}]}""")
        val course = ChaoxingReader.catalog(courses).single()
        val items = JSONArray()
        for (code in listOf(5,3,4,-1)) items.put(JSONObject().put("title","作业$code").put("stuStatus",code)
            .put("endTime",now/1000))
        val page = JSONObject().put("status",true).put("data",items)
        val tasks = ChaoxingReader.tasks(course,page)
        assertEquals(listOf(WorkState.OPEN,WorkState.DONE,WorkState.DONE,WorkState.UNKNOWN), tasks.map { it.state })
        assertEquals(now, tasks.first().due)
        assertTrue(runCatching { ChaoxingReader.tasks(course,page.put("status",false)) }.isFailure)
    }
}
