package cn.bg7qvu.sdutplus.ui.system

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.bg7qvu.sdutplus.BuildConfig
import cn.bg7qvu.sdutplus.webview.OfflineX5Engine
import kotlin.system.exitProcess

object FirstColdStartPolicy {
    private const val PREFS_NAME = "app_prefs"
    const val KEY_HAS_SEEN_COLD_START_PROMPT = "has_seen_cold_start_full_feature_prompt_v1"

    fun hasSeen(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_HAS_SEEN_COLD_START_PROMPT, false)

    fun shouldShow(context: Context, isUiPreview: Boolean = BuildConfig.UI_PREVIEW): Boolean =
        !isUiPreview && !hasSeen(context)

    fun markSeen(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_HAS_SEEN_COLD_START_PROMPT, true)
            .apply()
    }

    fun restartApplication(context: Context) {
        markSeen(context)
        val app = context.applicationContext
        val launchIntent = app.packageManager.getLaunchIntentForPackage(app.packageName)
        val component = launchIntent?.component
        if (component != null) {
            app.startActivity(Intent.makeRestartActivityTask(component))
            Process.killProcess(Process.myPid())
            exitProcess(0)
        }
    }
}

@Composable
fun FirstColdStartPrompt(
    hasUnifiedCredential: Boolean,
    engineStatus: OfflineX5Engine.EngineStatus,
    supportedAbis: Array<String> = Build.SUPPORTED_ABIS,
    onLater: () -> Unit,
    onRelogin: () -> Unit,
    onRestart: () -> Unit
) {
    val supportsOfflineX5 = OfflineX5Engine.resolveOfflineSpec(supportedAbis) != null
    val kernelSummary = when {
        engineStatus.isX5Active -> "离线 X5 内核已就绪"
        engineStatus.offlineInstallCode == 200 -> "离线 X5 内核已部署完成，重启应用后生效"
        supportsOfflineX5 -> "离线 X5 内核正在后台初始化，完成后重启即可生效"
        else -> "当前设备使用系统网页内核兼容模式"
    }
    val authSummary = if (hasUnifiedCredential) "已保存统一身份认证凭据" else "当前尚未绑定统一身份认证账密"
    val primaryActionIsRelogin = !hasUnifiedCredential
    val primaryLabel = if (primaryActionIsRelogin) "重新登录" else "重启应用"

    SystemDialog(
        onDismissRequest = onLater,
        title = {
            Text(
                text = "完整功能启用提醒",
                fontSize = 19.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.SemiBold
            )
        },
        dismissButton = {
            SystemDialogButton(
                onClick = onLater,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            ) {
                Text("稍后", fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            SystemDialogButton(
                primary = true,
                onClick = if (primaryActionIsRelogin) onRelogin else onRestart,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            ) {
                Text(primaryLabel, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    ) {
        Column(
            modifier = Modifier.testTag("first-cold-start-prompt"),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "首次冷启动会自动部署离线 X5 网页内核，重启应用并完成统一身份认证登录后，即可使用自动续登、宿舍电量刷新与校园轻应用等完整功能。",
                fontSize = 15.sp,
                lineHeight = 23.sp,
                textAlign = TextAlign.Center
            )
            Text(
                text = "$kernelSummary · $authSummary",
                fontSize = 13.sp,
                lineHeight = 19.sp,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
