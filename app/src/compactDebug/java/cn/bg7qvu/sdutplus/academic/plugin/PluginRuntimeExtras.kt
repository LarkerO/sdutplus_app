package cn.bg7qvu.sdutplus.academic.plugin

import android.content.Context
import org.json.JSONObject

internal object PluginRuntimeExtras {
    const val available = false
    val activity: Class<*> get() = unsupported()
    val service: Class<*> get() = unsupported()

    private fun unsupported(): Nothing = throw PluginException(
        PluginErrorCode.UNSUPPORTED, "内置浏览器需要完整调试包（-PfullDebug=true）")
}

// A null prediction selects PluginImageMatcher's existing local pixel matcher.
internal object PluginSliderModel {
    @Suppress("UNUSED_PARAMETER")
    fun match(app: Context, background: PluginImageMatcher.Image, piece: PluginImageMatcher.Image,
              expectedY: Double?): JSONObject? = null
}
