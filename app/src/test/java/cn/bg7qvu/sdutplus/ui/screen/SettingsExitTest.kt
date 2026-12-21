package cn.bg7qvu.sdutplus.ui.screen

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.model.SchoolConfig
import cn.bg7qvu.sdutplus.ui.system.GlassOverlayHost
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[32],application=Application::class)
class SettingsExitTest {
    @get:Rule val compose=createComposeRule()
    @Test fun accountExitIsDirectlyReachableOnSettingsHome() {
        var exits=0
        compose.setContent { MaterialTheme { GlassOverlayHost {
            SettingsScreen(studentName="模拟",studentId="synthetic",schoolName="模拟学校",
                onSchoolSelect={},onCookieConfig={},onClearCache={},onCheckUpdate={},onAbout={},onCredits={},
                onLogout={ exits++ })
        } } }
        compose.onNodeWithText("退出登录").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1,exits) }
        for (label in listOf("退出预览", "公告中心", "问卷中心", "匿名使用统计", "地图服务", "学校适配", "检查更新")) {
            compose.onNodeWithText(label).assertDoesNotExist()
        }
        compose.onNodeWithText("退出当前账号").assertDoesNotExist()
    }
}
