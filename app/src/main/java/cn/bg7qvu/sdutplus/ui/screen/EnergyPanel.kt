package cn.bg7qvu.sdutplus.ui.screen

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cn.bg7qvu.sdutplus.manager.SessionToken
import cn.bg7qvu.sdutplus.study.*
import cn.bg7qvu.sdutplus.ui.system.*
import kotlinx.coroutines.*

internal fun Meter.summary() = "照明插座 · " + (if (failed) "更新失败，上次 " else "") +
    learningTime(updated) + " 查询"

@Composable
internal fun EnergyPanel(token: SessionToken, state: EnergyState) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val refreshing by EnergyStore.refreshing.collectAsState()
    var adding by remember { mutableStateOf(false) }
    var charge by remember { mutableStateOf<Meter?>(null) }
    var remove by remember { mutableStateOf<Meter?>(null) }
    var portal by remember { mutableStateOf<EnergyPage?>(null) }
    val limits = listOf(5, 10, 15, 20, 30, 50)
    fun update(change: (EnergyState) -> EnergyState) = EnergyStore.update(c, token, change)
    fun refresh() { scope.launch { EnergyStore.refresh(c, token, true) } }

    Column(verticalArrangement = Arrangement.spacedBy(SectionSpacing)) {
        SystemPrimaryButton("添加宿舍", { adding = true }, Modifier.fillMaxWidth())
        InsetGroupedSection(footer = "学校每小时更新一次。开启监控后，低于阈值的宿舍会出现在「全部」顶部。") {
            InsetGroupedRow("监控低电量", trailing = {
                LiquidSwitch(checked = state.monitor, onCheckedChange = { enabled ->
                    update { it.copy(monitor = enabled) }
                })
            })
            if (state.monitor) InsetGroupedRow("提醒阈值", trailing = {
                SystemPicker(limits.map { "低于 $it 度" }, limits.indexOf(state.limit),
                    { index -> update { it.copy(limit = limits[index]) } }, Modifier.width(144.dp))
            })
            InsetGroupedRow("缴费记录", onClick = { portal = EnergyPage.Records })
            InsetGroupedRow("后勤服务登录", subtitle = "查询失败时，完成学校认证后重试",
                onClick = { portal = EnergyPage.Login }, showDivider = false)
        }
        InsetGroupedSection(header = "宿舍电量") {
            if (state.meters.isEmpty()) InsetGroupedRow("尚未添加宿舍", subtitle = "仅查询照明插座", showDivider = false)
            else InsetGroupedRow(if (refreshing) "正在刷新…" else "刷新电量", enabled = !refreshing,
                showDivider = false, onClick = ::refresh)
        }
        for (meter in state.meters) InsetGroupedSection(header = meter.title) {
            InsetGroupedRow("剩余 ${meter.kwh} 度", subtitle = meter.summary(),
                titleColor = if (meter in state.alerts) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            InsetGroupedRow("充值电费", onClick = { charge = meter })
            InsetGroupedRow("移除宿舍", showDivider = false, onClick = { remove = meter })
        }
    }
    if (adding) AddMeter(token, { adding = false }, { portal = EnergyPage.Login }) { meter ->
        update { it.put(meter) }
        adding = false
    }
    charge?.let { meter ->
        SystemConfirmDialog("充值电费", "${meter.title} · 照明插座。请在学校页面核对并提交金额。财务系统 cwcwx.sdut.edu.cn 使用未加密的 HTTP，请勿在该页输入密码或银行卡信息。",
            { charge = null; portal = EnergyPage.Pay(meter) }, { charge = null }, "进入充值")
    }
    remove?.let { meter ->
        SystemConfirmDialog("移除宿舍", "停止查询 ${meter.title} 并清除本地电量记录？", {
            update { state -> state.copy(meters = state.meters.filterNot { it.choices == meter.choices }) }
            remove = null
        }, { remove = null }, "移除")
    }
    portal?.let { page ->
        EnergyPortal(token.accountStorageKey, page) {
            portal = null
            if (adding) adding = false
            if (state.meters.isNotEmpty() && page != EnergyPage.Records) refresh()
        }
    }
}

@Composable
private fun AddMeter(token: SessionToken, dismiss: () -> Unit, login: () -> Unit, save: (Meter) -> Unit) {
    val context = LocalContext.current
    val labels = listOf("校区", "楼栋", "楼层", "房间")
    var path by remember { mutableStateOf(emptyList<EnergyOption>()) }
    var forms by remember { mutableStateOf(emptyList<EnergyForm>()) }
    var result by remember { mutableStateOf<Meter?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(path, retry) {
        loading = true
        failed = false
        try {
            val client = EnergyStore.client(context, token.accountStorageKey)
            val form = if (path.isEmpty()) client.start() else client.load(forms[path.lastIndex].next(path))
            if (path.size == 4) result = form.reading(path)
            else {
                require(form.options(path.size).isNotEmpty())
                forms = forms.take(path.size) + form
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
        finally { loading = false }
    }
    GlassSubpage(onDismiss = dismiss) { close ->
        GlassPageScaffold("添加宿舍", subtitle = "照明插座", onBack = close) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .padding(horizontal = PagePadding), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                forms.forEachIndexed { level, form ->
                    val options = form.options(level)
                    SystemPicker(options.map { it.label }, options.indexOf(path.getOrNull(level)).takeIf { it >= 0 },
                        { index ->
                            if (path.getOrNull(level) != options[index]) {
                                result = null
                                forms = forms.take(level + 1)
                                path = path.take(level) + options[index]
                            }
                        }, Modifier.fillMaxWidth(), label = labels[level], enabled = !loading)
                }
                if (loading) Text(if (path.size == 4) "正在查询电量…" else "正在加载${labels[path.size]}…")
                result?.let { meter ->
                    Text("照明插座 · 剩余 ${meter.kwh} 度")
                    SystemPrimaryButton("确认添加", { save(meter) }, Modifier.fillMaxWidth())
                }
                if (failed) {
                    Text("无法获取宿舍信息，请检查网络、重新选择或登录后勤服务。")
                    SystemSecondaryButton("重试", { retry++ })
                    SystemSecondaryButton("后勤服务登录", login)
                }
            }
        }
    }
}
