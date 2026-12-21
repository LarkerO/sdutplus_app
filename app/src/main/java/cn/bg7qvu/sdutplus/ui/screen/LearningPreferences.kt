package cn.bg7qvu.sdutplus.ui.screen

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import cn.bg7qvu.sdutplus.study.*
import cn.bg7qvu.sdutplus.ui.system.*
import kotlinx.coroutines.launch

@Composable
internal fun LearningPreferences(account: String, data: Map<LearningSite, LearningData>, now: Long) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    var automatic by remember(account) { mutableStateOf(LearningDeadlines.automatic(context, account)) }
    var mode by remember(account) { mutableStateOf(LearningDeadlines.mode(context, account)) }
    var allowed by remember { mutableStateOf(LearningDeadlines.enabled(context)) }
    val running by LearningSync.running.collectAsState()
    val future = remember(data, mode, now) { DeadlinePlan.build(data, mode, now).filter { it.at > now } }
    var requested by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = LearningDeadlines.enabled(context)
        LearningDeadlines.refresh(context)
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                allowed = LearningDeadlines.enabled(context)
                LearningDeadlines.refresh(context)
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    Column(verticalArrangement = Arrangement.spacedBy(SectionSpacing)) {
        InsetGroupedSection(header = "作业截止提醒", footer = "仅提醒可确认未完成且有截止时间的任务。系统省电策略可能推迟通知。") {
            SystemSegmentedControl(DeadlineMode.entries.map { it.label }, mode.ordinal, {
                mode = DeadlineMode.entries[it]
                LearningDeadlines.setMode(context, account, mode)
            }, modifier = Modifier.fillMaxWidth().padding(12.dp))
            if (!allowed && mode != DeadlineMode.OFF) {
                InsetGroupedRow("开启通知权限", subtitle = "通知已关闭，当前无法发送提醒", showDivider = false,
                    onClick = {
                        if (Build.VERSION.SDK_INT >= 33 && !requested) {
                            requested = true
                            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            val intent = if (Build.VERSION.SDK_INT >= 26)
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                            else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                            runCatching { context.startActivity(intent) }.onFailure { GlassToaster.show("请在系统设置中开启通知") }
                        }
                    })
            } else InsetGroupedRow(if (mode == DeadlineMode.OFF) "已关闭截止提醒" else "计划提醒 ${future.size} 次",
                subtitle = future.firstOrNull()?.let { "下一次 " + learningTime(it.at) }, showDivider = false)
        }
        InsetGroupedSection(header = "自动同步", footer = "使用已导入平台的登录状态，有网时约每 30 分钟更新一次。仅更新平台支持的列表，登录过期后请手动登录。") {
            InsetGroupedRow("后台自动同步", trailing = { LiquidSwitch(checked = automatic, onCheckedChange = {
                automatic = it
                LearningDeadlines.setAutomatic(context, account, it)
            }) })
            val available = data.any { (site, source) -> source.synced > 0 && LearningProfiles.existing(context, account, site) != null }
            InsetGroupedRow(if (running) "同步中…" else "立即同步已关联平台",
                subtitle = if (available) "学习通作业、智慧树聚合待办、课程伴侣任务" else "请先登录平台并导入数据",
                enabled = !running && available, showDivider = false,
                onClick = { scope.launch { LearningSync.run(context.applicationContext, true) } })
        }
    }
}
