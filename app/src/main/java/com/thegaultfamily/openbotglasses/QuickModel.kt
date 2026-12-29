package com.thegaultfamily.openbotglasses

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.TimeUnit

internal data class QuickSettings(
    val url: String = "", val model: String = "", val key: String = "", val vision: String = ""
) {
    fun json() = JSONObject().put("url", url).put("model", model).put("key", key).put("vision", vision)
    companion object {
        fun parse(data: JSONObject) = QuickSettings(data.optString("url"), data.optString("model"),
            data.optString("key"), data.optString("vision"))
    }
    fun validate(agents: List<AgentSettings>) {
        try {
            OpenBotClient.validate(url)
            val uri = URI(url)
            require(model.isNotBlank() && uri.path.endsWith("/v1"))
            require(!uri.host.startsWith("127.") || agents.none { it.port == uri.port })
        } catch (_: Exception) { throw SetupError("Enter a separate model server URL ending in /v1 and its model ID.") }
    }
}

internal class QuickModel(private val config: QuickSettings) {
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(21, TimeUnit.SECONDS).build()

    suspend fun run(system: String, content: Any, tools: JSONArray?, picture: Boolean): JSONObject =
        withContext(Dispatchers.IO) {
            val messages = JSONArray().put(JSONObject().put("role","system").put("content",system))
                .put(JSONObject().put("role","user").put("content",content))
            val model = if (picture && config.vision.isNotBlank()) config.vision else config.model
            val body = JSONObject().put("model",model).put("messages",messages).put("stream",false)
                .put("temperature",0).put("max_tokens",if (picture) 450 else if (tools == null) 230 else 128)
                .put("reasoning_effort","none").put("chat_template_kwargs",JSONObject().put("enable_thinking",false))
            if (tools != null && tools.length() > 0) body.put("tools",tools).put("parallel_tool_calls",false)
            val req = Request.Builder().url(config.url.trimEnd('/') + "/chat/completions")
                .apply { if (config.key.isNotBlank()) header("Authorization","Bearer " + config.key) }
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            val call = http.newCall(req)
            call.timeout().timeout(if (picture) 22L else 7L, TimeUnit.SECONDS)
            call.execute().use { response ->
                check(response.isSuccessful)
                JSONObject(response.body!!.string()).getJSONArray("choices").getJSONObject(0).getJSONObject("message")
            }
        }
}
