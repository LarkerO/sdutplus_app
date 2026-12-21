package cn.bg7qvu.sdutplus.network

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Set each HTTPS host independently. Never pass account data to the feedback page. */
internal object ServiceEndpoints {
    const val UPDATE_HOST = ""
    const val FEEDBACK_HOST = ""
    const val ISSUES = "https://github.com/LarkerO/sdutplus_app/issues"

    private fun origin(host: String): String? {
        if (host.isEmpty()) return null
        val url = "https://$host/".toHttpUrlOrNull() ?: return null
        return url.toString().takeIf { url.host == host && it == "https://$host/" }
    }

    fun manifest(channel: String, host: String = UPDATE_HOST): String? {
        require(channel == "stable" || channel == "test")
        return origin(host)?.let { "${it}updates/$channel.json" }
    }

    fun feedback(host: String = FEEDBACK_HOST): String =
        origin(host)?.let { "${it}feedback/" } ?: ISSUES
}

object FeedbackPage {
    fun open(context: Context) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(ServiceEndpoints.feedback()))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }.onFailure {
            Toast.makeText(context, "无法打开反馈页面", Toast.LENGTH_SHORT).show()
        }
    }
}
