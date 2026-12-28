package cn.bg7qvu.sdutplus.manager;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import cn.bg7qvu.sdutplus.model.SchoolConfig;
import cn.bg7qvu.sdutplus.model.Course;
import cn.bg7qvu.sdutplus.network.CourseApiClient;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class UserManager {
    private static final String TAG = "UserManager";
    private static UserManager instance;
    private SchoolConfig currentSchool;
    private String studentName;
    private String studentId;
    private boolean isLoggedIn = false;
    private String savedCookie = "";
    // 内存缓存，避免每次续期都过一次 Keystore 解密；真正的落盘在 CredentialStore
    private String sessionPassword = "";
    private String currentAccountKey = "";
    private final SessionStateStore sessionState = new SessionStateStore();
    private String runtimeAccountStorageKey = "";
    private String runtimeCookie = "";
    private String runtimeSchoolAddress = "";
    private SchoolConfig runtimeSchool;
    private final Map<String, String> sessionPasswords = new HashMap<>();
    private List<Course> selectedCourses = new ArrayList<>();

    private static final String PREFS_NAME = "course_selector_prefs";
    private static final String KEY_COOKIE = "saved_cookie";
    private static final String KEY_LOGGED_IN = "is_logged_in";
    private static final String KEY_STUDENT_NAME = "student_name";
    private static final String KEY_STUDENT_ID = "student_id";
    private static final String KEY_CURRENT_SCHOOL_ID = "current_school_id";
    private static final String KEY_COOKIE_SAVE_TIME = "cookie_save_time";
    private static final String KEY_USERNAME = "saved_username";
    private static final String KEY_LOGIN_MODE = "login_mode";
    private static final String KEY_ACCOUNTS = "saved_accounts";
    private static final String KEY_CURRENT_ACCOUNT_KEY = "current_account_key";

    private Context appContext;

    // 默认学校列表
    private final List<SchoolConfig> defaultSchools = new ArrayList<>();

    public static class AccountRecord {
        public String key = "";
        public String schoolId = "";
        public String schoolName = "";
        public String studentName = "";
        public String studentId = "";
        public String username = "";
        public String loginMode = "cookie";
        public String cookie = "";
        public long cookieSaveTime = 0L;

        public boolean isPasswordMode() {
            return "password".equals(loginMode);
        }

        public String getDisplayName() {
            if (studentName != null && !studentName.isEmpty()) return studentName;
            if (username != null && !username.isEmpty()) return username;
            if (studentId != null && !studentId.isEmpty()) return studentId;
            return "同学";
        }

        public String getAccountIdText() {
            if (studentId != null && !studentId.isEmpty()) return studentId;
            if (username != null && !username.isEmpty()) return username;
            return "未记录学号";
        }
    }

    private UserManager() {
        defaultSchools.add(cn.bg7qvu.sdutplus.academic.AcademicSchoolProfiles.INSTANCE.getProfiles().get(0).school());
        // 重要修复：这里不要直接赋值 currentSchool，等待 init() 时从 SharedPreferences 加载
    }

    public static synchronized UserManager getInstance() {
        if (instance == null) {
            instance = new UserManager();
        }
        return instance;
    }

    // 初始化 Context（在 Application 或 Activity 中调用）
    public void init(Context context) {
        this.appContext = context.getApplicationContext();
        loadLoginState();
    }

    public void setCurrentSchool(SchoolConfig school) {
        this.currentSchool = school;
        saveLoginState(); // 保存学校选择
    }

    public SchoolConfig getCurrentSchool() {
        return currentSchool;
    }

    // 单校版本只列出内置配置
    public List<SchoolConfig> getSupportedSchools() {
        return new ArrayList<>(defaultSchools);
    }

    // 根据ID查找学校
    public SchoolConfig getSchoolById(String schoolId) {
        for (SchoolConfig school : getSupportedSchools()) {
            if (school.id.equals(schoolId)) {
                return school;
            }
        }
        return null;
    }

    // Kept for callers in the shared host UI. This distribution has a fixed school.
    public void addCustomSchool(SchoolConfig school) {
        throw new UnsupportedOperationException("沙梨+ 仅支持山东理工大学");
    }

    public boolean isCustomSchool(String schoolId) { return false; }

    public boolean canRemoveCustomSchool(String schoolId) { return false; }

    public void removeCustomSchool(String schoolId) {
        throw new UnsupportedOperationException("不能移除内置学校");
    }

    public void updateSchoolConfig(SchoolConfig school) {
        if (!cn.bg7qvu.sdutplus.academic.AcademicGatewayFactory.INSTANCE.supports(school)) {
            throw new IllegalArgumentException("教务地址与山东理工大学不匹配");
        }
    }

    // ========== Cookie、登录状态与账号记录持久化 ==========

    // 保存登录状态到 SharedPreferences
    public void saveLoginState() {
        if (appContext == null)
            return;

        try {
            SharedPreferences prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            SharedPreferences.Editor editor = prefs.edit();

            editor.putBoolean(KEY_LOGGED_IN, isLoggedIn);
            editor.putString(KEY_STUDENT_NAME, studentName != null ? studentName : "");
            editor.putString(KEY_STUDENT_ID, studentId != null ? studentId : "");
            editor.putString(KEY_COOKIE, savedCookie != null ? savedCookie : "");
            editor.putLong(KEY_COOKIE_SAVE_TIME, System.currentTimeMillis());
            if (currentAccountKey != null && !currentAccountKey.isEmpty()) {
                editor.putString(KEY_CURRENT_ACCOUNT_KEY, currentAccountKey);
            }

            if (currentSchool != null) {
                editor.putString(KEY_CURRENT_SCHOOL_ID, currentSchool.id);
            }

            editor.apply();

            if (isLoggedIn && currentSchool != null && savedCookie != null && !savedCookie.isEmpty()) {
                upsertCurrentAccountRecord();
            }

            Log.d(TAG, "登录状态已保存: isLoggedIn=" + isLoggedIn + ", student=" + studentName);
        } catch (Exception e) {
            Log.e(TAG, "保存登录状态失败: " + e.getMessage());
        }
    }

    // 从 SharedPreferences 加载登录状态
    public void loadLoginState() {
        synchronized (StudentLimitManager.INSTANCE) { loadLoginStateLocked(); }
    }

    private void loadLoginStateLocked() {
        if (appContext == null)
            return;

        try {
            SharedPreferences prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);

            isLoggedIn = prefs.getBoolean(KEY_LOGGED_IN, false);
            studentName = prefs.getString(KEY_STUDENT_NAME, "");
            studentId = prefs.getString(KEY_STUDENT_ID, "");
            savedCookie = prefs.getString(KEY_COOKIE, "");

            String schoolId = prefs.getString(KEY_CURRENT_SCHOOL_ID, "");
            Log.d(TAG, "正在恢复学校, 保存的 schoolId=" + schoolId);

            if (!schoolId.isEmpty()) {
                SchoolConfig school = getSchoolById(schoolId);
                if (school != null) {
                    currentSchool = school;
                    Log.d(TAG, "学校恢复成功: " + currentSchool.name);
                } else {
                    Log.w(TAG, "找不到保存的学校 ID: " + schoolId + ", 可用学校: " + listSchoolIds());
                    // 保持默认学校不变
                }
            } else {
                Log.d(TAG, "没有保存的学校 ID，使用默认学校");
            }

            migrateLegacyAccountIfNeeded(prefs);

            currentAccountKey = prefs.getString(KEY_CURRENT_ACCOUNT_KEY, "");
            if (isLoggedIn) {
                AccountRecord record = findAccountRecord(currentAccountKey);
                boolean restored = record != null ? applyAccountRecord(record, false) : currentSchool != null &&
                    StudentLimitManager.INSTANCE.recordStudent(appContext, currentSchool.id, currentSchool.name, studentName, studentId);
                if (!restored) { isLoggedIn = false; savedCookie = ""; }
            }

            Log.d(TAG, "登录状态已加载: isLoggedIn=" + isLoggedIn + ", student=" + studentName + ", school="
                    + (currentSchool != null ? currentSchool.name : "null"));
        } catch (Exception e) {
            Log.e(TAG, "加载登录状态失败: " + e.getMessage());
        }
    }

    // 辅助方法：列出所有可用学校 ID（用于调试）
    private String listSchoolIds() {
        StringBuilder sb = new StringBuilder();
        for (SchoolConfig s : getSupportedSchools()) {
            if (sb.length() > 0)
                sb.append(", ");
            sb.append(s.id);
        }
        return sb.toString();
    }

    // 保存 Cookie。默认只更新当前会话 Cookie，不改变登录模式。
    public cn.bg7qvu.sdutplus.manager.SessionToken saveCookieIfCurrent(
            cn.bg7qvu.sdutplus.manager.SessionToken expected, String cookie) {
        synchronized (sessionState) {
            if (!sessionState.isCurrent(expected) || cookie == null || (cookie.isEmpty() && !hasPluginAuthentication())) return null;
            saveCookie(cookie);
            cn.bg7qvu.sdutplus.manager.SessionToken installed = sessionState.getToken();
            return installed.equals(expected) ? null : installed;
        }
    }

    public void saveCookie(String cookie) {
        this.savedCookie = cookie != null ? cookie : "";
        this.isLoggedIn = !this.savedCookie.isEmpty() || hasPluginAuthentication();
        saveLoginState();
        installSession(true);
    }

    public void saveCookieLogin(String cookie) {
        saveBrowserSession(cookie, "cookie");
    }

    public boolean saveCasLogin(String username, String cookie, String password) {
        String key = buildAccountKey(currentSchool, "", studentId, "");
        if (appContext == null || key.isEmpty() || cookie.isEmpty()) return false;
        CasCredential.save(appContext, key, username, password);
        boolean stored = CasCredential.load(appContext, key) != null;
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().remove("casPaused:" + key).apply();
        saveBrowserSession(cookie, stored ? "cas" : "cookie");
        if (stored) {
            cn.bg7qvu.sdutplus.study.EnergyAuth.clearPauseForAccount(appContext, getCurrentAccountStorageKey());
        }
        return stored;
    }

    public CasCredential currentCasCredential() {
        if (appContext == null || currentSchool == null) return null;
        String key = getCurrentAccountKey();
        if (key.isEmpty()) return null;
        SharedPreferences prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        if (prefs.getBoolean("casPaused:" + key, false)) return null;
        CasCredential credential = CasCredential.load(appContext, key);
        if (credential == null && studentId != null && !studentId.trim().isEmpty()) {
            String studentKey = buildAccountKey(currentSchool, "", studentId, "");
            if (!studentKey.isEmpty() && !studentKey.equals(key)) {
                if (prefs.getBoolean("casPaused:" + studentKey, false)) return null;
                credential = CasCredential.load(appContext, studentKey);
            }
        }
        if (credential != null && !"cas".equals(getLoginMode())) {
            prefs.edit().putString(KEY_LOGIN_MODE, "cas").apply();
            List<AccountRecord> records = loadAccountRecords();
            boolean updated = false;
            for (AccountRecord record : records) {
                if (key.equals(record.key) && !"cas".equals(record.loginMode)) {
                    record.loginMode = "cas";
                    updated = true;
                }
            }
            if (updated) saveAccountRecords(records);
        }
        return credential;
    }

    public void pauseCasRenewal(SessionToken expected) {
        if (appContext != null && sessionState.isCurrent(expected) && "cas".equals(getLoginMode())) {
            appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                    .putBoolean("casPaused:" + getCurrentAccountKey(), true).apply();
        }
    }

    private void saveBrowserSession(String cookie, String mode) {
        this.savedCookie = cookie != null ? cookie : "";
        this.isLoggedIn = !this.savedCookie.isEmpty();
        this.sessionPassword = "";
        currentAccountKey = buildAccountKey(currentSchool, "", studentId, studentName);
        if (appContext != null) {
            SharedPreferences prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            prefs.edit()
                    .putString(KEY_LOGIN_MODE, mode)
                    .remove(KEY_USERNAME)
                    .apply();
        }
        saveLoginState();
        installSession(true);
    }

    private boolean hasPluginAuthentication() {
        return currentSchool != null && cn.bg7qvu.sdutplus.login.PasswordLoginGatewayFactory.INSTANCE.usesPluginAuthentication(currentSchool);
    }

    /**
     * 当前账号的密码。内存缓存 miss 就回 {@link CredentialStore} 解密读取，
     * 所以杀进程重开之后依然拿得到 —— 会话失效时的自动续期靠的就是这一条。
     */
    public String getAccountPassword() {
        String key = currentAccountKey;
        if (key != null && !key.isEmpty()) {
            String cached = sessionPasswords.get(key);
            if (cached != null && !cached.isEmpty()) return cached;
            if (appContext != null) {
                String stored = CredentialStore.INSTANCE.load(appContext, key);
                if (stored != null && !stored.isEmpty()) {
                    sessionPasswords.put(key, stored);
                    sessionPassword = stored;
                    return stored;
                }
            }
        }
        return sessionPassword != null ? sessionPassword : "";
    }

    /** 指定账号是否有已保存的密码（账号管理界面用来决定要不要显示"删除密码"）。 */
    public boolean hasSavedPassword(String accountKey) {
        if (accountKey == null || accountKey.isEmpty()) return false;
        String cached = sessionPasswords.get(accountKey);
        if (cached != null && !cached.isEmpty()) return true;
        return appContext != null && (CredentialStore.INSTANCE.has(appContext, accountKey)
                || CasCredential.load(appContext, accountKey) != null);
    }

    /** 只删密码，账号记录与 Cookie 保留：之后仍能用这个账号，但不再自动续期。 */
    public void deletePassword(String accountKey) {
        if (accountKey == null || accountKey.isEmpty()) return;
        sessionPasswords.remove(accountKey);
        if (accountKey.equals(currentAccountKey)) {
            sessionPassword = "";
        }
        if (appContext != null) {
            CredentialStore.INSTANCE.remove(appContext, accountKey);
            CasCredential.remove(appContext, accountKey);
            appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().remove("casPaused:" + accountKey).apply();
        }
        Log.d(TAG, "已删除本机凭据");
    }

    /**
     * 彻底删除一个账号：账号记录、已存密码、运行期 Cookie。
     *
     * @return 该账号的 storage key，方便调用方接着清它的本地缓存
     *         （{@code CourseCacheManager.clearAccountCache}）；账号不存在时返回空串。
     */
    public String deleteAccount(String accountKey) {
        if (accountKey == null || accountKey.isEmpty()) return "";
        String storageKey = toStorageKey(accountKey);

        // Remove the active legacy login too. Otherwise a later background init can
        // migrate that cookie back into an account after its last record was deleted.
        if (accountKey.equals(currentAccountKey)) clearLoginState();

        if (appContext != null) {
            cn.bg7qvu.sdutplus.schedule.ScheduleReminderScheduler.get(appContext).clearAccount(storageKey);
            GradeBrowsePreferences.from(appContext).removeAccount(storageKey);
            cn.bg7qvu.sdutplus.study.LearningProfiles.clear(appContext, storageKey);
            cn.bg7qvu.sdutplus.study.LearningDeadlines.remove(appContext, storageKey);
            cn.bg7qvu.sdutplus.study.AcademicSnapshotStore.from(appContext, sessionState).removeAccount(storageKey);
            cn.bg7qvu.sdutplus.academic.TeachingPlanCache.removeAccount(appContext, storageKey);
            cn.bg7qvu.sdutplus.lysoft.LysoftSessionManager.removeAccount(appContext, storageKey);
            cn.bg7qvu.sdutplus.academic.plugin.widget.PluginWidgets.INSTANCE.academicAccountChanged(appContext);
        }

        List<AccountRecord> records = loadAccountRecords();
        boolean removed = records.removeIf(record -> accountKey.equals(record.key));
        if (removed) {
            saveAccountRecords(records);
        }

        deletePassword(accountKey);

        try {
            CourseApiClient.getInstance().clearCookies(storageKey);
        } catch (Exception e) {
            Log.w(TAG, "清理账号 Cookie 失败: " + e.getMessage());
        }

        Log.d(TAG, "已删除账号: " + accountKey + " (removed=" + removed + ")");
        return storageKey;
    }

    /** 是否可以通过统一认证凭据自动刷新会话 */
    public boolean canAutoRelogin() {
        return currentSchool != null && currentCasCredential() != null;
    }

    public String getUsername() {
        if (appContext == null) return "";
        SharedPreferences prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return prefs.getString(KEY_USERNAME, "");
    }

    public String getLoginMode() {
        if (appContext == null) return "cookie";
        SharedPreferences prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        return prefs.getString(KEY_LOGIN_MODE, "cookie");
    }

    // 获取已保存的 Cookie
    public String getSavedCookie() {
        return savedCookie != null ? savedCookie : "";
    }

    // 检查是否有保存的 Cookie
    public boolean hasSavedCookie() {
        return savedCookie != null && !savedCookie.isEmpty();
    }

    private void migrateLegacyAccountIfNeeded(SharedPreferences prefs) {
        try {
            if (currentSchool == null || savedCookie == null || savedCookie.isEmpty()) return;
            List<AccountRecord> accounts = loadAccountRecords();
            if (!accounts.isEmpty()) return;

            AccountRecord record = new AccountRecord();
            record.schoolId = currentSchool.id;
            record.schoolName = currentSchool.name;
            record.studentName = studentName != null ? studentName : "";
            record.studentId = studentId != null ? studentId : "";
            record.username = prefs.getString(KEY_USERNAME, "");
            record.loginMode = prefs.getString(KEY_LOGIN_MODE, "cookie");
            record.cookie = savedCookie;
            record.cookieSaveTime = prefs.getLong(KEY_COOKIE_SAVE_TIME, System.currentTimeMillis());
            record.key = buildAccountKey(currentSchool, record.username, record.studentId, record.studentName);
            if (record.key.isEmpty()) return;

            accounts.add(record);
            saveAccountRecords(accounts);
            currentAccountKey = record.key;
            prefs.edit().putString(KEY_CURRENT_ACCOUNT_KEY, currentAccountKey).apply();
            Log.d(TAG, "已迁移旧版单账号状态: " + record.studentName);
        } catch (Exception e) {
            Log.w(TAG, "迁移旧版账号状态失败: " + e.getMessage());
        }
    }

    private String buildAccountKey(SchoolConfig school, String username, String studentId, String studentName) {
        if (school == null || school.id == null || school.id.isEmpty()) return "";
        String identity = firstNotBlank(username, studentId, studentName);
        if (identity.isEmpty()) return "";
        return school.id + "::" + identity.trim();
    }

    private String firstNotBlank(String... values) {
        if (values == null) return "";
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) return value.trim();
        }
        return "";
    }

    private JSONObject accountToJson(AccountRecord record) throws Exception {
        JSONObject obj = new JSONObject();
        obj.put("key", record.key != null ? record.key : "");
        obj.put("schoolId", record.schoolId != null ? record.schoolId : "");
        obj.put("schoolName", record.schoolName != null ? record.schoolName : "");
        obj.put("studentName", record.studentName != null ? record.studentName : "");
        obj.put("studentId", record.studentId != null ? record.studentId : "");
        obj.put("username", record.username != null ? record.username : "");
        obj.put("loginMode", record.loginMode != null ? record.loginMode : "cookie");
        obj.put("cookie", record.cookie != null ? record.cookie : "");
        obj.put("cookieSaveTime", record.cookieSaveTime);
        return obj;
    }

    private AccountRecord accountFromJson(JSONObject obj) {
        AccountRecord record = new AccountRecord();
        record.key = obj.optString("key", "");
        record.schoolId = obj.optString("schoolId", "");
        record.schoolName = obj.optString("schoolName", "");
        record.studentName = obj.optString("studentName", "");
        record.studentId = obj.optString("studentId", "");
        record.username = obj.optString("username", "");
        record.loginMode = obj.optString("loginMode", "cookie");
        record.cookie = obj.optString("cookie", "");
        record.cookieSaveTime = obj.optLong("cookieSaveTime", 0L);
        if (record.key.isEmpty()) {
            SchoolConfig school = getSchoolById(record.schoolId);
            record.key = buildAccountKey(school, record.username, record.studentId, record.studentName);
        }
        return record;
    }

    private List<AccountRecord> loadAccountRecords() {
        List<AccountRecord> records = new ArrayList<>();
        if (appContext == null) return records;
        try {
            SharedPreferences prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            String json = prefs.getString(KEY_ACCOUNTS, "[]");
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                AccountRecord record = accountFromJson(arr.getJSONObject(i));
                if (record.key != null && !record.key.isEmpty()) {
                    records.add(record);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "加载账号列表失败: " + e.getMessage());
        }
        return records;
    }

    private void saveAccountRecords(List<AccountRecord> records) {
        if (appContext == null) return;
        try {
            JSONArray arr = new JSONArray();
            for (AccountRecord record : records) {
                arr.put(accountToJson(record));
            }
            SharedPreferences prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            prefs.edit().putString(KEY_ACCOUNTS, arr.toString()).apply();
        } catch (Exception e) {
            Log.e(TAG, "保存账号列表失败: " + e.getMessage());
        }
    }

    private AccountRecord buildCurrentAccountRecord() {
        if (currentSchool == null) return null;
        AccountRecord record = new AccountRecord();
        record.schoolId = currentSchool.id;
        record.schoolName = currentSchool.name;
        record.studentName = studentName != null ? studentName : "";
        record.studentId = studentId != null ? studentId : "";
        record.username = getUsername();
        record.loginMode = getLoginMode();
        record.cookie = savedCookie != null ? savedCookie : "";
        record.cookieSaveTime = System.currentTimeMillis();
        record.key = buildAccountKey(currentSchool, record.username, record.studentId, record.studentName);
        return record.key.isEmpty() ? null : record;
    }

    private void upsertCurrentAccountRecord() {
        AccountRecord record = buildCurrentAccountRecord();
        if (record == null) return;
        List<AccountRecord> records = loadAccountRecords();
        boolean replaced = false;
        for (int i = 0; i < records.size(); i++) {
            if (record.key.equals(records.get(i).key)) {
                records.set(i, record);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            records.add(record);
        }
        currentAccountKey = record.key;
        saveAccountRecords(records);
        if (appContext != null) {
            SharedPreferences prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            prefs.edit().putString(KEY_CURRENT_ACCOUNT_KEY, currentAccountKey).apply();
        }
    }

    private AccountRecord findAccountRecord(String accountKey) {
        if (accountKey == null || accountKey.isEmpty()) return null;
        for (AccountRecord record : loadAccountRecords()) {
            if (accountKey.equals(record.key)) return record;
        }
        return null;
    }

    public List<AccountRecord> getSavedAccounts() {
        return new ArrayList<>(loadAccountRecords());
    }

    public List<AccountRecord> getAccountsForCurrentSchool() {
        List<AccountRecord> result = new ArrayList<>();
        if (currentSchool == null) return result;
        for (AccountRecord record : loadAccountRecords()) {
            if (currentSchool.id.equals(record.schoolId)) {
                result.add(record);
            }
        }
        return result;
    }

    public String getCurrentAccountKey() {
        if (currentAccountKey == null || currentAccountKey.isEmpty()) {
            currentAccountKey = buildAccountKey(currentSchool, getUsername(), studentId, studentName);
        }
        return currentAccountKey != null ? currentAccountKey : "";
    }

    public String getCurrentAccountStorageKey() {
        String key = getCurrentAccountKey();
        if (key.isEmpty() && currentSchool != null) {
            key = currentSchool.id + "::" + firstNotBlank(getUsername(), studentId, studentName, "default");
        }
        return toStorageKey(key);
    }

    /** 账号 key → 运行期/缓存用的 storage key。两处必须走同一条规则，否则清不干净。 */
    private String toStorageKey(String accountKey) {
        String key = accountKey != null ? accountKey : "";
        if (key.isEmpty()) key = "default";
        return key.replaceAll("[^A-Za-z0-9_.-]", "_");
    }

    public boolean switchToAccount(String accountKey) {
        AccountRecord record = findAccountRecord(accountKey);
        if (record == null) return false;
        return applyAccountRecord(record, true);
    }

    private boolean applyAccountRecord(AccountRecord record, boolean persist) {
        synchronized (StudentLimitManager.INSTANCE) { return applyAccountRecordLocked(record, persist); }
    }

    private boolean applyAccountRecordLocked(AccountRecord record, boolean persist) {
        if (record == null) return false;
        SchoolConfig school = getSchoolById(record.schoolId);
        if (school == null) {
            Log.w(TAG, "切换账号失败，找不到学校: " + record.schoolId);
            return false;
        }

        if (appContext == null || !StudentLimitManager.INSTANCE.recordStudent(appContext, school.id, school.name,
                record.studentName != null ? record.studentName : "", record.studentId != null ? record.studentId : "")) return false;
        currentSchool = school;
        studentName = record.studentName != null ? record.studentName : "";
        studentId = record.studentId != null ? record.studentId : "";
        savedCookie = record.cookie != null ? record.cookie : "";
        currentAccountKey = record.key != null ? record.key : "";
        isLoggedIn = true;
        // 密码从内存缓存回填，miss 就读 Keystore —— loadLoginState() 也走这里，
        // 所以这一行就是"杀进程重开后仍能自动续期"的关键。
        String cachedPassword = sessionPasswords.get(currentAccountKey);
        if (cachedPassword == null || cachedPassword.isEmpty()) {
            if (appContext != null && !currentAccountKey.isEmpty()) {
                cachedPassword = CredentialStore.INSTANCE.load(appContext, currentAccountKey);
                if (cachedPassword != null && !cachedPassword.isEmpty()) {
                    sessionPasswords.put(currentAccountKey, cachedPassword);
                }
            }
        }
        sessionPassword = cachedPassword != null ? cachedPassword : "";

        if (persist && appContext != null) {
            SharedPreferences prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            prefs.edit()
                    .putBoolean(KEY_LOGGED_IN, true)
                    .putString(KEY_STUDENT_NAME, studentName)
                    .putString(KEY_STUDENT_ID, studentId)
                    .putString(KEY_COOKIE, savedCookie)
                    .putString(KEY_CURRENT_SCHOOL_ID, school.id)
                    .putString(KEY_CURRENT_ACCOUNT_KEY, currentAccountKey)
                    .putString(KEY_USERNAME, record.username != null ? record.username : "")
                    .putString(KEY_LOGIN_MODE, record.loginMode != null ? record.loginMode : "cookie")
                    .putLong(KEY_COOKIE_SAVE_TIME, System.currentTimeMillis())
                    .apply();
        }

        installSession(persist);
        if (sessionState.getState().getValue().getExpired()) isLoggedIn = false;
        Log.d(TAG, "已切换账号: " + studentName + " @ " + school.name);
        return true;
    }

    public void refreshRuntimeForCurrentAccount() {
        installSession(false);
    }

    public SessionStateStore getSessionState() {
        return sessionState;
    }

    private void installSession(boolean renewed) {
        synchronized (sessionState) {
        String account = getCurrentAccountStorageKey();
        String address = currentSchool != null ? currentSchool.getFullBasePath() : "";
        boolean accountChanged = !account.equals(runtimeAccountStorageKey);
        boolean changed = accountChanged || !address.equals(runtimeSchoolAddress)
                || !savedCookie.equals(runtimeCookie);
        if (!renewed && !changed) return;
        try {
            CourseApiClient apiClient = CourseApiClient.getInstance();
            apiClient.clearDisplayParamsCache();
            if (runtimeSchool != null && (accountChanged || !address.equals(runtimeSchoolAddress))) {
                cn.bg7qvu.sdutplus.academic.AcademicGatewayFactory.INSTANCE.invalidate(runtimeSchool, runtimeAccountStorageKey);
                apiClient.clearCookies(runtimeAccountStorageKey);
            }
            if (currentSchool != null && savedCookie != null && !savedCookie.isEmpty()) {
                apiClient.setCookie(currentSchool.getBaseUrl(), savedCookie, account);
                if (cn.bg7qvu.sdutplus.academic.AcademicGatewayFactory.INSTANCE.supports(currentSchool)) {
                    cn.bg7qvu.sdutplus.academic.AcademicGatewayFactory.INSTANCE.importCookie(
                            currentSchool, account, savedCookie, true, firstNotBlank(getUsername(), studentId));
                }
            } else {
                apiClient.clearCookies(account);
            }
            runtimeAccountStorageKey = account;
            runtimeCookie = savedCookie;
            runtimeSchoolAddress = address;
            runtimeSchool = currentSchool;
            sessionState.replace(account, renewed);
            if (appContext != null) cn.bg7qvu.sdutplus.academic.plugin.widget.PluginWidgets.INSTANCE.academicAccountChanged(appContext);
        } catch (Exception e) {
            Log.w(TAG, "刷新账号运行态失败: " + e.getMessage());
        }
        }
    }

    /**
     * 清除登录状态（退出登录时调用）。
     *
     * **故意不删 {@link CredentialStore} 里的密码**：退出登录只是结束这次会话，
     * 账号本身是用户资产，重新登录时不该再让他手打一遍密码。真要清掉，
     * 走「设置 → 账号管理」里的删除动作（{@link #deletePassword} / {@link #deleteAccount}）。
     */
    public void clearLoginState() {
        String accountStorageKeyToClear = getCurrentAccountStorageKey();
        if (appContext != null) {
            cn.bg7qvu.sdutplus.study.LearningProfiles.clear(appContext, accountStorageKeyToClear);
            cn.bg7qvu.sdutplus.lysoft.LysoftSessionManager.onLogout(appContext, accountStorageKeyToClear);
        }
        if (currentSchool != null) {
            cn.bg7qvu.sdutplus.academic.AcademicGatewayFactory.INSTANCE.invalidate(currentSchool, accountStorageKeyToClear);
        }
        runtimeAccountStorageKey = "";
        runtimeCookie = "";
        runtimeSchoolAddress = "";
        runtimeSchool = null;
        sessionState.replace("default");
        if (appContext != null) cn.bg7qvu.sdutplus.academic.plugin.widget.PluginWidgets.INSTANCE.academicAccountChanged(appContext);
        isLoggedIn = false;
        studentName = "";
        studentId = "";
        savedCookie = "";
        sessionPassword = "";
        currentAccountKey = "";
        if (appContext != null) {
            SharedPreferences prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            prefs.edit()
                    .remove(KEY_LOGGED_IN)
                    .remove(KEY_STUDENT_NAME)
                    .remove(KEY_STUDENT_ID)
                    .remove(KEY_COOKIE)
                    .remove(KEY_COOKIE_SAVE_TIME)
                    .remove(KEY_USERNAME)
                    .remove(KEY_LOGIN_MODE)
                    .remove(KEY_CURRENT_ACCOUNT_KEY)
                    .apply(); // 注意：这里不再 remove KEY_CURRENT_SCHOOL_ID，实现学校记忆
        }

        try {
            CourseApiClient.getInstance().clearCookies(accountStorageKeyToClear);
        } catch (Exception e) {
            Log.w(TAG, "清理账号运行期 Cookie 失败: " + e.getMessage());
        }

        Log.d(TAG, "登录状态已清除");
    }

    // 别名方法，方便 Kotlin 调用
    public void logout() {
        clearLoginState();
    }

    // ========== 原有方法 ==========

    public void setLoggedIn(boolean loggedIn) {
        this.isLoggedIn = loggedIn;
        if (loggedIn) {
            saveLoginState();
        }
    }

    public boolean isLoggedIn() {
        return isLoggedIn;
    }

    public String getStudentName() {
        return studentName;
    }

    public void setStudentName(String studentName) {
        this.studentName = studentName;
        saveLoginState();
    }

    public String getStudentId() {
        return studentId;
    }

    public void setStudentId(String studentId) {
        this.studentId = studentId;
        saveLoginState();
    }
}
