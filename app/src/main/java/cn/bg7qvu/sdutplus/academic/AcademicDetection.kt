package cn.bg7qvu.sdutplus.academic

import cn.bg7qvu.sdutplus.model.SchoolConfig

enum class AcademicDetectionStatus { SUCCESS, INVALID_ADDRESS, NETWORK_ERROR, UNKNOWN_SYSTEM }

data class AcademicDetectionResult(
    val status: AcademicDetectionStatus,
    val address: AcademicAddress? = null,
    val system: AcademicSystem? = null,
    val failure: Throwable? = null
) {
    val message: String get() = when (status) {
        AcademicDetectionStatus.SUCCESS -> "已识别为${AcademicCapabilities.selectionLabel(requireNotNull(system))}"
        AcademicDetectionStatus.INVALID_ADDRESS -> "无法解析，请输入有效的教务系统网址"
        AcademicDetectionStatus.NETWORK_ERROR -> "暂时无法连接教务系统，请检查网络后重试，也可以手动选择类型"
        AcademicDetectionStatus.UNKNOWN_SYSTEM -> "网址可以访问，但暂未识别出教务类型，请手动选择"
    }
}

object AcademicDetection {
    suspend fun detect(input: String, template: SchoolConfig? = null, timeoutMillis: Long = 20_000): AcademicDetectionResult {
        val profile = AcademicSchoolProfiles.detect(input)
            ?: return AcademicDetectionResult(AcademicDetectionStatus.INVALID_ADDRESS)
        return AcademicDetectionResult(AcademicDetectionStatus.SUCCESS, profile.address, profile.system)
    }
}
