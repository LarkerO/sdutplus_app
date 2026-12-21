package cn.bg7qvu.sdutplus.study

import org.junit.Assert.*
import org.junit.Test

class EnergyTest {
    private val path = listOf(EnergyOption("东校区", "东校区"), EnergyOption("11", "样例楼"),
        EnergyOption("2", "2"), EnergyOption("42", "模拟室"))
    private val selection = """
        <form id=form1>
          <input type=hidden name=__VIEWSTATE value="sample&amp;state">
          <input type=radio id=RadioButtonList2_0 value="" checked><label for=RadioButtonList2_0>照明插座</label>
          <input type=radio name=RadioButtonList1 value="西校区">
          <input type=radio name=RadioButtonList1 value="东校区">
          <select name=DropDownList1><option value=0>请选择</option><option value=11>样例楼</option></select>
          <select name=DropDownList2><option value=2>2</option></select>
          <select name=DropDownList3><option value=42>模拟室    </option></select>
          <input type=submit id=btn_submit value="查 询">
        </form>
    """
    private val result = """
        <form id=form1 action="pay/stu_elc_pre.aspx?Xiaoqu_ID=2&amp;Room_ID=42&amp;xiaoqu=%u4e1c">
          <span id=lblroom>东校区照明插座-模拟室   </span><span id=lblyue>-0.25 kW·h</span>
          <a id=LinkButton1>充值</a>
        </form>
    """

    @Test fun lightingPostbacksKeepStateAndUseOnlyOfferedOptions() {
        val form = EnergyForm(selection)
        assertEquals(listOf(path[1]), form.options(1))
        val targets = listOf("RadioButtonList2$0", "RadioButtonList1$1", "DropDownList1", "DropDownList2", "")
        targets.forEachIndexed { level, target ->
            val fields = form.next(path.take(level)).fields
            assertEquals(target, fields["__EVENTTARGET"])
            assertEquals("sample&state", fields["__VIEWSTATE"])
            assertEquals("", fields["RadioButtonList2"])
            assertEquals(level == 4, "btn_submit" in fields)
        }
        assertEquals("42", form.next(path).fields["DropDownList3"])
        assertThrows(IllegalArgumentException::class.java) { form.next(path.dropLast(1) + EnergyOption("43","模拟室")) }
        assertThrows(IllegalArgumentException::class.java) { EnergyForm(selection.replace("照明插座","空调用电")).next(path) }
    }

    @Test fun rejectMismatchedRoomOrUnexpectedResultBeforeRecharge() {
        val form = EnergyForm(result)
        assertEquals(-0.25, form.reading(path).kwh, 0.0)
        val post = form.recharge(path)
        assertTrue(post.url.endsWith("&xiaoqu=%u4e1c"))
        assertEquals(mapOf("__EVENTTARGET" to "LinkButton1"), post.fields)
        listOf("照明插座" to "空调用电", "模拟室" to "其他室", "-0.25" to "未知",
            "Room_ID=42" to "Room_ID=43", "pay/" to "https://invalid.example/").forEach { (from, to) ->
            assertThrows(IllegalArgumentException::class.java) { EnergyForm(result.replace(from, to)).recharge(path) }
        }
    }

    @Test fun thresholdIsStrictAndReadingsReplacePreviousAlerts() {
        val meter = Meter(path, 9.0, 1)
        val off = EnergyState().put(meter)
        assertTrue(off.alerts.isEmpty())
        val on = off.copy(monitor = true)
        assertEquals(listOf(meter), EnergyState.decode(on.encode()).alerts)
        assertTrue(on.put(meter.copy(kwh = 10.0)).alerts.isEmpty())
        assertTrue(on.copy(limit = 5).alerts.isEmpty())
    }
}
