package cn.bg7qvu.sdutplus.lysoft

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UserProfileInfoTest {
    @Test
    fun mapsActualSchoolFieldsWithoutDisplayingAuthenticationData() {
        val user = UserSession(
            userId = "test-student",
            rawMap = mapOf(
                "department" to "某学院",
                "professionName" to "某专业",
                "className" to "测试班级",
                "grade" to "2026",
                "roleId" to "student",
                "mobileNo" to "13800000000",
                "email" to "student@example.test",
                "session_key" to "SECRET_SESSION",
                "identity" to "PRIVATE_ID"
            )
        )
        val fields = userProfileSections(user).flatMap { it.items }
        assertTrue(fields.any { it.label == "学院 / 部门" && it.value == "某学院" })
        assertTrue(fields.any { it.label == "身份" && it.value == "学生" })
        assertTrue(fields.any { it.label == "手机号码" && it.value == "13800000000" })
        assertFalse(fields.any { it.value.contains("SECRET_SESSION") || it.value.contains("PRIVATE_ID") })
    }

    @Test
    fun missingAndNonScalarFieldsAreNotShownAsNullOrJson() {
        val fields = userProfileSections(
            UserSession(rawMap = mapOf("email" to "null", "className" to emptyMap<String, String>()))
        ).flatMap { it.items }
        assertEquals(listOf(ProfileItem("学校", "山东理工大学")), fields)
    }
}
