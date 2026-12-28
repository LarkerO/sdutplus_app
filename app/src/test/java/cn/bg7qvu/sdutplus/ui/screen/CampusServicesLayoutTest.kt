package cn.bg7qvu.sdutplus.ui.screen

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollToNodeAction
import cn.bg7qvu.sdutplus.ui.theme.CourseSelectorTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = Application::class)
class CampusServicesLayoutTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun tabsAreOrderedCommonSportsDormAndItemsFollowRequestedTopToBottomOrder() {
        composeRule.setContent {
            CourseSelectorTheme {
                CampusServices(account = "sdut__22110000000")
            }
        }

        val commonBounds = composeRule.onNodeWithText("常用").fetchSemanticsNode().boundsInRoot
        val sportsBounds = composeRule.onNodeWithText("体育").fetchSemanticsNode().boundsInRoot
        val dormBounds = composeRule.onNodeWithText("宿舍").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Expected tabs left-to-right [常用][体育][宿舍], got ${commonBounds.left}, ${sportsBounds.left}, ${dormBounds.left}",
            commonBounds.left < sportsBounds.left && sportsBounds.left < dormBounds.left
        )

        // [常用] tab (default): 掌上理工服务 first, then 教务 and 图书馆 below.
        composeRule.onNodeWithText("掌上理工服务").assertIsDisplayed()
        val listNode = composeRule.onNode(hasScrollToNodeAction())
        listNode.performScrollToNode(hasText("教学执行计划查看"))
        composeRule.onNodeWithText("教学执行计划查看").assertIsDisplayed()
        listNode.performScrollToNode(hasText("座位预约"))
        composeRule.onNodeWithText("座位预约").assertIsDisplayed()
        val academicTop = composeRule.onNodeWithText("教学执行计划查看").fetchSemanticsNode().boundsInRoot.top
        val libraryTop = composeRule.onNodeWithText("座位预约").fetchSemanticsNode().boundsInRoot.top
        val lysoftNodes = composeRule.onAllNodes(hasText("掌上理工服务")).fetchSemanticsNodes()
        assertTrue(lysoftNodes.isEmpty() || lysoftNodes.first().boundsInRoot.top < academicTop)
        assertTrue(academicTop < libraryTop)

        // Switch to [体育]: 本学期有效校园跑次数 first, then 体测 (智慧体育).
        composeRule.onNodeWithText("体育").performClick()
        composeRule.onNodeWithText("有效总次数").assertIsDisplayed()
        composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("体测预约与改约"))
        composeRule.onNodeWithText("体测预约与改约").assertIsDisplayed()
        val fitnessTop = composeRule.onNodeWithText("体测预约与改约").fetchSemanticsNode().boundsInRoot.top
        val runNodesAfterScroll = composeRule.onAllNodes(hasText("有效总次数")).fetchSemanticsNodes()
        assertTrue(
            "Expected campus run above fitness test",
            runNodesAfterScroll.isEmpty() || runNodesAfterScroll.first().boundsInRoot.top < fitnessTop
        )
    }
}
