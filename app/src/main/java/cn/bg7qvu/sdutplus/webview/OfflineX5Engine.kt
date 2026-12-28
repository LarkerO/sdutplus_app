package cn.bg7qvu.sdutplus.webview

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import android.widget.Toast
import com.tencent.smtt.export.external.TbsCoreSettings
import com.tencent.smtt.sdk.QbSdk
import com.tencent.smtt.sdk.TbsListener
import com.tencent.smtt.sdk.WebSettings
import com.tencent.smtt.sdk.WebView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipFile

/**
 * Split-ABI offline Tencent X5 kernel loader integrating HeartHappy/WebX5Core (arm64-v8a & armeabi-v7a).
 *
 * - `arm64-v8a` split APKs bundle only `lib/arm64-v8a/libwebx5core_46285.tbs.so` (coreVersion = 46285).
 * - `armeabi-v7a` split APKs bundle only `lib/armeabi-v7a/libwebx5core_46284.tbs.so` (coreVersion = 46284).
 * - Before installation completes (or on non-ARM emulators), `com.tencent.smtt.sdk.WebView` transparently
 *   falls back to the system WebView engine without blocking user workflows.
 */
object OfflineX5Engine {
    private const val TAG = "OfflineX5Engine"

    data class OfflineCoreSpec(
        val abi: String,
        val assetDir: String,
        val assetFileName: String,
        val coreVersion: Int
    ) {
        val assetPath: String get() = "$assetDir/$assetFileName"
        val nativeLibFileName: String get() = "libwebx5core_${coreVersion}.tbs.so"
        val apkZipEntryPath: String get() = "lib/$abi/$nativeLibFileName"
        val cacheFileName: String get() = "tbs_core_${assetDir}_${coreVersion}.tbs.apk"
    }

    data class EngineStatus(
        val initialized: Boolean = false,
        val isX5Active: Boolean = false,
        val tbsVersion: Int = 0,
        val offlineInstallCode: Int? = null
    )

    val ARM64_SPEC = OfflineCoreSpec(
        abi = "arm64-v8a",
        assetDir = "arm64_v8a",
        assetFileName = "tbs_core_release.tbs.apk",
        coreVersion = 46285
    )

