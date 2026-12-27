package cn.bg7qvu.sdutplus

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import cn.bg7qvu.sdutplus.academic.AcademicGatewayFactory
import cn.bg7qvu.sdutplus.academic.AcademicSystem
import cn.bg7qvu.sdutplus.academic.academicType
import cn.bg7qvu.sdutplus.login.SdutCas
import cn.bg7qvu.sdutplus.manager.CasCredential
import cn.bg7qvu.sdutplus.manager.UserManager
import cn.bg7qvu.sdutplus.model.SchoolConfig
import cn.bg7qvu.sdutplus.network.CourseApiClient
import cn.bg7qvu.sdutplus.ui.screen.LoginScreen
import cn.bg7qvu.sdutplus.ui.theme.CourseSelectorTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

class LoginActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(cn.bg7qvu.sdutplus.manager.AppThemeCoordinator.wrapContext(newBase))
    }

    companion object {
        private const val TAG = "LoginActivity"
        const val EXTRA_RETURN_TO_CALLER = "return_to_caller"
    }

    private var isLoading by mutableStateOf(false)
    private var errorMessage by mutableStateOf<String?>(null)
    private var academicWebPageUrl = ""
    private var academicValidationGeneration = 0
    private var isAutoValidating by mutableStateOf(false)
    private var selectedLoginSchool by mutableStateOf<SchoolConfig?>(null)
    private var loginContextRevision by mutableStateOf(0)
    private var manualLoginInteraction = false
    private val validationAccounts = mutableMapOf<String, SchoolConfig>()
    private var validationJob: Job? = null

    // Binding Dialog State
    private var showBindingManager by mutableStateOf(false)
    private var showBindingDialog by mutableStateOf(false)
    private var bindingStudentName by mutableStateOf("")
    private var bindingStudentId by mutableStateOf("")
    private var bindingMaxStudents by mutableStateOf(0)
    private var bindingUsedCount by mutableStateOf(0)
    private var bindingUsedNames by mutableStateOf<Set<String>>(emptySet())
    private var pendingCookie by mutableStateOf("")
    private var pendingCas: CasCredential? = null

    private fun invalidateLoginAttempt() {
        loginContextRevision++
        academicValidationGeneration++
        validationJob?.cancel(); validationJob = null
        clearValidationSessions()
        pendingCas = null
        showBindingDialog = false
        pendingCookie = ""
        academicWebPageUrl = ""
        isLoading = false
        isAutoValidating = false
    }

    /** Auxiliary WebView launcher ONLY for unified-auth captcha / security challenges. */
    private val webViewLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val cas = pendingCas
            val cookie = result.data?.getStringExtra(AcademicWebViewActivity.EXTRA_COOKIE_RESULT)
            val school = selectedLoginSchool
            if (cas == null || school == null || cookie.isNullOrBlank()) {
                pendingCas = null
                errorMessage = "网页辅助验证未完成，请重新输入统一认证账号和密码"
                return@registerForActivityResult
            }
            academicWebPageUrl = result.data?.getStringExtra(AcademicWebViewActivity.EXTRA_PAGE_URL).orEmpty()
            validateWebVerifiedCasSession(school, cookie, cas)
        } else {
            pendingCas = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        cn.bg7qvu.sdutplus.ui.theme.StartupLogoAnimation.install(this)
        super.onCreate(savedInstanceState)
        applyAdaptiveOrientation()

        UserManager.getInstance().init(this)
        selectedLoginSchool = UserManager.getInstance().getSchoolById("sdut")
        manualLoginInteraction = savedInstanceState?.getBoolean("manual_login") ?: false
        loginContextRevision = savedInstanceState?.getInt("login_context_revision") ?: 0
        if (savedInstanceState?.getBoolean("login_inflight") == true) {
            errorMessage = "窗口已重建，上次登录已中断，请重试；不会自动重复提交。"
        }

        lifecycleScope.launch {
            val forceRelogin = intent.getBooleanExtra("force_relogin", false)
            if (forceRelogin) {
                errorMessage = "请重新登录统一身份认证以继续使用"
            } else if (!manualLoginInteraction) {
                checkSavedLoginState()
            }
        }

        setContent {
            CourseSelectorTheme {
                LoginScreen(
                    onBack = if (intent.getBooleanExtra(EXTRA_RETURN_TO_CALLER, false)) {
                        { onBackPressedDispatcher.onBackPressed() }
                    } else null,
                    schools = UserManager.getInstance().supportedSchools,
                    selectedSchoolId = selectedLoginSchool?.id,
                    loginContextRevision = loginContextRevision,
                    onSchoolSelected = {},
                    onManageBindings = { manualLoginInteraction = true; showBindingManager = true },
                    onCasLogin = ::handleCasLogin,
                    isLoading = isLoading || isAutoValidating,
                    errorMessage = if (isAutoValidating) "正在验证登录状态..." else errorMessage,
                    showBindingDialog = showBindingDialog,
                    bindingStudentName = bindingStudentName,
                    bindingMaxStudents = bindingMaxStudents,
                    bindingUsedNames = bindingUsedNames,
                    bindingUsedCount = bindingUsedCount,
                    onConfirmBinding = {
                        showBindingDialog = false
                        val recorded = cn.bg7qvu.sdutplus.manager.StudentLimitManager.recordStudent(
                            context = this@LoginActivity,
                            schoolId = selectedLoginSchool?.id.orEmpty(),
                            schoolName = selectedLoginSchool?.name.orEmpty(),
                            studentName = bindingStudentName,
                            studentId = bindingStudentId
                        )
                        if (recorded) {
                            proceedToMain(UserManager.getInstance(), bindingStudentName, pendingCookie)
                        } else {
                            pendingCas = null
                            errorMessage = "该设备所有学校合计最多绑定 3 个学生账号"
                        }
                    },
                    onCancelBinding = {
                        showBindingDialog = false
                        pendingCas = null
                        errorMessage = "已取消，账号未绑定"
                    }
                )
                if (showBindingManager) cn.bg7qvu.sdutplus.ui.system.BindingManagementDialog { showBindingManager = false }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("login_school", selectedLoginSchool?.id)
        outState.putBoolean("manual_login", manualLoginInteraction)
        outState.putInt("login_context_revision", loginContextRevision)
        outState.putBoolean("login_inflight", isLoading)
        super.onSaveInstanceState(outState)
    }

    private fun checkSavedLoginState() {
        val userManager = UserManager.getInstance()
        if (userManager.hasSavedCookie() && userManager.currentSchool != null && "cas" == userManager.loginMode) {
            Log.d(TAG, "发现保存的统一认证会话，直接进入主页面")
            val savedCookie = userManager.savedCookie
            val currentSchool = userManager.currentSchool
            CourseApiClient.getInstance().setCookie(currentSchool.baseUrl, savedCookie)
            userManager.isLoggedIn = true
            Toast.makeText(
                this@LoginActivity,
                "欢迎回来，${userManager.studentName.ifEmpty { "同学" }}",
                Toast.LENGTH_SHORT
            ).show()
            startActivity(Intent(this@LoginActivity, MainActivity::class.java))
            finish()
        }
    }

    private fun openVerificationWebView() {
        val currentSchool = selectedLoginSchool
        if (currentSchool != null && AcademicGatewayFactory.supports(currentSchool)) {
            val hosts = java.util.ArrayList<String>().apply {
                add(currentSchool.domain)
                addAll(currentSchool.allowedAcademicHosts)
            }
            val intent = Intent(this, AcademicWebViewActivity::class.java).apply {
                val start = AcademicGatewayFactory.loginUrl(currentSchool)
                val cookieTarget = currentSchool.fullBasePath.trimEnd('/') + "/"
                putExtra(AcademicWebViewActivity.EXTRA_START_URL, start)
                putExtra(AcademicWebViewActivity.EXTRA_COOKIE_URL, cookieTarget)
                putExtra(AcademicWebViewActivity.EXTRA_COMPLETION_URL, "")
                putExtra(AcademicWebViewActivity.EXTRA_SERVLET_SESSION, currentSchool.academicType() == AcademicSystem.EAMS)
                putStringArrayListExtra(AcademicWebViewActivity.EXTRA_ALLOWED_HOSTS, hosts)
            }
            webViewLauncher.launch(intent)
            return
        }
        pendingCas = null
        errorMessage = "无法打开山东理工大学统一认证验证页"
    }

    private fun validateWebVerifiedCasSession(currentSchool: SchoolConfig, cookieStr: String, cas: CasCredential) {
        val generation = ++academicValidationGeneration
        validationJob?.cancel()
        clearValidationSessions()
        val validationKey = "login-validation-" + UUID.randomUUID()
        validationAccounts[validationKey] = currentSchool
        isLoading = true
        errorMessage = null
        val fallbackId = runCatching { android.net.Uri.parse(academicWebPageUrl).getQueryParameter("xh") }
            .getOrNull().orEmpty().ifBlank { cas.username }

        validationJob = lifecycleScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    AcademicGatewayFactory.importCookie(currentSchool, validationKey, cookieStr, username = fallbackId)
                    AcademicGatewayFactory.create(currentSchool, validationKey).validateSession()
                }
            }
            if (generation != academicValidationGeneration || selectedLoginSchool?.id != currentSchool.id || isFinishing || isDestroyed) return@launch
            result.onSuccess { identity ->
                if (identity.status != cn.bg7qvu.sdutplus.academic.AcademicStatus.SUCCESS) {
                    isLoading = false
                    pendingCas = null
                    errorMessage = identity.message.ifBlank { "未能验证统一认证登录状态，请重试" }
                } else {
                    val id = identity.studentId.ifBlank { fallbackId }
                    if (id.isBlank()) {
                        isLoading = false
                        pendingCas = null
                        errorMessage = "已通过网页验证，但未识别到学号，请重试"
                    } else {
                        pendingCas = cas
                        UserManager.getInstance().updateSchoolConfig(currentSchool)
                        finishAcademicLogin(currentSchool, cookieStr, identity.studentName, id)
                    }
                }
            }.onFailure {
                if (it is CancellationException) throw it
                isLoading = false
                pendingCas = null
                errorMessage = it.message ?: "统一认证验证失败"
            }
        }
    }

    private fun finishAcademicLogin(currentSchool: SchoolConfig, cookieStr: String, parsedName: String, parsedId: String) {
        val studentNameParsed = parsedName.ifBlank { "同学" }
        val userManager = UserManager.getInstance()
        bindingStudentName = studentNameParsed
        bindingStudentId = parsedId
        val bindingCheck = cn.bg7qvu.sdutplus.manager.StudentLimitManager.checkCanUseStudent(
            context = this, schoolId = currentSchool.id,
            studentName = studentNameParsed, studentId = parsedId
        )
        runOnUiThread {
            isLoading = false
            if (!bindingCheck.allowed) {
                errorMessage = bindingCheck.reason
                pendingCas = null
                return@runOnUiThread
            }
            if (bindingCheck.alreadyBound) {
                proceedToMain(userManager, studentNameParsed, cookieStr)
            } else {
                bindingStudentName = studentNameParsed
                bindingStudentId = parsedId
                bindingMaxStudents = cn.bg7qvu.sdutplus.manager.StudentLimitManager.MAX_STUDENTS
                bindingUsedNames = bindingCheck.usedNames
                bindingUsedCount = bindingCheck.usedCount
                pendingCookie = cookieStr
                showBindingDialog = true
            }
        }
    }

    private fun proceedToMain(userManager: UserManager, studentName: String, cookieStr: String) {
        val cas = pendingCas
        if (cas == null) {
            errorMessage = "缺少统一认证凭据，请重新输入账号密码登录"
            return
        }
        synchronized(cn.bg7qvu.sdutplus.manager.StudentLimitManager) {
            val school = selectedLoginSchool ?: return
            if (!cn.bg7qvu.sdutplus.manager.StudentLimitManager.recordStudent(this, school.id, school.name, studentName, bindingStudentId)) {
                errorMessage = "名额不足，请管理本机绑定后重试"
                pendingCas = null
                return
            }
            userManager.currentSchool = school
            userManager.isLoggedIn = true
            userManager.studentId = bindingStudentId
            userManager.studentName = studentName

            if (!userManager.saveCasLogin(cas.username, cookieStr.trim(), cas.password)) {
                Toast.makeText(this, "本机无法加密保存账号密码，本次仅保存登录会话", Toast.LENGTH_LONG).show()
            }
        }
        pendingCas = null
        Log.d(TAG, "统一认证凭据与会话已保存")

        Toast.makeText(
            this@LoginActivity,
            "登录成功！欢迎 $studentName",
            Toast.LENGTH_SHORT
        ).show()

        if (intent.getBooleanExtra(EXTRA_RETURN_TO_CALLER, false)) {
            setResult(RESULT_OK)
        } else {
            startActivity(Intent(this@LoginActivity, MainActivity::class.java))
        }
        finish()
    }

    private fun handleCasLogin(username: String, password: String) {
        val school = selectedLoginSchool ?: return
        if (isLoading || username.isBlank() || password.isBlank()) return
        manualLoginInteraction = true
        invalidateLoginAttempt()
        val generation = academicValidationGeneration
        val sessions = UserManager.getInstance().sessionState
        val expected = sessions.token
        val credential = CasCredential(username, password)
        isLoading = true
        errorMessage = null
        validationJob = lifecycleScope.launch {
            var authFailure: Exception? = null
            val verified = try {
                SdutCas().login(school, username, password)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                authFailure = e
                null
            }
            if (generation != academicValidationGeneration || isFinishing || isDestroyed) return@launch
            isLoading = false
            if (!sessions.isCurrent(expected)) {
                errorMessage = "当前账号已变化，请重试"
                return@launch
            }
            if (verified == null) {
                when (val err = authFailure) {
                    is SdutCas.InvalidCredentials -> {
                        pendingCas = null
                        errorMessage = err.message ?: "统一认证账号或密码不正确"
                    }
                    is IOException -> {
                        pendingCas = null
                        errorMessage = "网络连接失败，请检查网络后重试"
                    }
                    else -> {
                        pendingCas = credential
                        errorMessage = "本次统一认证需要验证码或安全校验，请在学校网页完成验证。"
                        openVerificationWebView()
                    }
                }
                return@launch
            }
            pendingCas = credential
            finishAcademicLogin(school, verified.cookie, verified.name, verified.id)
        }
    }

    private fun clearValidationSessions() {
        validationAccounts.forEach { (key, school) ->
            CourseApiClient.getInstance().clearCookies(key)
            AcademicGatewayFactory.invalidate(school, key)
        }
        validationAccounts.clear()
    }

    override fun onDestroy() {
        academicValidationGeneration++
        validationJob?.cancel()
        clearValidationSessions()
        pendingCas = null
        super.onDestroy()
    }
}
