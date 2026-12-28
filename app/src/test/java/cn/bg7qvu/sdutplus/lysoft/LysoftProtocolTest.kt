package cn.bg7qvu.sdutplus.lysoft

import com.google.gson.JsonParser
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher

class LysoftProtocolTest {

    private lateinit var server: MockWebServer
    private lateinit var rsaKeyPair: KeyPair
    private val negotiatedSkRef = AtomicReference<String>("")
    private val currentOnlyCodeRef = AtomicReference<String>("sdut-only-code-001")
    private var forceNext0006 = false
    private var loginSessionKey = "SESSION_SDUT_OK"

    @Before
    fun setUp() {
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(1024)
        rsaKeyPair = kpg.generateKeyPair()

        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath.orEmpty()
                return when {
                    path == "/mobileapi_ydxy/open/security/asym/key" && request.getHeader("Asym-Key") == "public" -> {
                        val pubB64 = Base64.getEncoder().encodeToString(rsaKeyPair.public.encoded)
                        jsonEnvelope("0", "ok", "\"$pubB64\"")
                    }

                    path == "/mobileapi_ydxy/open/security/asym/key" && request.getHeader("Asym-Key") == "private" -> {
                        val rsaCipherB64 = request.body.readUtf8()
                        val cipherBytes = Base64.getMimeDecoder().decode(rsaCipherB64)
                        val rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding")
                        rsa.init(Cipher.DECRYPT_MODE, rsaKeyPair.private)
                        val plainBytes = rsa.doFinal(cipherBytes)
                        val json = JsonParser.parseString(String(plainBytes, StandardCharsets.UTF_8)).asJsonObject
                        val sk = json.get("sk").asString
                        negotiatedSkRef.set(sk)

                        val onlyCode = currentOnlyCodeRef.get()
                        val encOnlyCode = LysoftCrypto.aesEncryptBase64(onlyCode, sk)
                        jsonEnvelope("0", "ok", "\"$encOnlyCode\"")
                    }

                    path == "/mobileapi_ydxy/open/common/getPassTips" -> {
                        val plainToken = request.getHeader("Access-Token").orEmpty()
                        assertTrue("getPassTips expects plaintext JSON Access-Token", plainToken.startsWith("{"))
                        jsonEnvelope(
                            "0",
                            "ok",
                            """{"lyyd3_account_tip":"请输入学号或工号","lyyd3_password_tip":"请使用网上服务大厅密码登录","lyyd3_forget_pass":"忘记密码;https://authserver.sdut.edu.cn/retrieve-password","is_tourists_login":"1"}"""
                        )
                    }

                    path == "/mobileapi_ydxy/open/auth/login" -> {
                        if (forceNext0006) {
                            forceNext0006 = false
                            currentOnlyCodeRef.set("sdut-only-code-002-rotated")
                            return jsonEnvelope("0006", "密钥失效")
                        }
                        val sk = negotiatedSkRef.get()
                        assertEquals(currentOnlyCodeRef.get(), request.getHeader("Unique-Code"))
                        assertEquals("ydxy", request.getHeader("AppType"))

                        val tokenJson = JsonParser.parseString(
                            LysoftCrypto.aesDecryptBase64(request.getHeader("Access-Token").orEmpty(), sk)
                        ).asJsonObject
                        assertTrue("5-field API token must include clientVersion", tokenJson.has("clientVersion"))

                        val loginBody = JsonParser.parseString(
                            LysoftCrypto.aesDecryptBase64(request.body.readUtf8(), sk)
                        ).asJsonObject
                        assertEquals("SDLG", loginBody.get("schoolId").asString)
                        assertEquals("62", loginBody.get("androidClientVersionCode").asString)
                        assertEquals("20240000001", loginBody.get("userId").asString)

                        val userPlain = """{"userId":"20240000001","userName":"测试同学","userType":"1","schoolId":"sdut","lyyd3_school_id":"SDLG","session_key":"$loginSessionKey","bm":"计算机科学与技术学院"}"""
                        val userCipher = LysoftCrypto.aesEncryptBase64(userPlain, sk)
                        jsonEnvelope("0", "ok", "\"$userCipher\"")
                    }

                    path == "/mobileapi_ydxy/api/app/list" -> {
                        val sk = negotiatedSkRef.get()
                        val dataParam = request.requestUrl?.queryParameter("data").orEmpty()
                        val queryObj = JsonParser.parseString(LysoftCrypto.aesDecryptBase64(dataParam, sk)).asJsonObject
                        assertEquals("3", queryObj.get("zdlx").asString)
                        assertEquals("3.2.0", queryObj.get("khdbb").asString)

                        if (queryObj.get("type").asString == "2") {
                            val emptyCipher = LysoftCrypto.aesEncryptBase64("[]", sk)
                            return jsonEnvelope("0", "ok", "\"$emptyCipher\"")
                        }
                        assertEquals("1", queryObj.get("type").asString)

                        val tokenObj = JsonParser.parseString(
                            LysoftCrypto.aesDecryptBase64(request.getHeader("Access-Token").orEmpty(), sk)
                        ).asJsonObject
                        assertEquals("SESSION_SDUT_OK", tokenObj.get("sessionKey").asString)
                        assertEquals("sdut", tokenObj.get("xxdm").asString)

                        val groupsPlain = """[
                            {"FLBS":"1","FLMC":"教学服务","DATA":[
                                {"YYID":"1001","YYMC":"学生请假","LX":"2","URL":"https://stuleave.sdut.edu.cn/","TP":"/upload/icon_leave.png"},
                                {"YYID":"250515","YYMC":"课表","LX":"2","URL":"https://shelian.sdut.edu.cn/schedule/h5/app","TP":""}
                            ]}
                        ]"""
                        val cipher = LysoftCrypto.aesEncryptBase64(groupsPlain, sk)
                        jsonEnvelope("0", "ok", "\"$cipher\"")
                    }

                    path == "/mobileapi_ydxy/api/lapp/springboard" -> {
                        val sk = negotiatedSkRef.get()
                        val webTokenPlain = LysoftCrypto.aesDecryptBase64(
                            request.getHeader("Access-Token").orEmpty(),
                            sk
                        )
                        val webTokenObj = JsonParser.parseString(webTokenPlain).asJsonObject
                        assertFalse("WebView 4-field token MUST NOT include clientVersion", webTokenObj.has("clientVersion"))
                        assertEquals("SESSION_SDUT_OK", webTokenObj.get("sessionKey").asString)
                        assertEquals("sdut", webTokenObj.get("xxdm").asString)

                        MockResponse()
                            .setResponseCode(302)
                            .addHeader("Location", server.url("/target-app/home?ticket=ST-12345").toString())
                            .addHeader("Set-Cookie", "JSESSIONID=TARGET_SESS_999; Path=/")
                    }

                    path == "/target-app/home" -> {
                        assertEquals(null, request.getHeader("Access-Token"))
                        assertTrue(request.getHeader("Cookie").orEmpty().contains("JSESSIONID=TARGET_SESS_999"))
                        MockResponse()
                            .setResponseCode(200)
                            .addHeader("Content-Type", "text/html; charset=utf-8")
                            .setBody("<html><head><title>学生请假系统 - 已登录</title></head><body>欢迎，测试同学</body></html>")
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun testCryptoVectorsAndVersionNormalization() {
        assertEquals("3.2.0", CampusConfig.normalizeVersionName("SDLG_3.2.0"))
        assertEquals("2510ERA8BC", CampusConfig.normalizeDeviceField(" 2510ERA8BC "))
        assertEquals("Xiaomi_14_Pro", CampusConfig.normalizeDeviceField("Xiaomi 14 Pro"))

        val key = LysoftCrypto.generateAesKeyBase64()
        val sample = """{"userId":"20240000001","xxdm":"sdut","msg":"山东理工大学"}"""
        val encrypted = LysoftCrypto.aesEncryptBase64(sample, key)
        assertFalse(encrypted.contains("\n"))
        assertEquals(sample, LysoftCrypto.aesDecryptBase64(encrypted, key))
    }

    @Test
    fun testFullHandshakeLogin0006RetryAppListAndJsoupSpringboardProbe() {
        val baseUrl = server.url("/").toString().trimEnd('/')
        val client = LysoftClient(
            initialConfig = CampusConfig(
                baseUrl = baseUrl,
                schoolId = "SDLG",
                clientVersion = "SDLG_3.2.0",
                androidVersionCode = 62
            ),
            cookieStore = PersistentCookieStore()
        )

        val tips = client.getPassTips()
        assertEquals("请输入学号或工号", tips.accountTip)
        assertEquals("忘记密码", tips.forgetPassTitle)
        assertEquals("https://authserver.sdut.edu.cn/retrieve-password", tips.forgetPassUrl)
        assertEquals("sdut-only-code-001", client.onlyCode)

        forceNext0006 = true
        val session = client.login("  20240000001  ", "  mock_test_pass  ")
        assertTrue(session.isLoggedIn)
        assertEquals("sdut-only-code-002-rotated", client.onlyCode)
        assertEquals("测试同学", session.userName)
        assertEquals("sdut", session.schoolId)

        assertTrue("SDUT all-app response can be empty", client.getAppGroups("2").isEmpty())
        val groups = client.getAppGroups()
        assertEquals(1, groups.size)
        assertEquals("教学服务", groups[0].groupName)
        val leaveApp = groups[0].apps.first()
        assertEquals("1001", leaveApp.yyid)
        assertEquals("$baseUrl/upload/icon_leave.png", leaveApp.iconUrl)

        val jump = client.buildLightAppJump(leaveApp)
        assertEquals(JumpMode.SPRINGBOARD, jump.mode)
        assertEquals("$baseUrl/mobileapi_ydxy/api/lapp/springboard?yyid=1001", jump.url)
        assertTrue(jump.cookies.isEmpty())
        assertNotNull(jump.headers["Access-Token"])
        assertEquals("sdut-only-code-002-rotated", jump.headers["Unique-Code"])

        val probe = client.probeLightAppJump(jump)
        assertEquals(200, probe.finalStatusCode)
        assertEquals(2, probe.hops.size)
        assertEquals("学生请假系统 - 已登录", probe.pageTitle)
        assertTrue(probe.bodySnippet.contains("欢迎，测试同学"))

        val leavingSchoolJump = client.buildLightAppJump(
            LightAppItem(yyid = "leavingSchool", name = "离校系统", lx = "4", url = "https://lx.sdut.edu.cn/h5", iconUrl = "")
        )
        assertTrue("leavingSchool must load cookie-only without headers", leavingSchoolJump.cookieOnlyLoad)
        assertTrue(leavingSchoolJump.headers.isEmpty())
        assertEquals(2, leavingSchoolJump.cookies.size)

        val yiClassroomJump = client.buildLightAppJump(
            LightAppItem(yyid = "YiClassroom", name = "易课堂", lx = "4", url = "https://yi.sdut.edu.cn/", iconUrl = "")
        )
        assertTrue("YiClassroom must skip A3() cookie injection", yiClassroomJump.skipCookieInjection)
        assertTrue(yiClassroomJump.cookies.isEmpty())

        val unifyTodoJump = client.buildLightAppJump(
            LightAppItem(yyid = "unifyTodo", name = "统一待办", lx = "6", url = "ly-pd-mb/index.html", iconUrl = "")
        )
        assertEquals("$baseUrl/ly-pd-mb/index.html", unifyTodoJump.url)
        assertEquals("YDXY", unifyTodoJump.headers["userAuthType"])
        val staticDecrypted = LysoftCrypto.aesDecryptBase64(
            unifyTodoJump.headers.getValue("Access-Token"),
            LysoftCrypto.STATIC_AES_KEY_B64
        )
        assertTrue(staticDecrypted.contains("SESSION_SDUT_OK"))
    }

    @Test
    fun expiredSpringboardReauthenticatesAndRebuildsWithFreshCredentials() {
        val client = LysoftClient(CampusConfig(baseUrl = server.url("/").toString().trimEnd('/')), PersistentCookieStore())
        client.login("20240000001", "mock_test_pass")
        val app = LightAppItem("card", "一卡通", "2", "", "")
        val oldJump = client.buildLightAppJump(app)
        val oldKey = client.aesKeyBase64
        loginSessionKey = "SESSION_RENEWED"
        currentOnlyCodeRef.set("renewed-only-code")
        val recovery = SpringboardSessionRecovery({ id, password ->
            client.resetSession()
            client.login(id, password)
        }, client::buildLightAppJump)
        recovery.beginOpen(1)
        val result = recovery.recover(1, "1000", app, "20240000001", "mock_test_pass") as SpringboardSessionRecovery.Outcome.Recovered
        assertEquals("SESSION_RENEWED", result.user.sessionKey)
        assertEquals("renewed-only-code", result.jump.headers["Unique-Code"])
        assertFalse(oldKey == client.aesKeyBase64)
        assertFalse(oldJump.headers["Access-Token"] == result.jump.headers["Access-Token"])
        val token = LysoftCrypto.aesDecryptBase64(result.jump.headers.getValue("Access-Token"), requireNotNull(client.aesKeyBase64))
        assertTrue(token.contains("SESSION_RENEWED"))
        assertFalse(token.contains("SESSION_SDUT_OK"))
    }

    private fun jsonEnvelope(code: String, msg: String, rawDataJson: String = "\"\""): MockResponse =
        MockResponse()
            .setResponseCode(200)
            .addHeader("Content-Type", "application/json;charset=UTF-8")
            .setBody("""{"code":"$code","msg":"$msg","data":$rawDataJson}""")
}
