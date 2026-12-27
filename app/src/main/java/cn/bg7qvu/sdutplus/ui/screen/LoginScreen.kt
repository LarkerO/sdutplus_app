package cn.bg7qvu.sdutplus.ui.screen

import cn.bg7qvu.sdutplus.ui.system.WallpaperCaption

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cn.bg7qvu.sdutplus.model.SchoolConfig
import cn.bg7qvu.sdutplus.ui.system.GlassTextField
import cn.bg7qvu.sdutplus.ui.system.GlassWindowHost
import cn.bg7qvu.sdutplus.ui.system.InsetGroupedRow
import cn.bg7qvu.sdutplus.ui.system.SystemDialog
import cn.bg7qvu.sdutplus.ui.system.SystemPrimaryButton
import cn.bg7qvu.sdutplus.ui.system.SystemSecondaryButton
import cn.bg7qvu.sdutplus.ui.system.SystemSegmentedControl
import cn.bg7qvu.sdutplus.ui.system.rememberGlassAccessibilityMode
import cn.bg7qvu.sdutplus.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(
    schools: List<SchoolConfig>,
    onSchoolSelected: (SchoolConfig) -> Unit,
    selectedSchoolId: String? = null,
    pluginRevision: Int = 0,
    loginContextRevision: Int = 0,
    onManageBindings: () -> Unit = {},
    onBack: (() -> Unit)? = null,
    isLoading: Boolean = false,
    errorMessage: String? = null,
    onCasLogin: (String, String) -> Unit,
    // Binding dialog
    showBindingDialog: Boolean = false,
    bindingStudentName: String = "",
    bindingMaxStudents: Int = 0,
    bindingUsedNames: Set<String> = emptySet(),
    bindingUsedCount: Int = bindingUsedNames.size,
    onConfirmBinding: () -> Unit = {},
    onCancelBinding: () -> Unit = {}
) {
    val form: LoginFormState = androidx.lifecycle.viewmodel.compose.viewModel()
    var username by rememberSaveable { mutableStateOf("") }
    var password by form::password
    LaunchedEffect(selectedSchoolId, loginContextRevision) {
        form.selectContext(selectedSchoolId.orEmpty() + ":" + loginContextRevision)
    }

    var showPassword by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    val accessibility = rememberGlassAccessibilityMode()
    val loginPanelEnter = if (accessibility.reduceMotion) {
        androidx.compose.animation.EnterTransition.None
    } else {
        slideInVertically(
            initialOffsetY = { 100 },
            animationSpec = androidx.compose.animation.core.spring(
                stiffness = androidx.compose.animation.core.Spring.StiffnessLow,
                dampingRatio = androidx.compose.animation.core.Spring.DampingRatioLowBouncy
            )
        ) + fadeIn(animationSpec = androidx.compose.animation.core.tween(300))
    }

    LaunchedEffect(Unit) {
        visible = true
    }

    GlassWindowHost {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("login-screen")
                .semantics { contentDescription = "login-screen" }
        ) {
            val metrics = cn.bg7qvu.sdutplus.ui.system.rememberScreenMetrics()
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val viewport = maxHeight
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = viewport)
                        .wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = 680.dp)
                        .padding(horizontal = 24.dp)
                        .padding(top = metrics.tall(72.dp, 44.dp), bottom = metrics.tall(32.dp, 16.dp)),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    AnimatedVisibility(
                        visible = visible,
                        enter = fadeIn(animationSpec = androidx.compose.animation.core.tween(300))
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            androidx.compose.foundation.Image(
                                painter = androidx.compose.ui.res.painterResource(cn.bg7qvu.sdutplus.R.drawable.ic_app_logo),
                                contentDescription = null,
                                modifier = Modifier.size(64.dp)
                            )

                            Spacer(modifier = Modifier.height(24.dp))

                            WallpaperCaption(
                                text = androidx.compose.ui.res.stringResource(cn.bg7qvu.sdutplus.R.string.app_name),
                                style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = 0.sp)
                            )

                            Spacer(modifier = Modifier.height(4.dp))

                            WallpaperCaption("山东理工大学 · 课表、成绩与校园服务", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))

                    AnimatedVisibility(
                        visible = visible,
                        enter = loginPanelEnter
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "统一身份认证",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.align(Alignment.Center)
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            Text(
                                text = "使用学校统一身份认证（网上服务大厅）账号登录，支持全平台自动续登",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )

                            Spacer(modifier = Modifier.height(32.dp))

                            Text(
                                text = "账号密码",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.Start)
                            )
                            Spacer(modifier = Modifier.height(8.dp))

                            GlassTextField(
                                value = username,
                                onValueChange = { username = it },
                                modifier = Modifier.fillMaxWidth(),
                                placeholder = "统一认证账号 / 学号",
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                                minHeight = 50.dp
                            )

                            Spacer(modifier = Modifier.height(12.dp))

                            GlassTextField(
                                value = password,
                                onValueChange = { password = it },
                                modifier = Modifier.fillMaxWidth(),
                                placeholder = "统一认证密码",
                                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                trailing = {
                                    IconButton(
                                        onClick = { showPassword = !showPassword },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                },
                                minHeight = 50.dp
                            )

                            Spacer(modifier = Modifier.height(12.dp))

                            Surface(
                                color = SemanticInfoContainer.copy(alpha = 0.5f),
                                border = androidx.compose.foundation.BorderStroke(0.5.dp, SemanticInfo.copy(alpha = 0.2f)),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Info,
                                        contentDescription = null,
                                        tint = SemanticInfo,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "登录成功后，统一认证账号和密码将加密保存在本机，用于教务与校园服务自动续登；遇到学校验证码时将自动进入网页辅助验证。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = SemanticInfo,
                                        lineHeight = 16.sp
                                    )
                                }
                            }

                            AnimatedVisibility(visible = errorMessage != null) {
                                Column {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        text = errorMessage ?: "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = SemanticDanger
                                    )
                                    val reportContext = androidx.compose.ui.platform.LocalContext.current
                                    TextButton(onClick = { reportContext.startActivity(android.content.Intent(reportContext, cn.bg7qvu.sdutplus.diagnostics.ErrorReportActivity::class.java)) }) { Text("查看本机错误报告") }
                                }
                            }

                            Spacer(modifier = Modifier.height(32.dp))

                            SystemPrimaryButton(
                                text = if (isLoading) "登录中…" else "统一认证登录",
                                onClick = { onCasLogin(username.trim(), password) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(56.dp),
                                enabled = username.isNotBlank() && password.isNotBlank() && !isLoading
                            )

                            if (onBack != null) {
                                Spacer(modifier = Modifier.height(12.dp))
                                SystemSecondaryButton(
                                    text = "返回",
                                    onClick = onBack,
                                    enabled = !isLoading,
                                    modifier = Modifier.fillMaxWidth().height(52.dp)
                                )
                            }

                            Spacer(modifier = Modifier.height(20.dp))

                            cn.bg7qvu.sdutplus.ui.system.InsetGroupedSection {
                                InsetGroupedRow(title = "本机绑定名额", subtitle = "查看与释放已绑定的学生账号",
                                    icon = Icons.Default.Info, enabled = !isLoading, onClick = onManageBindings, showDivider = false,
                                    trailing = { Icon(Icons.Default.ChevronRight, null) })
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(40.dp))

                    AnimatedVisibility(visible = visible, enter = fadeIn(animationSpec = androidx.compose.animation.core.tween(800))) {
                        Text(
                            text = "沙梨+ · 第三方客户端",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            letterSpacing = 0.sp
                        )
                    }
                }
            }
        }

        if (showBindingDialog) {
            BindingConfirmationDialog(
                studentName = bindingStudentName,
                maxStudents = bindingMaxStudents,
                usedNames = bindingUsedNames,
                usedCount = bindingUsedCount,
                onConfirm = onConfirmBinding,
                onDismiss = onCancelBinding
            )
        }
    }
}

