package cn.bg7qvu.sdutplus.lysoft

import android.content.Context
import android.content.Intent
import android.net.Uri

/** External navigation shared by the native UI and the offline X5 light-app container. */
object CampusWebViewHelper {
    fun handleCustomSchemeOverride(
        context: Context,
        url: String,
        onExternalActionError: (String) -> Unit
    ): Boolean {
        val lower = url.lowercase()
        if (lower.startsWith("http://") || lower.startsWith("https://")) {
            return false
        }
        if (lower.startsWith("lianyi://") || lower.startsWith("tmast")) {
            return true
        }
        if (lower.startsWith("tel:")) {
            val phone = url.substringAfterLast('/').substringAfter("tel:")
            val dialIntent = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(dialIntent) }
                .onFailure { onExternalActionError("无法唤起拨号盘: $phone") }
            return true
        }
        if (lower.startsWith("sms:")) {
            val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(smsIntent) }
                .onFailure { onExternalActionError("无法唤起短信应用") }
            return true
        }
        if (lower.startsWith("weixin://") ||
            lower.startsWith("alipays://") ||
            lower.startsWith("alipays:") ||
            lower.startsWith("alipay") ||
            lower.startsWith("bankabc://")
        ) {
            val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(viewIntent) }
                .onFailure { onExternalActionError("未安装对应外部客户端 ($url)") }
            return true
        }
        val fallbackIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(fallbackIntent) }
        return true
    }

    fun openInExternalBrowser(context: Context, url: String, onError: (String) -> Unit) {
        if (url.isBlank()) {
            onError("当前页面地址为空")
            return
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
            .onFailure { onError("无法调用系统浏览器打开链接: ${it.message}") }
    }
}
