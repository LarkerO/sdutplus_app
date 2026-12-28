package cn.bg7qvu.sdutplus.webview

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
class OfflineX5EngineTest {

    @Test
    fun resolvesDualAbiOfflineSpecsAccordingToDevicePriority() {
        val arm64First = OfflineX5Engine.resolveOfflineSpec(arrayOf("arm64-v8a", "armeabi-v7a"))
        assertEquals(OfflineX5Engine.ARM64_SPEC, arm64First)
        assertEquals("arm64_v8a/tbs_core_release.tbs.apk", arm64First?.assetPath)
        assertEquals("libwebx5core_46285.tbs.so", arm64First?.nativeLibFileName)
        assertEquals("lib/arm64-v8a/libwebx5core_46285.tbs.so", arm64First?.apkZipEntryPath)
        assertEquals(46285, arm64First?.coreVersion)

        val armv7Only = OfflineX5Engine.resolveOfflineSpec(arrayOf("armeabi-v7a", "armeabi"))
        assertEquals(OfflineX5Engine.ARMV7_SPEC, armv7Only)
        assertEquals("armeabi_v7a/tbs_core_release.tbs.apk", armv7Only?.assetPath)
        assertEquals("libwebx5core_46284.tbs.so", armv7Only?.nativeLibFileName)
        assertEquals("lib/armeabi-v7a/libwebx5core_46284.tbs.so", armv7Only?.apkZipEntryPath)
        assertEquals(46284, armv7Only?.coreVersion)

        // A 32-bit split APK running in a 32-bit process on a 64-bit device selects the 32-bit X5 core.
        val arm32ProcessOnArm64Device = OfflineX5Engine.resolveOfflineSpec(
            arrayOf("arm64-v8a", "armeabi-v7a"),
            is64BitProcess = false
        )
        assertEquals(OfflineX5Engine.ARMV7_SPEC, arm32ProcessOnArm64Device)
        assertNull(OfflineX5Engine.resolveOfflineSpec(arrayOf("armeabi-v7a"), is64BitProcess = true))

        assertNull(OfflineX5Engine.resolveOfflineSpec(arrayOf("x86_64", "x86")))
        assertNull(OfflineX5Engine.resolveOfflineSpec(emptyArray()))
    }

    @Test
    fun profileCookiesRemainIsolatedAcrossAccountsAndRetireCleanly() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        X5ProfileCookies.setCookie(app, "account-a", "https://etcnew.sdut.edu.cn/meol/", "JSESSIONID=AAA; Path=/")
        X5ProfileCookies.setCookie(app, "account-b", "https://etcnew.sdut.edu.cn/meol/", "JSESSIONID=BBB; Path=/")

        assertTrue(X5ProfileCookies.hasProfile(app, "account-a"))
        assertTrue(X5ProfileCookies.hasProfile(app, "account-b"))
        assertEquals("JSESSIONID=AAA", X5ProfileCookies.getCookie(app, "account-a", "https://etcnew.sdut.edu.cn/mobile/test.do"))
        assertEquals("JSESSIONID=BBB", X5ProfileCookies.getCookie(app, "account-b", "https://etcnew.sdut.edu.cn/mobile/test.do"))

        X5ProfileCookies.deleteProfile(app, "account-a")
        assertFalse(X5ProfileCookies.hasProfile(app, "account-a"))
        assertNull(X5ProfileCookies.getCookie(app, "account-a", "https://etcnew.sdut.edu.cn/mobile/test.do"))
        assertEquals("JSESSIONID=BBB", X5ProfileCookies.getCookie(app, "account-b", "https://etcnew.sdut.edu.cn/mobile/test.do"))
    }
}
