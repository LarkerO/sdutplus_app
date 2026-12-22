package cn.bg7qvu.sdutplus.study

import cn.bg7qvu.sdutplus.manager.CasCredential
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString.Companion.encodeUtf8
import org.json.JSONObject
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.*

internal data class RunTier(val score: Int, val count: Int, val maleKm: Int, val femaleKm: Int)
internal val runTiers = listOf(
    RunTier(60, 30, 100, 90), RunTier(70, 32, 115, 100), RunTier(80, 35, 130, 110),
    RunTier(90, 38, 140, 120), RunTier(100, 40, 150, 130)
)

internal data class RunTotals(val count: Int, val km: BigDecimal) {
    init { require(count >= 0 && km.signum() >= 0) }

    fun score(female: Boolean) = runTiers.lastOrNull {
        count >= it.count || km >= (if (female) it.femaleKm else it.maleKm).toBigDecimal()
    }?.score
}

internal class CampusRun(client: OkHttpClient = defaultClient) {
    private val http = client.newBuilder().followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(15, java.util.concurrent.TimeUnit.SECONDS).build()

    suspend fun query(credential: CasCredential, student: String, current: () -> Boolean): RunTotals {
        suspend fun post(path: String, input: JSONObject): Any {
            currentCoroutineContext().ensureActive()
            check(current())
            val salt = UUID.randomUUID().toString().take(8)
            val date = SimpleDateFormat("yyyyMMdd", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("Asia/Shanghai")
            }.format(Date())
            // sports2 v1 request format, shared by login and both read-only totals.
            val sign = (salt + date + "duDusDut").encodeUtf8().md5().hex()
            val request = Request.Builder().url("https://sports2.sdut.edu.cn/api/$path?salt=$salt&sign=$sign")
                .post(input.toString().toRequestBody("application/json".toMediaType())).build()
            return http.newCall(request).execute().use {
                check(it.isSuccessful)
                val json = JSONObject(it.peekBody(128_000).string())
                check((json.isNull("code") || json.optString("code") == "1") && !json.isNull("data"))
                json.get("data")
            }
        }

        val user = post("user/login", JSONObject().put("userCode", credential.username)
            .put("userCardNo", credential.password)) as JSONObject
        val code = user.optString("userCode").trim()
        check(code.isBlank() || code == student || code == credential.username)
        val id = user.get("id")
        check((id is String || id is Number) && id.toString().isNotBlank())
        val input = JSONObject().put("userId", id)
        val count = post("run/getRunCnt", input).toString().toBigDecimal().intValueExact()
        val km = post("run/getRunLengthKm", input).toString().toBigDecimal()
        require(km.scale() in -8..12 && km.precision() <= 20)
        return RunTotals(count, km)
    }

    private companion object { val defaultClient by lazy { OkHttpClient() } }
}
