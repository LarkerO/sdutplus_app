package cn.bg7qvu.sdutplus.academic.plugin

import android.app.Application
import cn.bg7qvu.sdutplus.academic.*
import cn.bg7qvu.sdutplus.model.SchoolConfig
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class)
class GenericAcademicProtocolsTest {
    @Before fun initialize() { AcademicProviderRegistry.initialize(RuntimeEnvironment.getApplication()) }
    @Test fun repeatedBindingReusesScriptButNeverSharesMutableManifest() {
        val base = AcademicProviderRegistry.knownPackage("org.zf.protocol.zf")!!
        val school = AcademicSchoolProfiles.profiles.single().school()
        val first = GenericAcademicProtocols.bind(base, school)
        val originalDigest = first.digest
        first.manifest.json.put("id", "synthetic.mutation")
        first.manifest.school.put("domain", "other.example.test")
        val next = GenericAcademicProtocols.bind(base, SchoolConfig.fromJson(school.toJson()))
        assertSame(first.source, next.source)
        assertEquals(originalDigest, next.digest)
        assertEquals(base.manifest.id, next.manifest.id)
        assertEquals(school.domain, next.manifest.school.getString("domain"))
    }
    @Test fun changedSchoolScopeOrPackageNeverReusesOldExecutionMaterial() {
        val base = AcademicProviderRegistry.knownPackage("org.zf.protocol.zf")!!
        val school = AcademicSchoolProfiles.profiles.single().school()
        val first = GenericAcademicProtocols.bind(base, school)
        school.domain = "second.example.test"
        val second = GenericAcademicProtocols.bind(base, school)
        assertNotEquals(first.digest, second.digest)
        assertEquals("jw.sdut.edu.cn", first.manifest.school.getString("domain"))
        assertTrue(second.source.contains("second.example.test"))
        val updated = GenericAcademicProtocols.bind(base.copy(source = base.source + "\n// update", digest = "new-synthetic-package"), school)
        assertNotEquals(second.digest, updated.digest)
        assertTrue(updated.source.endsWith("// update"))
    }
    @Test fun bindingCacheNeverConfusesPublisherTrust() {
        val base = AcademicProviderRegistry.knownPackage("org.zf.protocol.zf")!!
        val first = GenericAcademicProtocols.bind(base, AcademicSchoolProfiles.profiles.single().school())
        val next = GenericAcademicProtocols.bind(base.copy(official = true, bundled = false, publisher = "synthetic-publisher"), AcademicSchoolProfiles.profiles.single().school())
        assertEquals(first.digest, next.digest)
        assertTrue(next.official)
        assertFalse(next.bundled)
        assertEquals("synthetic-publisher", next.publisher)
    }
}
