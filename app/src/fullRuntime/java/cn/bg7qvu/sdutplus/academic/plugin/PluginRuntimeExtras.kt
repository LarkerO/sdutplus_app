package cn.bg7qvu.sdutplus.academic.plugin

internal object PluginRuntimeExtras {
    const val available = true
    val activity get() = PluginEmbeddedBrowserActivity::class.java
    val service get() = PluginEmbeddedBrowserService::class.java
}
