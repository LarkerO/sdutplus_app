package cn.bg7qvu.sdutplus.academic

import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.*
import org.junit.Test

class ZfStudyScheduleTest {
    @Test fun catalogIsLocalAndDeniedQueriesNeverFollowOtherMenuTargets() = sdutServer { server, reader ->
        assertNotNull(reader.catalog().currentTerm)
        assertEquals(0, server.requestCount)
        server.enqueue(MockResponse().setBody("""<form action="/enrollment"><input name="submit"></form>"""))
        val failure = runCatching { reader.schedule(AcademicTerm("2026-2027-1")) }.exceptionOrNull()
        assertEquals(AcademicStatus.PAGE_CHANGED, (failure as AcademicException).status)
        assertEquals(1, server.requestCount)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/jwglxt/kbcx/xskbcx_cxXsgrkb.html?gnmkdm=N2151", request.path)
        assertTrue(request.body.readUtf8().split("&").containsAll(listOf("xnm=2026", "xqm=3", "kzlx=ck", "xsdm=")))
    }

    @Test fun doesNotRetryMalformedOrEmptySuccessfulTimetables() = sdutServer { server, reader ->
        server.enqueue(MockResponse().setBody("{}"))
        try { reader.schedule(AcademicTerm("2026-2027-1")); fail("Unknown data must not become an empty timetable") }
        catch (error: AcademicException) { assertEquals(AcademicStatus.PAGE_CHANGED, error.status) }
        server.enqueue(MockResponse().setBody("{\"kbList\":[]}"))
        assertTrue(reader.schedule(AcademicTerm("2026-2027-1")).isEmpty())
        assertEquals(2, server.requestCount)
    }
}
