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
    var signingIn by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var charge by remember { mutableStateOf<Meter?>(null) }
    var remove by remember { mutableStateOf<Meter?>(null) }
    var portal by remember { mutableStateOf<EnergyPage?>(null) }
    val limits = listOf(5, 10, 15, 20, 30, 50)
    fun update(change: (EnergyState) -> EnergyState) = EnergyStore.update(c, token, change)
    fun refresh() {
        scope.launch {
            if (EnergyStore.refresh(c, token, true)) portal = EnergyPage.Login
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(SectionSpacing)) {
        for (meter in state.meters) InsetGroupedSection(header = meter.title) {
            InsetGroupedRow("剩余 ${meter.kwh} 度", subtitle = meter.summary(),
                titleColor = if (meter in state.alerts) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            InsetGroupedRow("充值电费", onClick = { charge = meter })
            InsetGroupedRow("移除宿舍", showDivider = false, onClick = { remove = meter })
        }
        InsetGroupedSection(header = "宿舍电量") {
            if (state.meters.isEmpty()) InsetGroupedRow("尚未添加宿舍", subtitle = "仅查询照明插座", showDivider = false)
            else InsetGroupedRow(if (refreshing) "正在刷新…" else "刷新电量", enabled = !refreshing,
                showDivider = false, onClick = ::refresh)
        }
        SystemPrimaryButton("添加宿舍", { adding = true }, Modifier.fillMaxWidth())
        InsetGroupedSection(footer = "自动刷新会在进入 App 时检查，并在后台约每小时查询一次；系统省电可能延迟。学校每小时更新一次。开启监控后，低于阈值的宿舍会出现在「全部」顶部。") {
            InsetGroupedRow("自动刷新电量", trailing = {
                LiquidSwitch(checked = state.autoRefresh, onCheckedChange = { enabled ->
                    update { it.copy(autoRefresh = enabled) }
                })
            })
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
            InsetGroupedRow(if (signingIn) "正在统一认证…" else "后勤服务登录",
                subtitle = "优先使用当前账号保存的统一认证信息", enabled = !signingIn,
                onClick = {
                    signingIn = true
                    scope.launch {
                        try {
                            if (EnergyAuth.restore(c, token, manual = true)) {
                                if (state.meters.isNotEmpty()) refresh()
                                else GlassToaster.show("统一认证已完成，请添加宿舍")
                            } else portal = EnergyPage.Login
                        } finally { signingIn = false }
                    }
                }, showDivider = false)
        }

    }
    if (adding) AddMeter(token, { adding = false }) { meter ->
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
        EnergyPortal(token, page) { verified ->
            portal = null
            if (state.meters.isNotEmpty() && (verified || page is EnergyPage.Pay)) {
                scope.launch { EnergyStore.refresh(c, token, true) }
            }
        }
    }
}

@Composable
private fun AddMeter(token: SessionToken, dismiss: () -> Unit, save: (Meter) -> Unit) {
    val context = LocalContext.current
    val labels = listOf("校区", "楼栋", "楼层", "房间")
    var path by remember { mutableStateOf(emptyList<EnergyOption>()) }
    var forms by remember { mutableStateOf(emptyList<EnergyForm>()) }
    var result by remember { mutableStateOf<Meter?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var failure by remember { mutableStateOf<String?>(null) }
    var login by remember { mutableStateOf(false) }
    var manualQuery by remember { mutableStateOf(false) }
    var prompted by remember { mutableStateOf(false) }
    var activeBrowser by remember { mutableStateOf<EnergyBrowser?>(null) }
    DisposableEffect(token) { onDispose { activeBrowser?.close() } }
    var loading by remember { mutableStateOf(true) }
    LaunchedEffect(path, retry) {
        loading = true
        failure = null
        try {
            val browser = activeBrowser ?: EnergyBrowser(energyView(context, token.accountStorageKey)).also { activeBrowser = it }
            val form = browser.flow.query(context, token, path, manual = true)
            if (path.size == 4) result = form.reading(path)
            else {
                require(form.options(path.size).isNotEmpty())
                forms = forms.take(path.size) + form
            }
        } catch (e: CancellationException) { throw e }
        catch (_: EnergyLoginRequired) {
            failure = "学校要求统一认证，请登录后继续查询。"
            if (!prompted) { prompted = true; login = true }
        }
        catch (e: EnergyQueryError) { failure = e.detail }
        catch (_: Exception) { failure = "未能核对照明插座或房间信息，请重选宿舍或重试。" }
        finally {
            if (failure != null || result != null) { activeBrowser?.close(); activeBrowser = null }
            loading = false
        }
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
                failure?.let { message ->
                    Text(message)
                    SystemSecondaryButton("重试", { retry++ })
                    if (path.size == 4) {
                        SystemSecondaryButton("在学校网页查询", { manualQuery = true })
                    } else {
                        SystemSecondaryButton("后勤服务登录", { login = true })
                    }
                }
            }
        }
    }
    if (manualQuery) EnergyPortal(token, EnergyPage.Query(path) { meter ->
        result = meter
        failure = null
        manualQuery = false
    }) { manualQuery = false }
    if (login) EnergyPortal(token, EnergyPage.Login) { verified ->
        login = false
        if (verified) retry++
    }
}
