package cn.bg7qvu.sdutplus.lysoft

data class ProfileItem(val label: String, val value: String)
data class ProfileSection(val title: String, val items: List<ProfileItem>)

/** Explicit display list: raw session keys and authentication fields never become profile rows. */
fun userProfileSections(user: UserSession): List<ProfileSection> {
    fun field(vararg keys: String): String = keys.firstNotNullOfOrNull { key ->
        user.rawMap[key]?.let { value ->
            if (value is String || value is Number) {
                value.toString().trim().takeUnless { it.isBlank() || it == "null" }
            } else {
                null
            }
        }
    }.orEmpty()

    val role = when (val raw = field("roleId", "jsid")) {
        "student" -> "学生"
        "teacher" -> "教职工"
        else -> raw
    }

    fun section(title: String, vararg rows: Pair<String, String>) = ProfileSection(
        title,
        rows.filter { it.second.isNotBlank() }.map { ProfileItem(it.first, it.second) }
    )

    return listOf(
        section(
            "学籍信息",
            "学校" to field("schoolName").ifBlank { "山东理工大学" },
            "学院 / 部门" to field("department", "bm", "xy").ifBlank { user.deptName },
            "专业" to field("professionName"),
            "班级" to field("className"),
            "年级" to field("grade"),
            "身份" to role
        ),
        section(
            "个人资料",
            "性别" to field("sex"),
            "生日" to field("birthday"),
            "手机号码" to field("mobileNo", "phone", "sjhm").ifBlank { user.phone },
            "电子邮箱" to field("email")
        ),
        section(
            "账号信息",
            "首次登录" to field("firstLoginTime"),
            "上次登录" to field("lastLoginTime")
        )
    ).filter { it.items.isNotEmpty() }
}
