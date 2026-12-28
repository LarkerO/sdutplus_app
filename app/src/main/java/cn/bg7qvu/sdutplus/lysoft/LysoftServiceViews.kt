package cn.bg7qvu.sdutplus.lysoft

import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Assignment
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.LockReset
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.bg7qvu.sdutplus.LoginActivity
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.ui.system.GlassPageScaffold
import cn.bg7qvu.sdutplus.ui.system.GlassSubpage
import cn.bg7qvu.sdutplus.ui.system.GlassTextField
import cn.bg7qvu.sdutplus.ui.system.GlassToaster
import cn.bg7qvu.sdutplus.ui.system.InsetGroupedRow
import cn.bg7qvu.sdutplus.ui.system.InsetGroupedSection
import cn.bg7qvu.sdutplus.ui.system.LocalRequestSessionRecovery
import cn.bg7qvu.sdutplus.ui.system.PagePadding
import cn.bg7qvu.sdutplus.ui.system.SectionSpacing
import cn.bg7qvu.sdutplus.ui.system.SystemCard
import cn.bg7qvu.sdutplus.ui.system.SystemDialog
import cn.bg7qvu.sdutplus.ui.system.SystemDialogButton
import cn.bg7qvu.sdutplus.ui.system.glassBorderColor
import cn.bg7qvu.sdutplus.ui.system.glassSurfaceColor
import coil.compose.SubcomposeAsyncImage

private const val DEFAULT_FORGET_PASSWORD_URL =
    "https://authserver.sdut.edu.cn/authserver/getBackPasswordMainPage.do"

@Composable
fun rememberLysoftController(
    account: String,
    autoSync: Boolean = true
): Pair<AccountLysoftController, CampusUiState> {
    val context = LocalContext.current
    val controller = remember(context, account) {
        LysoftSessionManager.forAccount(context, account)
    }
    val state by controller.uiState.collectAsState()
    val session by UserManager.getInstance().sessionState.state.collectAsState()
    LaunchedEffect(controller, session.token, autoSync) {
        if (autoSync) {
            controller.ensureSynced(session.token)
        }
    }
    return controller to state
}

/**
 * LazyColumn items for `[功能][常用]` (`CampusServices.kt` tab index 0), merging
 * `MobileSDUTLite`'s home service directory (`常用服务`, search, refresh, categorized `全部服务`)
 * with unified authentication auto-renewal.
 */
