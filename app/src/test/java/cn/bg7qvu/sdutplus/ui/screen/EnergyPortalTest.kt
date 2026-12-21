package cn.bg7qvu.sdutplus.ui.screen

import cn.bg7qvu.sdutplus.study.ENERGY_QUERY
import org.junit.Assert.*
import org.junit.Test

class EnergyPortalTest {
    @Test fun cleartextAllowedOnlyForSchoolFinanceDuringPayment() {
        val finance = "http://cwcwx.sdut.edu.cn/zhifu/payAccept.aspx"
        assertTrue(energyNavigation(finance, true))
        assertFalse(energyNavigation(finance, false))
        assertTrue(energyNavigation(ENERGY_QUERY, false))
        assertTrue(energyNavigation("https://authserver.sdut.edu.cn/", false))
        listOf("http://hqfw.sdut.edu.cn", "http://cwcwx.sdut.edu.cn.evil.example",
            "http://cwcwx.sdut.edu.cn:8080", "http://other.sdut.edu.cn", "file:///test").forEach {
            assertFalse(energyNavigation(it, true))
        }
    }
}
