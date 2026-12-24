package cn.bg7qvu.sdutplus.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.bg7qvu.sdutplus.ui.system.*

internal enum class SignInMethod { Unified, Academic, Web }

@Composable
internal fun SignedOutPage(route: String, onLogin: (SignInMethod) -> Unit) {
    val (title, description) = when (route) {
        "app.services" -> "功能" to "登录后查看教学执行计划，使用图书馆座位预约和智慧体育。"
        "app.tasks" -> "待办" to "登录后，在设置中的「课程与平台」关联学习通、智慧树或课程伴侣。"
        "app.grades" -> "成绩" to "登录后查看各学期成绩和考试安排。"
        else -> "课表" to "登录后同步本学期课表，查看上课时间和教室。"
    }
    GlassPageScaffold(title) { padding ->
        Column(Modifier.fillMaxSize().wrapContentWidth().widthIn(max = 600.dp)
            .verticalScroll(rememberScrollState()).padding(padding).padding(PagePadding),
            verticalArrangement = Arrangement.spacedBy(SectionSpacing)) {
            SystemCard(Modifier.fillMaxWidth()) {
                Text("山东理工大学", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Text(description, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(24.dp))
                SystemPrimaryButton("统一认证登录", { onLogin(SignInMethod.Unified) }, Modifier.fillMaxWidth().height(52.dp))
                Spacer(Modifier.height(8.dp))
                Text("推荐使用统一认证账号，支持自动续登。", style = MaterialTheme.typography.bodySmall)
            }
            InsetGroupedSection(header = "其他登录方式") {
                InsetGroupedRow("教务系统独立密码", subtitle = "使用学号和新正方密码",
                    onClick = { onLogin(SignInMethod.Academic) })
                InsetGroupedRow("统一认证网页登录", subtitle = "在学校网页完成验证，不保存密码",
                    showDivider = false, onClick = { onLogin(SignInMethod.Web) })
            }
        }
    }
}
