package cn.bg7qvu.sdutplus.academic.plugin

internal object PluginRuntimeExtras {
    const val available = false
    val activity: Class<*> get() = unsupported()
    val service: Class<*> get() = unsupported()

    private fun unsupported(): Nothing = throw PluginException(
        PluginErrorCode.UNSUPPORTED, "当前版本已移除 GeckoView 内置浏览器，统一使用离线 X5 内核"
    )
}
