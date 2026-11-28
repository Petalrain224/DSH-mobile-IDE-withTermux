package dev.dsh.pocket

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.TimeUnit

data class BalanceInfo(
    val currency: String,
    val total: String,
    val granted: String,
    val toppedUp: String,
)

data class DeepSeekBalance(val available: Boolean, val items: List<BalanceInfo>, val checkedAt: Long)

/**
 * DeepSeek exposes account balance only at its own account endpoint. A custom
 * OpenAI-compatible gateway may serve a DeepSeek model, but it is not the same
 * account and must not be queried with its key.
 */
fun isDeepSeekOfficialEndpoint(settings: EngineSettings): Boolean {
    val base = settings.baseUrl.trim()
    // The built-in preset can leave baseUrl empty. Its provider id, not the
    // selected wire protocol, is what identifies the DeepSeek account. A
    // custom endpoint must still point at the official host explicitly.
    if (base.isBlank()) {
        return settings.provider == "deepseek-official" || settings.protocol == "deepseek-messages"
    }
    val host = runCatching { URI(base).host }.getOrNull()?.lowercase() ?: return false
    return host == "api.deepseek.com"
}

internal fun parseDeepSeekBalance(body: String, checkedAt: Long = System.currentTimeMillis()): DeepSeekBalance {
    val json = JSONObject(body)
    val items = json.optJSONArray("balance_infos")?.let { array ->
        (0 until array.length()).mapNotNull { index -> array.optJSONObject(index)?.let { info ->
            BalanceInfo(
                currency = info.optString("currency", "CNY"),
                total = info.optString("total_balance", "0"),
                granted = info.optString("granted_balance", "0"),
                toppedUp = info.optString("topped_up_balance", "0"),
            )
        } }
    }.orEmpty()
    return DeepSeekBalance(json.optBoolean("is_available", false), items, checkedAt)
}

fun canQueryBalance(settings: EngineSettings): Boolean =
    settings.apiKey.isNotBlank() && isDeepSeekOfficialEndpoint(settings)

object DeepSeekBalanceClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()

    fun fetch(settings: EngineSettings): DeepSeekBalance {
        require(canQueryBalance(settings)) { tr("仅 DeepSeek 官方端点支持余额查询") }
        val request = Request.Builder()
            .url("https://api.deepseek.com/user/balance")
            .header("Authorization", "Bearer " + settings.apiKey.trim())
            .header("Accept", "application/json")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            val json = runCatching { JSONObject(body) }.getOrElse {
                throw IllegalStateException(tr("余额接口返回了无法解析的内容（HTTP ") + response.code + "）")
            }
            if (!response.isSuccessful) {
                val message = json.optString("error").ifBlank { json.optString("message") }
                throw IllegalStateException(message.ifBlank { tr("余额查询失败（HTTP ") + response.code + "）" })
            }
            return parseDeepSeekBalance(body)
        }
    }
}
