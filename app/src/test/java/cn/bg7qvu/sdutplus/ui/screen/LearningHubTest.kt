package cn.bg7qvu.sdutplus.ui.screen

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.study.*
import cn.bg7qvu.sdutplus.ui.system.GlassOverlayHost
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
// Exercise navigation using the app's pre-31 fallback. Robolectric has no EGL display.
@Config(sdk = [28], application = Application::class)
class LearningHubTest {
    @get:Rule val compose = createComposeRule()

    @Test fun accountTasksCanBeFilteredHiddenAndRestored() {
        val app = RuntimeEnvironment.getApplication()
        val user = UserManager.getInstance()
        user.init(app)
        val school = user.supportedSchools.first()
        user.currentSchool = school
        user.studentId = "synthetic-learner"
        val account = user.currentAccountStorageKey
        val token = user.sessionState.replace(account)
        val owner = AcademicDataScope.forSchool(account, school)
        val store = AcademicSnapshotStore.from(app, user.sessionState)
        for (site in listOf(LearningSite.CX,LearningSite.ZHS)) {
            val task = LearningItem("1","模拟课程","1",site.label+"样例","作业",WorkState.OPEN,null,site.entry)
            assertTrue(store.save(owner,"learning-v1",site.name,LearningData(listOf(task),synced=1).json(),token))
        }
        val tasks = androidx.compose.runtime.mutableStateOf(true)
        compose.setContent {
            MaterialTheme { GlassOverlayHost {
                if (tasks.value) LearningEntry(tasksOnly = true) else SettingsScreen(studentName="模拟",studentId="synthetic",schoolName="模拟学校",
                    onSchoolSelect={},onCookieConfig={},onClearCache={},onCheckUpdate={},onAbout={},onCredits={},onLogout={})
            } }
        }
        compose.waitUntil(10000) { compose.onAllNodesWithText("待完成 2 项").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("课程").assertDoesNotExist()
        compose.onNodeWithText("按课程分组").assertDoesNotExist()
        compose.onNodeWithText("显示已完成和已截止").assertDoesNotExist()
        compose.onNode(hasText("能源") and hasClickAction()).performClick()
        compose.onNodeWithText("添加宿舍").assertExists()
        compose.onNodeWithText("监控低电量").assertExists()
        compose.onNodeWithText("缴费记录").assertExists()
        compose.onNodeWithText("学习通样例").assertDoesNotExist()
        compose.onNode(hasText("全部") and hasClickAction()).performClick()
        compose.onNodeWithText("学习通样例").assertExists()
        compose.onNodeWithText("智慧树样例").assertExists()
        compose.onNode(hasText("学习通") and hasClickAction()).performClick()
        compose.onNodeWithText("智慧树样例").assertDoesNotExist()
        compose.runOnIdle { tasks.value = false }
        compose.waitUntil(10000) { compose.onAllNodes(hasText("课程与平台") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("课程与平台").performScrollTo().performClick()
        compose.onNodeWithText("待办").assertDoesNotExist()
        compose.onNodeWithText("按课程分组").assertExists()
        compose.onNodeWithText("显示已完成和已截止").assertExists()
        compose.onNode(hasText("学习通") and hasClickAction()).performClick()
        compose.onNodeWithText("隐藏这门课的待办").performScrollTo().performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("恢复待办").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("恢复待办").performScrollTo().performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("隐藏这门课的待办").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.onNodeWithText("平台").performClick()
        compose.onNodeWithText("作业截止提醒").assertExists()
        compose.onNodeWithText("仅 2 小时").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(LearningDeadlines.mode(app,account) == DeadlineMode.SHORT) }
        compose.onNodeWithText("关闭").performScrollTo().performClick()
        compose.runOnIdle { assertTrue(LearningDeadlines.mode(app,account) == DeadlineMode.OFF) }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("登录与同步"))
        compose.onAllNodesWithText("登录与同步").onFirst().assertExists()
    }
}
