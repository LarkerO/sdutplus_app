package cn.bg7qvu.sdutplus.login

import cn.bg7qvu.sdutplus.model.SchoolConfig
import cn.bg7qvu.sdutplus.academic.plugin.AcademicProviderRegistry

interface PasswordLoginGateway {
    fun login(
        school: SchoolConfig,
        username: String,
        password: String,
        callback: PasswordLoginCallback
    )

    fun submitCaptcha(captchaCode: String, callback: PasswordLoginCallback)

    fun refreshCaptcha(callback: (ByteArray?) -> Unit)

    fun clearSensitiveState()
}

object PasswordLoginGatewayFactory {
    fun usesPluginAuthentication(school: SchoolConfig) =
        AcademicProviderRegistry.overrides(school, "auth.start")

    fun create(school: SchoolConfig): PasswordLoginGateway {
        require(cn.bg7qvu.sdutplus.academic.AcademicGatewayFactory.supports(school))
        return cn.bg7qvu.sdutplus.academic.AcademicPasswordLoginGateway(school)
    }
}
