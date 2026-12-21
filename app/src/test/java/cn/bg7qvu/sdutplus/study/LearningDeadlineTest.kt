package cn.bg7qvu.sdutplus.study

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LearningDeadlineTest {
    private val hour = 3600000L
    private val now = 1800000000000L
    private val item = LearningItem("c","模拟课","1","任务","作业",WorkState.OPEN,now + 25 * hour,LearningSite.CX.entry)
    private fun plan(rows: List<LearningItem>, mode: DeadlineMode = DeadlineMode.BOTH, hidden: Set<String> = emptySet()) =
        DeadlinePlan.build(mapOf(LearningSite.CX to LearningData(rows,hidden)), mode, now)

    @Test fun twoOffsetsAndExplicitOff() {
        assertEquals(listOf(now + hour, now + 23 * hour),plan(listOf(item)).map { it.at })
        assertEquals(now + 23 * hour,plan(listOf(item), DeadlineMode.SHORT).single().at)
        assertTrue(plan(listOf(item), DeadlineMode.OFF).isEmpty())
        assertTrue(plan(listOf(item), hidden=setOf("c")).isEmpty())
    }

    @Test fun suppressesUnknownSubmittedExpiredAndMissingDeadlines() {
        val rows = listOf(item.copy(due=null),item.copy(due=now),item.copy(state=WorkState.UNKNOWN),
            item.copy(state=WorkState.DONE),item.copy(state=WorkState.COURSE))
        assertTrue(plan(rows).isEmpty())
    }

    @Test fun noCatchUpAndChangedDeadlineInvalidatesAlarm() {
        val old = plan(listOf(item))
        val keys = old.map { it.key }.toSet()
        assertEquals(1,DeadlinePlan.ready(old,keys,now+hour).size)
        assertTrue(DeadlinePlan.ready(old, emptySet(),now+hour).isEmpty())
        assertTrue(DeadlinePlan.ready(old,keys,now+3*hour).isEmpty())
        assertTrue(DeadlinePlan.ready(plan(listOf(item.copy(due=now+26*hour))),keys,now+2*hour).isEmpty())
        assertEquals(1,plan(listOf(item.copy(due=now+5*hour))).count { it.at>now })
    }

    @Test fun sameTaskAcrossSitesDoesNotCollide() {
        val data = LearningSite.entries.associateWith { LearningData(listOf(item)) }
        val events = DeadlinePlan.build(data, DeadlineMode.BOTH, now)
        assertEquals(6,events.map { it.key }.distinct().size)
    }

    @Test fun missingPendingRowsDoNotEraseOtherSourcesOrPretendSubmitted() {
        val old = LearningData(listOf(item.copy(feed="shared"),item.copy(id="2",feed="ai")),setOf("c"))
        val next = LearningFeeds.reconcile(LearningSite.ZHS,old,emptyList(),now)
        assertEquals(listOf(WorkState.UNKNOWN,WorkState.OPEN),next.rows.map { it.state })
        assertEquals(old.hidden,next.hidden)
    }

    @Test fun validatesEveryPageBeforeUpdating() = runBlocking {
        var n = 0
        val result = LearningSync.fetch(LearningSite.ZHS) {
            n++
            JSONObject("""{"code":200,"data":{"currPage":$n,"totalCount":2,"list":[{"title":"模拟$n","courseId":4,"id":$n}]}}""")
        }
        assertEquals(2,result.size)
        assertTrue(runCatching {
            LearningSync.fetch(LearningSite.ZHS) {
                JSONObject("""{"code":200,"data":{"currPage":1,"totalCount":2,"list":[]}}""")
            }
        }.isFailure)
    }

    @Test fun companionNeedsAllListsAndParsesBeijingDates() = runBlocking {
        val rows = LearningSync.fetch(LearningSite.ETC) { url ->
            if (url.contains("Test")) JSONObject("""{"status":1,"datas":{"testList":[]}}""")
            else JSONObject("""{"status":1,"datas":{"hwtList":[{"courseId":4,"id":3,"title":"模拟","deadline":"2027/1/1"}]}}""")
        }
        assertEquals(listOf("作业","互评"),rows.map { it.kind })
        assertEquals("2027-01-01 23:59",learningTime(rows.first().due!!))
        assertNull(LearningFeeds.due("2027-02-30"))
        assertTrue(runCatching { LearningSync.fetch(LearningSite.ETC) { JSONObject("""{"status":2}""") } }.isFailure)
    }
}
