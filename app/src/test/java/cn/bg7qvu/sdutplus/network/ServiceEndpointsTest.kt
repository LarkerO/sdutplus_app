package cn.bg7qvu.sdutplus.network

import org.junit.Assert.*
import org.junit.Test

class ServiceEndpointsTest {
    @Test fun defaultsAreOfflineExceptForAnExplicitFeedbackLink() {
        assertNull(ServiceEndpoints.manifest("stable"))
        assertNull(ServiceEndpoints.manifest("test"))
        assertEquals("https://github.com/LarkerO/sdutplus_app/issues", ServiceEndpoints.feedback())
    }

    @Test fun separateHostsProduceOnlyFixedHttpsPaths() {
        assertEquals("https://downloads.example.org/updates/test.json",
            ServiceEndpoints.manifest("test", "downloads.example.org"))
        assertEquals("https://support.example.org/feedback/", ServiceEndpoints.feedback("support.example.org"))
        for (bad in listOf("http://invalid", "example.org:8443", "user@example.org", "example.org/path")) {
            assertNull(ServiceEndpoints.manifest("stable", bad))
            assertEquals(ServiceEndpoints.ISSUES, ServiceEndpoints.feedback(bad))
        }
        assertThrows(IllegalArgumentException::class.java) { ServiceEndpoints.manifest("../path", "example.org") }
    }
}
