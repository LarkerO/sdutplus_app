package cn.bg7qvu.sdutplus.study

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import cn.bg7qvu.sdutplus.academic.AcademicSchoolProfiles
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.webview.X5ProfileCookies
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.SecureRandom
import java.security.Security
import java.security.cert.Certificate
import java.security.spec.AlgorithmParameterSpec
import java.util.Collections
import java.util.Date
import javax.crypto.KeyGenerator
import javax.crypto.KeyGeneratorSpi
import javax.crypto.SecretKey

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
class EnergyAuthRecoveryTest {

    private class FakeAndroidKeyStoreProvider : Provider("AndroidKeyStore", 1.0, "Test AndroidKeyStore") {
        init {
            put("KeyStore.AndroidKeyStore", FakeKeyStoreSpi::class.java.name)
            put("KeyGenerator.AES", FakeAesKeyGeneratorSpi::class.java.name)
        }

        companion object {
            val entries = mutableMapOf<String, SecretKey>()
        }

        class FakeKeyStoreSpi : KeyStoreSpi() {
            override fun engineGetEntry(
                alias: String?,
                protParam: java.security.KeyStore.ProtectionParameter?
            ): java.security.KeyStore.Entry? = entries[alias]?.let { java.security.KeyStore.SecretKeyEntry(it) }
            override fun engineGetKey(alias: String?, password: CharArray?): Key? = entries[alias]
            override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null
            override fun engineGetCertificate(alias: String?): Certificate? = null
            override fun engineGetCreationDate(alias: String?): Date? = Date()
            override fun engineSetKeyEntry(alias: String, key: Key, password: CharArray?, chain: Array<Certificate>?) {
                if (key is SecretKey) entries[alias] = key
            }
            override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<Certificate>?) = Unit
            override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) = Unit
            override fun engineDeleteEntry(alias: String?) { entries.remove(alias) }
            override fun engineAliases() = Collections.enumeration(entries.keys)
            override fun engineContainsAlias(alias: String?) = entries.containsKey(alias)
            override fun engineSize() = entries.size
            override fun engineIsKeyEntry(alias: String?) = entries.containsKey(alias)
            override fun engineIsCertificateEntry(alias: String?) = false
            override fun engineGetCertificateAlias(cert: Certificate?) = null
            override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
            override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
        }

        class FakeAesKeyGeneratorSpi : KeyGeneratorSpi() {
            private var alias: String = "zf_account_credential_v1"
            override fun engineInit(random: SecureRandom?) = Unit
            override fun engineInit(params: AlgorithmParameterSpec?, random: SecureRandom?) {
                val keystoreAlias = runCatching {
                    params?.javaClass?.getMethod("getKeystoreAlias")?.invoke(params) as? String
                }.getOrNull()
                if (!keystoreAlias.isNullOrBlank()) alias = keystoreAlias
            }
            override fun engineInit(keysize: Int, random: SecureRandom?) = Unit
            override fun engineGenerateKey(): SecretKey {
                val key = KeyGenerator.getInstance("AES", "SunJCE").apply { init(256) }.generateKey()
                entries[alias] = key
                return key
            }
        }
    }

    @Before
    fun installKeyStore() {
        FakeAndroidKeyStoreProvider.entries.clear()
        Security.removeProvider("AndroidKeyStore")
        Security.addProvider(FakeAndroidKeyStoreProvider())
    }

    @After
    fun uninstallKeyStore() {
        FakeAndroidKeyStoreProvider.entries.clear()
        Security.removeProvider("AndroidKeyStore")
    }

    @Test
    fun savedCasCredentialRemainsAvailableWhenLegacyCookieRefreshOverwroteLoginMode() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val user = UserManager.getInstance().apply {
            init(app)
            clearLoginState()
        }
        val school = AcademicSchoolProfiles.profiles.single().school()
        user.currentSchool = school
        user.studentId = "22110000000"
        user.studentName = "测试同学"

        assertTrue(user.saveCasLogin("22110000000", "JSESSIONID=CAS1", "fake-cas-pass"))

        val pauseKey = EnergyAuth.pauseKey(user.currentAccountStorageKey)
        val learningPrefs = app.getSharedPreferences("learning_actions", Context.MODE_PRIVATE)
        learningPrefs.edit().putBoolean(pauseKey, true).commit()
        assertTrue(learningPrefs.getBoolean(pauseKey, false))

        // Simulate legacy web cookie refresh having flipped login_mode to "cookie" while CasCredential remained stored.
        user.saveCookieLogin("JSESSIONID=WEB2")

        val restored = user.currentCasCredential()
        assertNotNull(restored)
        assertEquals("22110000000", restored?.username)
        assertEquals("fake-cas-pass", restored?.password)
        assertEquals("cas", user.loginMode)
        assertTrue(user.canAutoRelogin())

        // Re-saving CAS login clears stale energy-cas-paused lockouts.
        assertTrue(user.saveCasLogin("22110000000", "JSESSIONID=CAS3", "fake-cas-pass-2"))
        assertFalse(learningPrefs.getBoolean(pauseKey, false))
        user.deleteAccount(user.currentAccountKey)
    }

    @Test
    fun x5ProfileCookiesSetCookieAsyncCompletesPromptlyForBareEnergyOrigin(): Unit = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val profile = LearningProfiles.energy(app, "sdut__22110000000")
        X5ProfileCookies.activate(app, profile, listOf(ENERGY_ROOT))
        val cookie = okhttp3.Cookie.Builder()
            .name("ASP.NET_SessionId")
            .value("synthetic_hqfw_session")
            .domain("sdut.edu.cn")
            .path("/")
            .httpOnly()
            .build()
        val hostOnly = CookieForEnergy.header(cookie)
        val accepted = X5ProfileCookies.setCookieAsync(app, profile, "$ENERGY_ROOT/", hostOnly)
        assertTrue(accepted)
        assertEquals(
            "ASP.NET_SessionId=synthetic_hqfw_session",
            X5ProfileCookies.getCookie(app, profile, ENERGY_QUERY)
        )
        assertTrue(X5ProfileCookies.deleteProfile(app, profile))
    }
}
