package cn.bg7qvu.sdutplus.ui.route

import androidx.compose.runtime.Composable
import cn.bg7qvu.sdutplus.academic.AcademicGatewayFactory
import cn.bg7qvu.sdutplus.manager.UserManager

@Composable
fun GradesRoute(isActive: Boolean = true) {
    val school = UserManager.getInstance().currentSchool ?: return
    if (AcademicGatewayFactory.supports(school)) AcademicGradesRoute(school, isActive)
}
