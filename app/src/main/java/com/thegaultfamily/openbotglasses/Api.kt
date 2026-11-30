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

class Api(private val store: Store) {
    private val client = OkHttpClient.Builder().connectTimeout(5,TimeUnit.SECONDS).callTimeout(10,TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
    suspend fun call(path:String, body:JSONObject? = null):String = withContext(Dispatchers.IO) {
        validateUrl(store.url)
        require(store.token.length >= 32) { "Enter the bridge token first." }
        val request = Request.Builder().url(store.url.trimEnd('/') + path).header("Authorization","Bearer ${store.token}")
        if (body != null) request.post(body.toString().toRequestBody("application/json".toMediaType()))
        client.newCall(request.build()).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = runCatching { JSONObject(text).optString("error") }.getOrDefault("")
                throw ApiError(response.code, detail.ifBlank { "Host returned ${response.code}" })
            }
            text
        }
    }
    suspend fun agents():JSONArray = JSONArray(call("/v1/agents"))
    suspend fun pending(agent:String) = JSONObject(call("/v1/agents/${segment(agent)}/pending"))
    companion object {
        fun segment(id:String):String { require(id.matches(Regex("[A-Za-z0-9_.:-]+"))) {"Unsupported identifier"}; return id }
        fun validateUrl(raw:String) {
            val u = URI(raw)
            require(u.host != null && u.userInfo == null && u.query == null && u.fragment == null && u.path.orEmpty() in listOf("","/")) {"Use a host URL, such as https://glasses.example.com"}
            val host = u.host.lowercase()
            val parts = host.split('.').mapNotNull { it.toIntOrNull() }
            val privateIp = parts.size == 4 && parts.all { it in 0..255 } && (parts[0] == 10 || parts[0] == 127 || (parts[0] == 192 && parts[1] == 168) || (parts[0] == 172 && parts[1] in 16..31) || (parts[0] == 100 && parts[1] in 64..127))
            require(u.scheme == "https" || (u.scheme == "http" && privateIp)) {"Use HTTPS, or a private LAN/Tailscale IP for HTTP."}
        }
    }
}
class ApiError(val status:Int, message:String):Exception(message)
