package cn.bg7qvu.sdutplus.academic

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AcademicDetectionTest {
    @Test fun rejectsUnconfiguredSchoolsWithoutProbingThem() = runBlocking {
        listOf("https:///", "https://example.org/jwglxt", "https://jw.sdut.edu.cn/jsxsd",
            "https://jw.sdut.edu.cn:444/jwglxt").forEach {
            assertEquals(AcademicDetectionStatus.INVALID_ADDRESS, AcademicDetection.detect(it).status)
        }
        val result = AcademicDetection.detect(AcademicSchoolProfiles.SDUT_SSO)
        assertEquals(AcademicDetectionStatus.SUCCESS, result.status)
        assertEquals(AcademicSystem.ZF, result.system)
        assertEquals(AcademicAddress("https", "jw.sdut.edu.cn", "/jwglxt"), result.address)
    }
}
