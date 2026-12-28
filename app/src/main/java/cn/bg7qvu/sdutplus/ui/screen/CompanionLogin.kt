package cn.bg7qvu.sdutplus.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.study.*
import cn.bg7qvu.sdutplus.ui.system.*
import cn.bg7qvu.sdutplus.webview.X5ProfileCookies
import kotlinx.coroutines.*

@Composable
internal fun CompanionLogin(account: String, dismiss: () -> Unit, save: (List<LearningItem>) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sessions = UserManager.getInstance().sessionState
    val token = remember { sessions.token }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf<Pair<CompanionSession, List<LearningItem>>?>(null) }
    GlassSubpage(onDismiss = dismiss) { close ->
        GlassPageScaffold("课程伴侣", onBack = close) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState())
                .padding(PagePadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("请使用课程伴侣 App 的账号和密码登录优慕课。密码仅用于本次登录，不会保存。切换账号前请先解除关联。")
                OutlinedTextField(username, { username = it }, Modifier.fillMaxWidth(), enabled = !busy,
                    label = { Text("课程伴侣账号") }, singleLine = true)
                OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), enabled = !busy,
                    label = { Text("密码") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                Button(enabled = !busy && username.isNotBlank() && password.isNotBlank(), onClick = {
                    busy = true
                    message = ""
                    scope.launch {
                        try {
                            val session = CompanionSession()
                            val rows = session.read(username, password)
                            if (sessions.isCurrent(token)) draft = session to rows
                        } catch (e: CancellationException) { throw e }
                        catch (_: CompanionSession.Rejected) { message = "登录失败，请核对课程伴侣账号和密码。请使用课程伴侣 App 的登录信息。" }
                        catch (_: Exception) {
                            message = "未能登录或读取完整列表，请检查网络后重试。原数据已保留。"
                        } finally { password = ""; busy = false }
                    }
                }) { Text(if (busy) "正在登录并读取…" else "登录并读取作业、测试和互评") }
                if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
            }
        }
        draft?.let { (session, rows) ->
            SystemConfirmDialog("导入课程伴侣任务",
                "共 ${rows.size} 项。请确认登录的是本人账号。原有移动端待办中未返回的任务将标为待确认。",
                onConfirm = {
                    draft = null
                    if (sessions.isCurrent(token) && token.accountStorageKey == account) {
                        try {
                            LearningProfiles.retire(context, account, LearningSite.ETC)
                            val name = LearningProfiles.get(context, account, LearningSite.ETC)
                            for (cookie in session.cookies()) {
                                X5ProfileCookies.setCookie(context, name, "https://etcnew.sdut.edu.cn" + cookie.path, cookie.toString())
                            }
                            X5ProfileCookies.flush()
                            save(rows)
                            close()
                        } catch (_: Exception) { message = "未能保存登录状态，请重试。" }
                    }
                }, onDismiss = { draft = null }, confirmText = "确认导入")
        }
    }
}
