package cn.bg7qvu.sdutplus.ui.route

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cn.bg7qvu.sdutplus.ui.system.SystemEmptyState
import cn.bg7qvu.sdutplus.ui.system.SystemTopBar

@Composable internal fun AcademicCapabilityUnavailable(title: String, message: String, onOpenSchool: (() -> Unit)? = null) {
    Column(Modifier.fillMaxSize()) {
        SystemTopBar(title = title)
        Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
            SystemEmptyState(title = "当前功能不可用", message = message) {
                if (onOpenSchool != null) cn.bg7qvu.sdutplus.ui.system.SystemSecondaryButton("打开学校网页", onOpenSchool)
            }
        }
    }
}
