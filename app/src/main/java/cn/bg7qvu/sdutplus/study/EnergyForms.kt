package cn.bg7qvu.sdutplus.study

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.util.concurrent.TimeUnit

internal const val ENERGY_ROOT = "https://hqfw.sdut.edu.cn"
internal const val ENERGY_QUERY = "$ENERGY_ROOT/stu_elc.aspx"
internal data class EnergyOption(val value: String, val label: String)
internal data class Meter(val choices: List<EnergyOption>, val kwh: Double, val updated: Long, val failed: Boolean = false) {
    val title get() = choices.first().label + " · " + choices.last().label
}
internal data class EnergyPost(val url: String, val fields: Map<String, String>) {
    fun body() = FormBody.Builder().apply { fields.forEach { (key, value) -> add(key, value) } }.build()
}

internal class EnergyForm(html: String) {
    private val form = requireNotNull(Jsoup.parse(html).selectFirst("form#form1"))
    private val hidden = form.select("input[type=hidden][name]").associate { it.attr("name") to it.attr("value") }
    private val lists = (1..3).map { "DropDownList$it" }

    fun options(level: Int): List<EnergyOption> = if (level == 0) {
        form.select("input[name=RadioButtonList1]").map { EnergyOption(it.attr("value"), it.attr("value")) }
    } else {
        form.select("select[name=${lists[level - 1]}] option").map {
            EnergyOption(it.attr("value"), it.text().trim())
        }.filter { it.value.isNotBlank() && !it.label.contains("请选择") && !it.label.contains("请先选择") }
    }

    // ASP.NET validates the previous page's state, including unchanged dropdowns.
    fun next(path: List<EnergyOption>): EnergyPost {
        val light = requireNotNull(form.selectFirst("input#RadioButtonList2_0"))
        require(light.attr("value").isEmpty() && form.selectFirst("label[for=RadioButtonList2_0]")?.text() == "照明插座")
        require(path.isEmpty() || light.hasAttr("checked"))
        val fields = hidden.toMutableMap()
        fields["RadioButtonList2"] = ""
        lists.forEach { name ->
            val items = form.select("select[name=$name] option")
            fields[name] = requireNotNull(items.firstOrNull { it.hasAttr("selected") } ?: items.first()).attr("value")
        }
        if (path.isNotEmpty()) {
            require(path.last() in options(path.lastIndex))
            fields["RadioButtonList1"] = path.first().value
            path.drop(1).forEachIndexed { index, item -> fields[lists[index]] = item.value }
        }
        fields["__EVENTTARGET"] = when (path.size) {
            0 -> "RadioButtonList2$0"
            1 -> "RadioButtonList1$" + options(0).indexOf(path.first())
            2, 3 -> lists[path.size - 2]
            else -> {
                fields["btn_submit"] = requireNotNull(form.selectFirst("#btn_submit")).attr("value")
                ""
            }
        }
        return EnergyPost(ENERGY_QUERY, fields)
    }

    fun reading(path: List<EnergyOption>): Meter {
        val location = requireNotNull(form.selectFirst("#lblroom")).text().trim()
        require(location == path.first().label + "照明插座-" + path.last().label)
        val match = requireNotNull(Regex("""([+-]?\d+(?:\.\d+)?)\s*kW·h""").matchEntire(
            requireNotNull(form.selectFirst("#lblyue")).text()))
        return Meter(path, match.groupValues[1].toDouble().also { require(it.isFinite()) }, System.currentTimeMillis())
    }

    fun recharge(path: List<EnergyOption>): EnergyPost {
        reading(path)
        val action = form.attr("action")
        require(action.startsWith("pay/stu_elc_pre.aspx?") && !action.contains('#'))
        val url = "$ENERGY_ROOT/$action"
        require(url.toHttpUrl().queryParameter("Room_ID") == path.last().value)
        require(form.selectFirst("#LinkButton1") != null)
        return EnergyPost(url, hidden + ("__EVENTTARGET" to "LinkButton1"))
    }
}

internal class EnergyClient(private val cookies: android.webkit.CookieManager?) {
    private companion object {
        val http = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
            .callTimeout(15, TimeUnit.SECONDS).build()
    }

    suspend fun load(post: EnergyPost? = null): EnergyForm = withContext(Dispatchers.IO) {
        require(post == null || post.url == ENERGY_QUERY)
        val request = Request.Builder().url(ENERGY_QUERY).header("Referer", "$ENERGY_ROOT/")
        cookies?.getCookie(ENERGY_QUERY)?.let { request.header("Cookie", it) }
        if (post != null) request.header("Referer", ENERGY_QUERY).post(post.body())
        http.newCall(request.build()).execute().use { response ->
            require(response.isSuccessful)
            response.headers("Set-Cookie").forEach { cookies?.setCookie(ENERGY_QUERY, it) }
            val bytes = response.peekBody(1_000_001).bytes()
            require(bytes.size <= 1_000_000)
            EnergyForm(bytes.toString(Charsets.UTF_8))
        }
    }

    suspend fun start() = load(load().next(emptyList()))
    suspend fun query(path: List<EnergyOption>): EnergyForm {
        var form = start()
        for (level in 1..4) form = load(form.next(path.take(level)))
        return form
    }
}
