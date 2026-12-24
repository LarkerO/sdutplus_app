package cn.bg7qvu.sdutplus.study

import org.junit.Assert.*
import org.jsoup.Jsoup
import kotlinx.coroutines.runBlocking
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
        <div class="weui-form-preview">
          <div class="weui-form-preview__hd"><em><span id=lblyue>-0.25 kW·h</span></em></div>
          <div class="weui-form-preview__bd"><span><span id=lblroom>东校区照明插座-模拟室   </span></span></div>
          <form id=form1 action="pay/stu_elc_pre.aspx?Xiaoqu_ID=2&amp;Room_ID=42&amp;xiaoqu=%u4e1c">
            <div class="weui-form-preview__ft"><a id=LinkButton1>充值</a></div>
          </form>
        </div>
    """

    @Test fun lightingControlsUseTheSchoolsOwnPostbackHandlers() {
        val form = EnergyForm(selection)
        assertEquals(listOf(path[1]), form.options(1))
        val targets = listOf("RadioButtonList2$0", "RadioButtonList1$1", "DropDownList1", "DropDownList2", "DropDownList3")
        targets.forEachIndexed { level, target ->
            val step = form.next(path.take(level))
            assertEquals(target, step.target)
            assertEquals(level == 4, "btn_submit" in step.script())
            assertEquals(level in 2..3, "dispatchEvent" in step.script())
            assertFalse("sample&state" in step.script())
        }
        assertEquals("42", form.next(path).value)
        assertThrows(IllegalArgumentException::class.java) { form.next(path.dropLast(1) + EnergyOption("43","模拟室")) }
        assertThrows(IllegalArgumentException::class.java) { EnergyForm(selection.replace("照明插座","空调用电")).next(path) }
    }

    @Test fun snapshotKeepsResultOutsidePaymentForm() {
        val doc = Jsoup.parse(result)
        val previous = doc.select("form#form1").outerHtml()
        assertThrows(EnergyQueryError::class.java) { EnergyForm(previous).reading(path) }
        val snapshot = doc.select(ENERGY_SNAPSHOT).outerHtml()
        val form = EnergyForm(snapshot)
        assertEquals(-0.25, form.reading(path).kwh, 0.0)
        assertTrue(form.recharge(path).contains("Room_ID=42"))
        assertEquals(12.5, EnergyForm(snapshot.replace("-0.25", "12.50")).reading(path).kwh, 0.0)
        assertThrows(EnergyQueryError::class.java) { EnergyForm(snapshot + "<span id=lblyue>1 kW·h</span>").reading(path) }
    }

    @Test fun rejectMismatchedRoomOrUnexpectedResultBeforeRecharge() {
        val form = EnergyForm(result)
        assertEquals(-0.25, form.reading(path).kwh, 0.0)
        val post = form.recharge(path)
        assertTrue(post.endsWith("&xiaoqu=%u4e1c"))
        listOf("照明插座" to "空调用电", "模拟室" to "其他室", "-0.25" to "未知").forEach { (from, to) ->
            assertThrows(EnergyQueryError::class.java) { EnergyForm(result.replace(from, to)).recharge(path) }
        }
        listOf("Room_ID=42" to "Room_ID=43", "pay/" to "https://invalid.example/").forEach { (from, to) ->
            assertThrows(IllegalArgumentException::class.java) { EnergyForm(result.replace(from, to)).recharge(path) }
        }
    }

    @Test fun loginAtFinalSubmitRestartsFromANewFormWithoutLosingSelections() = runBlocking {
        val actions = mutableListOf<String>()
        var authenticated = false
        val flow = EnergyFlow { step ->
            actions.add(step?.target ?: "GET")
            if (step?.target == "DropDownList3") {
                if (!authenticated) throw EnergyLoginRequired()
                EnergyForm(result)
            } else EnergyForm(selection)
        }
        for (level in 0..3) flow.select(path.take(level))
        assertTrue(runCatching { flow.select(path) }.exceptionOrNull() is EnergyLoginRequired)
        authenticated = true
        assertEquals(-0.25, flow.select(path).reading(path).kwh, 0.0)
        val sequence = listOf("GET", "RadioButtonList2$0", "RadioButtonList1$1", "DropDownList1", "DropDownList2", "DropDownList3")
        assertEquals(sequence + sequence, actions)
    }

    @Test fun recognizesOnlySchoolLoginRedirects() {
        assertTrue(energyLoginRedirect(ENERGY_LOGIN))
        assertTrue(energyLoginRedirect("$ENERGY_ROOT/login_ehall.aspx?callback=stu_elc.aspx"))
        assertTrue(energyLoginRedirect("https://authserver.sdut.edu.cn/authserver/login?service=sample"))
        assertFalse(energyLoginRedirect(ENERGY_QUERY))
        assertFalse(energyLoginRedirect("https://example.com/login.aspx"))
    }

    @Test fun automaticRefreshIsIndependentOfLowBalanceAlertsAndMigratesOldSettings() {
        val meter = Meter(path, 9.0, 1)
        val old = EnergyState().put(meter).encode().let { org.json.JSONObject(it).apply { remove("autoRefresh") }.toString() }
        val migrated = EnergyState.decode(old)
        assertTrue(migrated.automatic)
        assertTrue(migrated.alerts.isEmpty())
        val disabled = migrated.copy(autoRefresh = false, monitor = true)
        assertFalse(EnergyState.decode(disabled.encode()).automatic)
        assertEquals(listOf(meter), disabled.alerts)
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
