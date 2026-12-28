package cn.bg7qvu.sdutplus.lysoft

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpringboardSessionRecoveryTest {
    private val app = LightAppItem("card", "一卡通", "2", "", "")
    private fun jump() = LightAppJumpPackage(
        "card", "一卡通", "2", JumpMode.SPRINGBOARD,
        "https://campus.test/springboard", mapOf("Access-Token" to "renewed"), emptyMap(), app = app
    )

    @Test
    fun allExpiryCodesRenewBeforeRebuildingAndOnlyOncePerOpening() {
        val calls = mutableListOf<String>()
        val recovery = SpringboardSessionRecovery({ id, password ->
            assertEquals("student", id); assertEquals("mock_pw", password)
            calls += "login"
            UserSession(userId = id, sessionKey = "fresh")
        }, { assertEquals(app, it); calls += "jump"; jump() })
        for (code in 1000..1009) {
            recovery.beginOpen(code.toLong())
            val result = recovery.recover(code.toLong(), "$code", app, "student", "mock_pw")
            assertTrue(result is SpringboardSessionRecovery.Outcome.Recovered)
            result as SpringboardSessionRecovery.Outcome.Recovered
            assertEquals("fresh", result.user.sessionKey)
            assertEquals("renewed", result.jump.headers["Access-Token"])
            assertEquals(
                SpringboardSessionRecovery.Outcome.AlreadyTried,
                recovery.recover(code.toLong(), "$code", app, "student", "mock_pw")
            )
        }
        assertEquals(List(10) { listOf("login", "jump") }.flatten(), calls)
    }

    @Test
    fun unrelatedCodesAndStalePagesNeverRenew() {
        val recovery = SpringboardSessionRecovery({ _, _ -> error("must not login") }, { error("must not rebuild") })
        recovery.beginOpen(2)
        for (code in listOf("0", "999", "1010", "0006", "10000", "1000.0", "error1000", "")) {
            assertEquals(SpringboardSessionRecovery.Outcome.Ignored, recovery.recover(2, code, app, "id", "pw"))
        }
        assertEquals(SpringboardSessionRecovery.Outcome.Ignored, recovery.recover(1, "1000", app, "id", "pw"))
    }

    @Test
    fun missingPasswordAndFailedLoginDoNotRebuildOrLoop() {
        var count = 0
        val recovery = SpringboardSessionRecovery({ _, _ -> count++; error("offline") }, { error("must not rebuild") })
        recovery.beginOpen(1)
        assertEquals(SpringboardSessionRecovery.Outcome.MissingCredentials, recovery.recover(1, "1000", app, "id", ""))
        assertEquals(0, count)
        recovery.beginOpen(2)
        assertTrue(recovery.recover(2, "1009", app, "id", "pw") is SpringboardSessionRecovery.Outcome.Failed)
        assertEquals(SpringboardSessionRecovery.Outcome.AlreadyTried, recovery.recover(2, "1000", app, "id", "pw"))
        assertEquals(1, count)
    }
}
