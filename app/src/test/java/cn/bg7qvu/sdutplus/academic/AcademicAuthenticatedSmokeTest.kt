package cn.bg7qvu.sdutplus.academic

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class AcademicAuthenticatedSmokeTest {
    @Test fun importedSessionFollowsCookieRenewalAcrossReadOnlyQueries() =
        sdutServer(cookie = "JSESSIONID=synthetic") { server, reader ->
            server.enqueue(MockResponse()
                .addHeader("Set-Cookie", "JSESSIONID=renewed; Path=/jwglxt; HttpOnly")
                .setBody("""{"kbList":[{"kcmc":"高数","xqj":1,"jcs":"1-2","zcd":"1-16周"}]}"""))
            server.enqueue(MockResponse().setBody("""{"items":[{"kcmc":"高数","cj":"85"}],"totalCount":1}"""))
            server.enqueue(MockResponse().setBody("""{"items":[],"totalCount":0}"""))

            val term = reader.catalog().currentTerm
            assertEquals("高数", reader.schedule(term).single().name)
            assertEquals("85", reader.grades(term).grades.single().score)
            assertTrue(reader.exams(term).isEmpty())

            assertEquals(3, server.requestCount)
            for ((index, menu) in listOf("N2151", "N305005", "N358105").withIndex()) {
                val request = server.takeRequest()
                assertEquals(menu, request.requestUrl!!.queryParameter("gnmkdm"))
                assertEquals(if (index == 0) "JSESSIONID=synthetic" else "JSESSIONID=renewed", request.getHeader("Cookie"))
            }
        }
}

internal fun sdutServer(cookie: String? = null, block: suspend (MockWebServer, AcademicStudyReader) -> Unit): Unit = runBlocking {
    MockWebServer().use { server ->
        val address = server.url("/")
        val school = AcademicSchoolProfiles.profiles.single().school().apply {
            domain = "${address.host}:${address.port}"
            protocol = address.scheme
            allowedAcademicHosts.clear()
            allowedAcademicHosts.add(domain)
        }
        val session = AcademicSession(AcademicSessionKey(school.id, "fixture"), school.fullBasePath)
        try {
            if (cookie != null) AcademicGatewayFactory.importBrowserCookie(school, session, cookie)
            block(server, AcademicStudyReader(school, session, AcademicHttpTransport(school, session)))
        } finally {
            session.retire()
        }
    }
}
