package cn.bg7qvu.sdutplus.ui.system

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import cn.bg7qvu.sdutplus.ui.theme.CourseSelectorTheme
import cn.bg7qvu.sdutplus.webview.OfflineX5Engine
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
class FirstColdStartPromptTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun policyShowsOnlyOnFirstColdStartAndSkipsUiPreview() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertTrue(FirstColdStartPolicy.shouldShow(app, isUiPreview = false))
        assertFalse(FirstColdStartPolicy.shouldShow(app, isUiPreview = true))

        FirstColdStartPolicy.markSeen(app)
        assertTrue(FirstColdStartPolicy.hasSeen(app))
        assertFalse(FirstColdStartPolicy.shouldShow(app, isUiPreview = false))
    }

    @Test
    fun promptOffersReloginWhenUnifiedCredentialMissing() {
        var reloginClicked = false
        var dismissed = false
        composeRule.setContent {
            CourseSelectorTheme {
                FirstColdStartPrompt(
                    hasUnifiedCredential = false,
                    engineStatus = OfflineX5Engine.EngineStatus(initialized = true, isX5Active = false, offlineInstallCode = 200),
                    supportedAbis = arrayOf("arm64-v8a"),
                    onLater = { dismissed = true },
                    onRelogin = { reloginClicked = true },
                    onRestart = {}
                )
            }
        }
        composeRule.onNodeWithTag("first-cold-start-prompt").assertIsDisplayed()
        composeRule.onNodeWithText("完整功能启用提醒").assertIsDisplayed()
        composeRule.onNodeWithText("重新登录").performClick()
        assertTrue(reloginClicked)
        assertFalse(dismissed)
    }

    @Test
    fun promptOffersRestartWhenUnifiedCredentialAlreadyPresent() {
        var restartClicked = false
        composeRule.setContent {
            CourseSelectorTheme {
                FirstColdStartPrompt(
                    hasUnifiedCredential = true,
                    engineStatus = OfflineX5Engine.EngineStatus(initialized = true, isX5Active = false, offlineInstallCode = 200),
                    supportedAbis = arrayOf("arm64-v8a"),
                    onLater = {},
                    onRelogin = {},
                    onRestart = { restartClicked = true }
                )
            }
        }
        composeRule.onNodeWithText("重启应用").performClick()
        assertTrue(restartClicked)
    }
}