@Composable
fun BindingConfirmationDialog(
    studentName: String,
    maxStudents: Int,
    usedNames: Set<String>,
    usedCount: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    SystemDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "确认绑定账号",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        confirmButton = {
            SystemPrimaryButton(
                text = "确认绑定",
                onClick = onConfirm,
                modifier = Modifier.fillMaxWidth()
            )
        },
        dismissButton = {
            SystemSecondaryButton(
                text = "取消",
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            )
        }
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val iconContainerShape = RoundedCornerShape(16.dp)
            Surface(
                modifier = Modifier.size(64.dp),
                shape = iconContainerShape,
                color = NeuPrimary.copy(alpha = 0.10f),
                border = androidx.compose.foundation.BorderStroke(
                    0.5.dp,
                    NeuPrimary.copy(alpha = 0.16f)
                )
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.School,
                        contentDescription = null,
                        modifier = Modifier.size(32.dp),
                        tint = NeuPrimary
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "检测到新账号：「$studentName」",
                style = MaterialTheme.typography.titleMedium,
                color = NeuPrimary,
                fontWeight = FontWeight.Medium
            )

            Spacer(modifier = Modifier.height(24.dp))

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "绑定配额：",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "$usedCount / $maxStudents",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (usedCount >= maxStudents) SemanticDanger else SemanticSuccess
                        )
                    }

                    if (usedNames.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "已绑定：${usedNames.joinToString("、")}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = "不同学校可共用设备，合计最多绑定 $maxStudents 个学生账号。确认后占用 1 个名额。不再使用的账号可在配额管理中解绑。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSchoolDialog(
    onDismiss: () -> Unit,
    onConfirm: (cn.bg7qvu.sdutplus.model.SchoolFormDraft) -> Unit,
    initialName: String = ""
) {
    var name by remember { mutableStateOf(initialName) }
    var domain by remember { mutableStateOf("") }
    var basePath by remember { mutableStateOf("") }
    var protocol by remember { mutableStateOf("https") }
    var academicSystem by remember { mutableStateOf("auto") }
    var detectionSource by remember { mutableStateOf("pending") }
    var addressError by remember { mutableStateOf<String?>(null) }

    val draft = cn.bg7qvu.sdutplus.model.SchoolFormDraft(name, domain, protocol, basePath, academicSystem, detectionSource)
    val showError = domain.isNotBlank() && !draft.isValidDomain

    SystemDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "添加学校",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        confirmButton = {
            SystemPrimaryButton(
                text = "添加",
                onClick = { onConfirm(draft) },
                enabled = draft.isValid && addressError == null,
                modifier = Modifier.fillMaxWidth()
            )
        },
        dismissButton = {
            SystemSecondaryButton(
                text = "取消",
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            )
        }
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = 420.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            SchoolUrlRecognition(
                selectedType = academicSystem,
                addressKey = "$protocol|$domain|$basePath",
                manualType = detectionSource == "manual" || detectionSource == "legacy",
                onAddress = { protocol = it.protocol; domain = it.domain; basePath = it.basePath },
                onDetected = { academicSystem = it.id; detectionSource = "automatic" },
                onInvalidAddress = { addressError = it }
            )

            SchoolFormSectionTitle("基本信息")

            SchoolAcademicSystemField(academicSystem) { academicSystem = it; detectionSource = if (it == "auto") "pending" else "manual" }

            SchoolFormField(
                label = "学校名称（可选）",
                value = name,
                onValueChange = { name = it },
                placeholder = "例如：XX 大学"
            )

            SchoolFormField(
                label = "教务系统域名",
                value = domain,
                onValueChange = { domain = it },
                placeholder = "jwxt.example.edu.cn",
                helper = "非标准端口可直接带上，如 jw.example.edu.cn:30443",
                error = if (showError) "请输入有效域名" else null
            )

            SchoolFormField(
                label = "基础路径",
                value = basePath,
                onValueChange = { basePath = it },
                placeholder = "/jwglxt、/jsxsd 或留空",
                helper = "优先从完整网址解析；教务位于网站根目录时留空"
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "协议",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                SystemSegmentedControl(
                    options = listOf("HTTPS", "HTTP"),
                    selectedIndex = if (protocol == "https") 0 else 1,
                    onSelect = { index -> protocol = if (index == 0) "https" else "http" },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = if (protocol == "https") "加密连接，推荐优先尝试" else "非加密连接",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                )
            }
        }
    }
}