    val ARMV7_SPEC = OfflineCoreSpec(
        abi = "armeabi-v7a",
        assetDir = "armeabi_v7a",
        assetFileName = "tbs_core_release.tbs.apk",
        coreVersion = 46284
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val initStarted = AtomicBoolean(false)
    private val localInstallStarted = AtomicBoolean(false)

    private val _status = MutableStateFlow(EngineStatus())
    val status: StateFlow<EngineStatus> = _status.asStateFlow()

    /**
     * Select the matching offline TBS core package based on the device's ordered ABI list
     * and optional running Zygote bitness (so a 32-bit split APK installed on a 64-bit device
     * loads the 32-bit offline X5 core cleanly).
     */
    fun resolveOfflineSpec(
        supportedAbis: Array<String>,
        is64BitProcess: Boolean? = null
    ): OfflineCoreSpec? {
        val normalized = supportedAbis.map { it.trim().lowercase() }
        if (is64BitProcess == true) {
            if ("arm64-v8a" in normalized) return ARM64_SPEC
            return null
        }
        if (is64BitProcess == false) {
            if (normalized.any { it == "armeabi-v7a" || it == "armeabi" }) return ARMV7_SPEC
            return null
        }
        for (abi in normalized) {
            when (abi) {
                "arm64-v8a" -> return ARM64_SPEC
                "armeabi-v7a", "armeabi" -> return ARMV7_SPEC
            }
        }
        return null
    }

    fun initialize(context: Context, processName: String?) {
        if (processName?.endsWith(":dexopt") == true || processName?.endsWith(":academic_plugin") == true) {
            return
        }
        val appContext = context.applicationContext
        val isMainProcess = processName == null || processName == appContext.packageName
        if (!isMainProcess) {
            val suffix = processName.substringAfter(':', "child").replace(Regex("[^A-Za-z0-9_.-]"), "_")
            configureProcessDataDirectorySuffix(suffix)
            applyTbsSettings()
            QbSdk.preInit(appContext, null)
            return
        }

        if (!initStarted.compareAndSet(false, true)) return
        applyTbsSettings()
        QbSdk.setDownloadWithoutWifi(true)
        QbSdk.setCoreMinVersion(QbSdk.CORE_VER_ENABLE_202207)

        QbSdk.setTbsListener(object : TbsListener {
            override fun onDownloadFinish(stateCode: Int) {
                Log.i(TAG, "X5 download finished: $stateCode")
            }

            override fun onInstallFinish(stateCode: Int) {
                Log.i(TAG, "Offline X5 install finished: stateCode=$stateCode")
                val ver = runCatching { QbSdk.getTbsVersion(appContext) }.getOrDefault(0)
                _status.update { it.copy(tbsVersion = ver, offlineInstallCode = stateCode) }
                if (stateCode == 200) {
                    scope.launch {
                        runCatching { File(appContext.cacheDir, "webx5_offline").deleteRecursively() }
                    }
                    if (cn.bg7qvu.sdutplus.ui.system.FirstColdStartPolicy.hasSeen(appContext)) {
                        mainHandler.post {
                            Toast.makeText(appContext, "离线 X5 内核安装完成，重启应用后生效", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }

            override fun onDownloadProgress(progress: Int) = Unit
        })

        QbSdk.initX5Environment(appContext, object : QbSdk.PreInitCallback {
            override fun onCoreInitFinished() {
                Log.i(TAG, "X5 onCoreInitFinished")
            }

            override fun onViewInitFinished(isX5: Boolean) {
                val ver = runCatching { QbSdk.getTbsVersion(appContext) }.getOrDefault(0)
                Log.i(TAG, "X5 onViewInitFinished: isX5=$isX5, tbsVersion=$ver, abis=${Build.SUPPORTED_ABIS.joinToString()}")
                _status.update {
                    it.copy(initialized = true, isX5Active = isX5, tbsVersion = ver)
                }
                if (!isX5 && ver == 0) {
                    installOfflineCoreIfAvailable(appContext)
                }
            }
        })
    }

    fun configureProcessDataDirectorySuffix(suffix: String) {
        val clean = suffix.replace(Regex("[^A-Za-z0-9_.-]"), "_").ifBlank { "child" }
        runCatching { WebView.setDataDirectorySuffix("x5_$clean") }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { android.webkit.WebView.setDataDirectorySuffix("sys_$clean") }
        }
    }

    fun preserveWebContentColors(settings: WebSettings) {
        // Keep page colors authentic rather than applying forced algorithmic inversion.
        if (Build.VERSION.SDK_INT >= 29) {
            runCatching<Unit> {
                settings.javaClass.getMethod("setForceDark", Int::class.javaPrimitiveType)
                    .invoke(settings, android.webkit.WebSettings.FORCE_DARK_OFF)
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            runCatching<Unit> {
                settings.javaClass.getMethod("setAlgorithmicDarkeningAllowed", Boolean::class.javaPrimitiveType)
                    .invoke(settings, false)
            }
        }
    }

    private fun applyTbsSettings() {
        runCatching {
            QbSdk.initTbsSettings(
                mapOf(
                    TbsCoreSettings.TBS_SETTINGS_USE_SPEEDY_CLASSLOADER to true,
                    TbsCoreSettings.TBS_SETTINGS_USE_DEXLOADER_SERVICE to true
                )
            )
        }
    }

    private fun openOfflineCoreStream(appContext: Context, spec: OfflineCoreSpec): (() -> InputStream)? {
        val nativeDir = appContext.applicationInfo?.nativeLibraryDir
        if (!nativeDir.isNullOrBlank()) {
            val extracted = File(nativeDir, spec.nativeLibFileName)
            if (extracted.isFile && extracted.length() > 0L) {
                return { extracted.inputStream() }
            }
        }
        val sourceApk = appContext.applicationInfo?.sourceDir
        if (!sourceApk.isNullOrBlank()) {
            val apkFile = File(sourceApk)
            if (apkFile.isFile) {
                val hasZipEntry = runCatching {
                    ZipFile(apkFile).use { zip -> zip.getEntry(spec.apkZipEntryPath) != null }
                }.getOrDefault(false)
                if (hasZipEntry) {
                    return {
                        val zip = ZipFile(apkFile)
                        val entry = zip.getEntry(spec.apkZipEntryPath)
                            ?: run {
                                zip.close()
                                throw IllegalStateException("Missing ${spec.apkZipEntryPath}")
                            }
                        val raw = zip.getInputStream(entry)
                        object : InputStream() {
                            override fun read(): Int = raw.read()
                            override fun read(b: ByteArray, off: Int, len: Int): Int = raw.read(b, off, len)
                            override fun close() {
                                try {
                                    raw.close()
                                } finally {
                                    zip.close()
                                }
                            }
                        }
                    }
                }
            }
        }
        val hasAsset = runCatching {
            appContext.assets.open(spec.assetPath).use { true }
        }.getOrDefault(false)
        if (hasAsset) {
            return { appContext.assets.open(spec.assetPath) }
        }
        return null
    }

    private fun installOfflineCoreIfAvailable(appContext: Context) {
        val spec = resolveOfflineSpec(Build.SUPPORTED_ABIS, is64BitProcess = Process.is64Bit())
        if (spec == null) {
            Log.i(TAG, "No offline ARM X5 package matches process ABI (${Build.SUPPORTED_ABIS.joinToString()}); using system fallback.")
            return
        }
        if (!localInstallStarted.compareAndSet(false, true)) return
        scope.launch {
            try {
                val streamProvider = openOfflineCoreStream(appContext, spec)
                if (streamProvider == null) {
                    localInstallStarted.set(false)
                    Log.i(TAG, "Offline X5 core payload for ${spec.abi} not present in this APK split; using system fallback.")
                    return@launch
                }
                val cacheDir = File(appContext.cacheDir, "webx5_offline").apply { mkdirs() }
                val targetFile = File(cacheDir, spec.cacheFileName)
                if (!targetFile.isFile || targetFile.length() <= 0L) {
                    val tempFile = File(cacheDir, "${spec.cacheFileName}.tmp")
                    streamProvider().use { input ->
                        tempFile.outputStream().use { output ->
                            input.copyTo(output, bufferSize = 64 * 1024)
                        }
                    }
                    if (targetFile.exists()) targetFile.delete()
                    check(tempFile.renameTo(targetFile)) { "Failed to finalize ${targetFile.name}" }
                }
                mainHandler.post {
                    Log.i(TAG, "Installing offline X5 core (${spec.abi}, v${spec.coreVersion}) from ${targetFile.absolutePath}")
                    QbSdk.installLocalTbsCore(appContext, spec.coreVersion, targetFile.absolutePath)
                }
            } catch (e: Exception) {
                localInstallStarted.set(false)
                Log.w(TAG, "Offline X5 core extraction/install skipped: ${e.message}")
            }
        }
    }
}
