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

internal class SetupError(message: String) : Exception(message)

internal class OpenBotClient(private val url: String, private val key: String,
    private val bridge: ReplyBridge? = null, private val windowMs: Int = 0, private val leadMs: Int = 350) {
    companion object {
        private val http = OkHttpClient.Builder().callTimeout(14, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()

        fun validate(url: String) {
            val uri = URI(url)
            require(uri.host != null && uri.userInfo == null && uri.fragment == null && uri.query == null)
            if (uri.scheme == "https") return
            val ip = uri.host.split('.').map { it.toIntOrNull() ?: -1 }
            require(uri.scheme == "http" && ip.size == 4 && ip.all { it in 0..255 } &&
                (ip[0] == 10 || ip[0] == 127 || ip[0] == 192 && ip[1] == 168 ||
                    ip[0] == 172 && ip[1] in 16..31 || ip[0] == 100 && ip[1] in 64..127))
        }

        fun unpack(body: JSONObject): JSONObject {
            if (body.has("error")) throw SetupError("MCP rejected the call. Check your OpenBot permissions.")
            val result = body.getJSONObject("result")
            if (result.optBoolean("isError")) throw SetupError("OpenBot refused the call. Check Tasks and Chats.")
            return result.optJSONObject("structuredContent")
                ?: JSONObject(result.getJSONArray("content").getJSONObject(0).getString("text"))
        }
    }

    init {
        try { validate(url) } catch (_: Exception) { throw SetupError("Use an HTTPS MCP URL or an HTTP address on your private network.") }
        if (key.isBlank()) throw SetupError("Enter your OpenBot MCP key.")
    }

    private var session: String? = null
    private var version = "2025-06-18"
    private var seq = 0

    private suspend fun rpc(method: String, params: JSONObject, notify: Boolean = false) = withContext(Dispatchers.IO) {
        val payload = JSONObject().put("jsonrpc", "2.0").put("method", method).put("params", params)
        if (!notify) payload.put("id", ++seq)
        val request = Request.Builder().url(url).header("Authorization", "Bearer $key")
            .header("Accept", "application/json, text/event-stream")
            .apply {
                if (method != "initialize") header("MCP-Protocol-Version", version)
                session?.let { header("Mcp-Session-Id", it) }
            }.post(payload.toString().toRequestBody("application/json".toMediaType())).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw SetupError(when (response.code) {
                401, 403 -> "OpenBot denied access. Check the MCP key and permissions."
                else -> "OpenBot returned HTTP " + response.code + ". Check the MCP URL."
            })
            if (method == "initialize") session = response.header("Mcp-Session-Id")
            if (notify) return@use JSONObject()
            val body = response.body!!
            if (response.header("Content-Type").orEmpty().startsWith("text/event-stream")) {
                val reader = body.source()
                while (true) {
                    val line = reader.readUtf8Line() ?: throw SetupError("OpenBot closed the event stream.")
                    if (!line.startsWith("data:")) continue
                    val event = JSONObject(line.removePrefix("data:").trim())
                    if (event.optInt("id") == seq) return@use event
                }
            }
            val result = JSONObject(body.string())
            if (result.optInt("id") != seq) throw SetupError("Unexpected OpenBot response.")
            result
        }
    }

    private suspend fun call(name: String, args: JSONObject = JSONObject()) =
        unpack(rpc("tools/call", JSONObject().put("name", name).put("arguments", args)))

    suspend fun connect(): JSONArray {
        session = null
        val hello = rpc("initialize", JSONObject().put("protocolVersion", version)
            .put("clientInfo", JSONObject().put("name", "openbot-link").put("version", "0.8.0"))
            .put("capabilities", JSONObject()))
        version = hello.getJSONObject("result").getString("protocolVersion")
        rpc("notifications/initialized", JSONObject(), true)
        return call("list_agents").getJSONArray("agents")
    }

    // One instance per server. AgentServer serializes submissions, including initialization.
    private var ready = false
    suspend fun deliver(agent: String, message: String, id: String, draft: Draft?): Delivery {
        try {
            if (!ready) {
                val rows = connect()
                if ((0 until rows.length()).none { rows.getJSONObject(it).let { row ->
                    row.getString("id") == agent && !row.optBoolean("deleting")
                } }) throw SetupError("Agent is no longer available.")
                ready = true
            }
            return raceReply(windowMs, leadMs, draft, send = {
                call("send_chat_message", JSONObject().put("agentId", agent)
                    .put("text", message).put("requestId", id))
            }, read = { receipt, remaining ->
                bridge?.awaitReply(agent, receipt, remaining) ?: Delivery()
            })
        } catch (e: Exception) {
            ready = false
            throw e
        }
    }
}
