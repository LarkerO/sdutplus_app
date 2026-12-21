package cn.bg7qvu.sdutplus.study

import org.json.JSONObject
import org.jsoup.Jsoup
import okhttp3.HttpUrl.Companion.toHttpUrl

internal const val ENERGY_ROOT = "https://hqfw.sdut.edu.cn"
internal const val ENERGY_QUERY = "$ENERGY_ROOT/stu_elc.aspx"
internal data class EnergyOption(val value: String, val label: String)
internal data class Meter(val choices: List<EnergyOption>, val kwh: Double, val updated: Long, val failed: Boolean = false) {
    val title get() = choices.first().label + " · " + choices.last().label
}
internal const val ENERGY_LOGIN = "$ENERGY_ROOT/login.aspx?url=stu_elc.aspx"

internal class EnergyLoginRequired : Exception()
internal class EnergyQueryError(val detail: String) : Exception(detail)

internal fun energyLoginRedirect(raw: String): Boolean {
    val url = runCatching { raw.toHttpUrl() }.getOrNull() ?: return false
    if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) return false
    return when (url.host) {
        "hqfw.sdut.edu.cn" -> url.encodedPath in listOf("/login.aspx", "/login_ehall.aspx")
        "authserver.sdut.edu.cn" -> url.encodedPath == "/authserver/login"
        else -> false
    }
}

internal data class EnergyStep(val target: String, val value: String? = null) {
    // Trigger the school's own radio, change and submit handlers. ViewState never leaves the DOM.
    fun script(): String {
        val action = when (target) {
            "RadioButtonList2$0", "RadioButtonList1$0", "RadioButtonList1$1" ->
                """const radio = document.getElementById("${target.replace('$', '_')}");
                   if (radio.checked) __doPostBack("$target", ""); else radio.click();"""
            "DropDownList1", "DropDownList2", "DropDownList3" -> {
                val submit = if (target == "DropDownList3") "document.getElementById('btn_submit').click();"
                    else "field.dispatchEvent(new Event('change', {bubbles:true}));"
                """const field = document.getElementById("$target");
                   field.value = ${JSONObject.quote(requireNotNull(value))};
                   if (field.selectedIndex < 0) return false;
                   $submit"""
            }
            else -> error("未知查询步骤")
        }
        return """(() => {
            if (location.href !== '$ENERGY_QUERY' || document.getElementById('form1').action !== '$ENERGY_QUERY') return false;
            $action
            return true;
        })()"""
    }
}

// The result spans are siblings of the payment form, not its children.
internal const val ENERGY_SNAPSHOT = "form#form1, #lblroom, #lblyue"

internal class EnergyForm(html: String) {
    private val document = Jsoup.parse(html)
    private val form = document.selectFirst("form#form1")
        ?: throw EnergyQueryError("未找到后勤查询表单，请在学校网页中查看。")
    private val lists = (1..3).map { "DropDownList$it" }

    fun options(level: Int): List<EnergyOption> = if (level == 0) {
        form.select("input[name=RadioButtonList1]").map { EnergyOption(it.attr("value"), it.attr("value")) }
    } else {
        form.select("select[name=${lists[level - 1]}] option").map {
            EnergyOption(it.attr("value"), it.text().trim())
        }.filter { it.value.isNotBlank() && !it.label.contains("请选择") && !it.label.contains("请先选择") }
    }

    fun next(path: List<EnergyOption>): EnergyStep {
        val light = requireNotNull(form.selectFirst("input#RadioButtonList2_0"))
        require(light.attr("value").isEmpty() && form.selectFirst("label[for=RadioButtonList2_0]")?.text() == "照明插座")
        if (path.isEmpty()) return EnergyStep("RadioButtonList2$0")
        require(light.hasAttr("checked") && path.last() in options(path.lastIndex))
        return if (path.size == 1) EnergyStep("RadioButtonList1$" + options(0).indexOf(path.first()))
            else EnergyStep(lists[path.size - 2], path.last().value)
    }

    fun reading(path: List<EnergyOption>): Meter {
        val location = document.select("#lblroom").singleOrNull()?.text()?.trim()
            ?: throw EnergyQueryError("学校页面未返回房间位置，请在学校网页中查看查询结果。")
        if (location != path.first().label + "照明插座-" + path.last().label) {
            throw EnergyQueryError("查询结果与所选宿舍或照明插座不符，请重新核对。")
        }
        val amount = document.select("#lblyue").singleOrNull()?.text().orEmpty()
        val match = Regex("""([+-]?\d+(?:\.\d+)?)\s*kW·h""").matchEntire(amount)
            ?: throw EnergyQueryError("学校页面未返回可识别的剩余电量，请稍后重试。")
        return Meter(path, match.groupValues[1].toDouble().also { require(it.isFinite()) }, System.currentTimeMillis())
    }

    fun recharge(path: List<EnergyOption>): String {
        reading(path)
        val action = form.attr("action")
        require(action.startsWith("pay/stu_elc_pre.aspx?") && !action.contains('#'))
        val url = "$ENERGY_ROOT/$action"
        require(url.toHttpUrl().queryParameter("Room_ID") == path.last().value)
        require(form.selectFirst("#LinkButton1") != null)
        return url
    }
}