internal fun LazyListScope.lightAppsDirectoryItems(
    state: CampusUiState,
    controller: AccountLysoftController,
    onManageApp: (LightAppItem) -> Unit,
    onReloginUnified: () -> Unit
) {
    item(key = "lysoft-header-search") {
        val keyboard = LocalSoftwareKeyboardController.current
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "掌上理工服务",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "一卡通、请假、借阅与校内轻应用 · 复用统一登录续登",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = { controller.refreshApps() },
                    enabled = !state.isBusy
                ) {
                    if (state.isRefreshingApps) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = "刷新掌上理工服务")
                    }
                }
            }

            GlassTextField(
                value = state.searchQuery,
                onValueChange = controller::updateSearchQuery,
                placeholder = "搜索掌上理工校园服务（如一卡通、请假、借阅）",
                leadingIcon = Icons.Default.Search,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                trailing = if (state.searchQuery.isNotEmpty()) ({
                    IconButton(
                        onClick = { controller.updateSearchQuery("") },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "清空搜索", modifier = Modifier.size(18.dp))
                    }
                }) else null,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (!state.bannerMessage.isNullOrBlank()) {
        item(key = "lysoft-banner") {
            SystemCard(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = state.bannerMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.needsUnifiedRelogin) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (state.needsUnifiedRelogin) {
                            TextButton(onClick = onReloginUnified) {
                                Text("重新验证统一登录")
                            }
                        }
                        TextButton(onClick = { controller.refreshApps() }, enabled = !state.isBusy) {
                            Text("重试")
                        }
                    }
                }
            }
        }
    }

    if (state.searchQuery.isBlank() && state.favorites.isNotEmpty()) {
        item(key = "lysoft-favorites") {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LysoftSectionHeading("常用服务", "长按可管理")
                LysoftServiceGrid(
                    apps = state.favorites,
                    state = state,
                    onOpen = controller::openLightApp,
                    onManage = onManageApp
                )
            }
        }
    }

    if (state.apps.isEmpty()) {
        item(key = "lysoft-empty") {
            SystemCard(Modifier.fillMaxWidth()) {
                if (state.isBusy) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text("正在同步掌上理工校园服务…", style = MaterialTheme.typography.bodyMedium)
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text("暂未加载到掌上理工服务", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (state.needsUnifiedRelogin) "请先验证统一身份认证账号密码"
                            else "点击下方按钮重新加载，或确认校园网连接正常",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        if (state.needsUnifiedRelogin) {
                            TextButton(onClick = onReloginUnified) { Text("验证统一登录") }
                        } else {
                            TextButton(onClick = { controller.refreshApps() }) { Text("重新加载") }
                        }
                    }
                }
            }
        }
    } else if (state.visibleGroups.isEmpty()) {
        item(key = "lysoft-no-search-results") {
            SystemCard(Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("没有找到匹配的校园服务", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "试试一卡通、请假、借阅或其他关键词",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(onClick = { controller.updateSearchQuery("") }) { Text("清空搜索") }
                }
            }
        }
    } else {
        item(key = "lysoft-all-heading") {
            LysoftSectionHeading(
                title = if (state.searchQuery.isBlank()) "全部服务" else "搜索结果",
                detail = "${state.visibleGroups.sumOf { it.apps.size }} 项"
            )
        }
        state.visibleGroups.forEach { group ->
            item(key = "lysoft-section-${group.groupId}") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = group.groupName,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                    LysoftServiceGrid(
                        apps = group.apps,
                        state = state,
                        onOpen = controller::openLightApp,
                        onManage = onManageApp
                    )
                }
            }
        }
        if (state.searchQuery.isBlank()) {
            item(key = "lysoft-footer") {
                Text(
                    text = "长按服务图标可添加或移出常用服务",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
fun LightAppManageDialog(
    app: LightAppItem?,
    state: CampusUiState,
    controller: AccountLysoftController,
    onDismiss: () -> Unit
) {
    val target = app ?: return
    val isFav = target.yyid in state.favoriteIds
    SystemDialog(
        onDismissRequest = onDismiss,
        title = { Text(target.name) },
        dismissButton = {
            SystemDialogButton(onClick = onDismiss) { Text("取消") }
        }
    ) {
        InsetGroupedSection {
            InsetGroupedRow(
                icon = if (isFav) Icons.Outlined.StarOutline else Icons.Outlined.Star,
                iconTint = Color(0xFFFF9F0A),
                title = if (isFav) "从常用服务移除" else "添加到常用服务",
                onClick = {
                    controller.toggleFavorite(target)
                    onDismiss()
                }
            )
            InsetGroupedRow(
                icon = Icons.Outlined.OpenInNew,
                iconTint = MaterialTheme.colorScheme.primary,
                title = "打开服务",
                subtitle = target.lxBadge,
                showDivider = false,
                onClick = {
                    onDismiss()
                    controller.openLightApp(target)
                }
            )
        }
    }
}

@Composable
fun triggerUnifiedAuthRecovery(): () -> Unit {
    val context = LocalContext.current
    val requestRecovery = LocalRequestSessionRecovery.current
    return {
        val userManager = UserManager.getInstance()
        val token = userManager.sessionState.token
        if (requestRecovery != null && userManager.canAutoRelogin()) {
            requestRecovery(token)
        } else {
            context.startActivity(
                Intent(context, LoginActivity::class.java).apply {
                    putExtra("force_relogin", userManager.isLoggedIn)
                    putExtra(LoginActivity.EXTRA_RETURN_TO_CALLER, true)
                }
            )
        }
    }
}

@Composable
private fun LysoftSectionHeading(title: String, detail: String? = null) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        detail?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LysoftServiceGrid(
    apps: List<LightAppItem>,
    state: CampusUiState,
    onOpen: (LightAppItem) -> Unit,
    onManage: (LightAppItem) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val cardShape = RoundedCornerShape(22.dp)
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(glassSurfaceColor())
            .border(0.5.dp, glassBorderColor(), cardShape)
            .padding(8.dp)
    ) {
        val columns = when {
            maxWidth >= 560.dp -> 6
            maxWidth < 300.dp -> 3
            else -> 4
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            apps.chunked(columns).forEach { rowApps ->
                Row(Modifier.fillMaxWidth()) {
                    rowApps.forEach { app ->
                        val tileShape = RoundedCornerShape(16.dp)
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(tileShape)
                                .combinedClickable(
                                    enabled = !state.isBusy,
                                    onClick = { onOpen(app) },
                                    onLongClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        onManage(app)
                                    }
                                )
                                .padding(horizontal = 4.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                LysoftServiceIcon(app)
                                if (state.openingAppId == app.yyid) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        strokeWidth = 2.dp
                                    )
                                }
                            }
                            Text(
                                text = app.name,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                maxLines = 2,
                                minLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    repeat(columns - rowApps.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun LysoftServiceIcon(app: LightAppItem, modifier: Modifier = Modifier) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.3f
    val accent = when {
        app.name.contains("卡") -> if (dark) Color(0xFF91B8FF) else Color(0xFF427FE5)
        app.name.contains("课") -> if (dark) Color(0xFFC2AAFF) else Color(0xFF8A65D5)
        serviceCategory(app) == "校园生活" -> if (dark) Color(0xFF83D6C2) else Color(0xFF219D83)
        serviceCategory(app) == "图书资源" -> if (dark) Color(0xFFFFCB8B) else Color(0xFFCD8C38)
        else -> if (dark) Color(0xFF99C8EA) else Color(0xFF4B91BD)
    }
    val icon = when {
        app.name.contains("课") -> Icons.Outlined.CalendarMonth
        app.name.contains("考试") -> Icons.Outlined.Assignment
        app.name.contains("卡") -> Icons.Outlined.AccountBalanceWallet
        app.name.contains("借阅") || app.name.contains("图书") -> Icons.Outlined.Folder
        app.name.contains("成绩") -> Icons.Outlined.Description
        app.name.contains("邮箱") -> Icons.Outlined.Email
        app.name.contains("社团") -> Icons.Outlined.Groups
        app.name.contains("教室") -> Icons.Outlined.Home
        app.name.contains("请假") -> Icons.Outlined.Assignment
        app.name.contains("位置") || app.name.contains("地图") -> Icons.Outlined.LocationOn
        else -> Icons.Outlined.Apps
    }
    val nativeIcon = listOf("课", "卡", "考试", "成绩", "借阅", "图书", "教室", "社团", "请假", "邮箱")
        .any { app.name.contains(it) }
    val fallback: @Composable () -> Unit = {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(25.dp))
        }
    }
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(
                Brush.linearGradient(
                    listOf(
                        accent.copy(alpha = if (dark) 0.23f else 0.15f),
                        accent.copy(alpha = 0.07f)
                    )
                )
            )
    ) {
        if (nativeIcon || app.iconUrl.isBlank()) {
            fallback()
        } else {
            SubcomposeAsyncImage(
                model = app.iconUrl,
                contentDescription = null,
                modifier = Modifier.fillMaxSize().padding(6.dp),
                contentScale = ContentScale.Fit,
                loading = { fallback() },
                error = { fallback() }
            )
        }
    }
}

/**
 * Campus Profile (`校园档案`) subpage in `[设置]`, porting `MobileSDUTLite`'s `ProfileScreen`
 * (`学籍信息`, `个人资料`, `账号信息`, and `找回校园账号密码`).
 */
@Composable
fun CampusProfileSubpage(
    account: String,
    fallbackStudentName: String,
    fallbackStudentId: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val (controller, state) = rememberLysoftController(account)
    val triggerRelogin = triggerUnifiedAuthRecovery()
    val forgetUrl = state.passTips.forgetPassUrl.ifBlank { DEFAULT_FORGET_PASSWORD_URL }
    val displayUserName = state.user.userName.ifBlank { fallbackStudentName }.ifBlank { "同学" }
    val displayUserId = state.user.userId.ifBlank { fallbackStudentId }.ifBlank {
        UserManager.getInstance().currentCasCredential()?.username.orEmpty()
    }
    val sections = remember(state.user) { userProfileSections(state.user) }

    GlassSubpage(onDismiss = onDismiss) { close ->
        GlassPageScaffold(
            title = "校园档案",
            subtitle = "学籍信息与个人资料",
            onBack = close,
            actions = {
                TextButton(
                    onClick = { controller.refreshProfile() },
                    enabled = !state.isBusy
                ) {
                    Text(if (state.isBusy) "同步中…" else "刷新")
                }
            }
        ) { padding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .wrapContentWidth(Alignment.CenterHorizontally)
                    .widthIn(max = 680.dp)
                    .padding(horizontal = PagePadding),
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding() + 8.dp,
                    bottom = padding.calculateBottomPadding() + 32.dp
                ),
                verticalArrangement = Arrangement.spacedBy(SectionSpacing)
            ) {
                item(key = "profile-hero") {
                    val heroShape = RoundedCornerShape(24.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(heroShape)
                            .background(glassSurfaceColor())
                            .border(0.5.dp, glassBorderColor(), heroShape)
                            .padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .background(
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                        CircleShape
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = displayUserName.takeLast(1).ifBlank { "同" },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = displayUserName,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "山东理工大学",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        if (displayUserId.isNotBlank()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "学号 / 工号",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                SelectionContainer {
                                    Text(displayUserId, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                        if (state.user.deptName.isNotBlank()) {
                            Text(
                                text = state.user.deptName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                if (!state.bannerMessage.isNullOrBlank()) {
                    item(key = "profile-banner") {
                        SystemCard(Modifier.fillMaxWidth()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = state.bannerMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (state.needsUnifiedRelogin) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                                if (state.needsUnifiedRelogin) {
                                    TextButton(onClick = triggerRelogin) {
                                        Text("重新验证统一登录")
                                    }
                                }
                            }
                        }
                    }
                }

                sections.forEach { section ->
                    item(key = "profile-section-${section.title}") {
                        InsetGroupedSection(header = section.title) {
                            section.items.forEachIndexed { index, item ->
                                InsetGroupedRow(
                                    title = item.label,
                                    showDivider = index < section.items.size - 1,
                                    trailing = {
                                        SelectionContainer {
                                            Text(
                                                text = item.value,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                textAlign = TextAlign.End,
                                                modifier = Modifier.widthIn(max = 220.dp)
                                            )
                                        }
                                    }
                                )
                            }
                        }
                    }
                }

                item(key = "profile-password-recovery") {
                    InsetGroupedSection(
                        header = "账号安全",
                        footer = state.passTips.passTipBanner.takeIf { it.isNotBlank() }
                    ) {
                        InsetGroupedRow(
                            icon = Icons.Outlined.LockReset,
                            iconTint = Color(0xFF0A84FF),
                            title = state.passTips.forgetPassTitle.ifBlank { "找回校园账号密码" },
                            subtitle = "在浏览器打开学校统一身份认证密码找回页",
                            showDivider = false,
                            onClick = {
                                CampusWebViewHelper.openInExternalBrowser(context, forgetUrl) { err ->
                                    GlassToaster.show(err)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}
