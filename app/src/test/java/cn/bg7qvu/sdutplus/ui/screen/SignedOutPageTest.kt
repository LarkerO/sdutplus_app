package cn.bg7qvu.sdutplus.ui.screen

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import cn.bg7qvu.sdutplus.ui.system.GlassOverlayHost
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SignedOutPageTest {
    @get:Rule val compose = createComposeRule()

    @Test fun showsHomeBeforeExplicitChoice() {
        val actions = mutableListOf<SignInMethod>()
        compose.setContent {
            MaterialTheme { GlassOverlayHost { SignedOutPage("app.schedule") { actions += it } } }
        }
        compose.onNodeWithText("课表").assertExists()
        compose.onNodeWithText("教务系统独立密码").assertDoesNotExist()
        compose.onNodeWithText("统一认证网页登录").assertDoesNotExist()
        compose.runOnIdle { assertEquals(emptyList<SignInMethod>(), actions) }
        compose.onNodeWithText("统一认证登录").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf(SignInMethod.Unified), actions) }
    }
}
