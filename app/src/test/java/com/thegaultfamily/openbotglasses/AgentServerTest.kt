package com.thegaultfamily.openbotglasses

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.*
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

class AgentServerTest {
    private val echo = AgentSettings("echo-id", "Echo", 0, enabled = true, replace = true, instructions = "@[glasses](skill:example)")
    private val second = AgentSettings("second-id", "Home", 0, enabled = true)

    private fun request(agent: AgentSettings, text: String) = JSONObject().put("model", agent.model)
        .put("messages", JSONArray()
            .put(JSONObject().put("role","system").put("content","Follow my instructions."))
            .put(JSONObject().put("role","user").put("content", text)))

    private fun call(port: Int, key: String, data: JSONObject? = null,
                     path: String = if (data == null) "/v1/models" else "/v1/chat/completions"): Pair<Int, String> {
        val conn = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        conn.setRequestProperty("Authorization", "Bearer $key")
        conn.readTimeout = 5000
        try {
            if (data != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type","application/json")
                conn.outputStream.use { it.write(data.toString().toByteArray()) }
            }
            val code = conn.responseCode
            return code to if (code == 200) conn.inputStream.bufferedReader().use { it.readText() } else ""
        } finally { conn.disconnect() }
    }

    @Test fun separatePortsAndCredentials() = runBlocking {
        val sent = CopyOnWriteArrayList<String>()
        val servers = listOf(echo, second).map { cfg ->
            AgentServer(cfg) { agent, text, _, _ -> sent.add("$agent $text"); Delivery() }.also { it.bind() }
        }
        val jobs = servers.map { launch(Dispatchers.IO) { it.serve() } }
        val a = servers[0].port
        val b = servers[1].port
        try {
            assertNotEquals(a, b)
            assertEquals(401, call(a, second.key).first)
            assertEquals(401, call(b, echo.key, request(second, "hi")).first)
            assertEquals(404, call(a, echo.key, path = "/mcp").first)
            assertEquals(echo.model, JSONObject(call(a, echo.key).second).getJSONArray("data").getJSONObject(0).getString("id"))
            assertEquals(400, call(a, echo.key, request(second, "wrong")).first)
            repeat(2) {
                val reply = JSONObject(call(a, echo.key, request(echo, "check mail")).second)
                assertEquals("Sent.", reply.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content"))
            }
            val stream = call(b, second.key, request(second, "lights").put("stream", true)).second
            assertTrue(stream.contains("chat.completion.chunk") && stream.endsWith("data: [DONE]\n\n"))
            assertEquals(listOf("echo-id @[glasses](skill:example) check mail", "second-id Follow my instructions.\n\nlights"), sent)
        } finally { servers.forEach { it.close() }; jobs.forEach { it.cancelAndJoin() } }
    }

    @Test fun noRetryOnAmbiguousDelivery() = runBlocking {
        var count = 0
        val server = AgentServer(echo) { _, _, _, _ -> count++; error("connection lost") }
        try {
            repeat(2) { assertTrue(server.submit(request(echo, "go")).contains("confirm")) }
            assertEquals(1, count)
        } finally { server.close() }
    }

    @Test fun mainChatWithFakeOpenBot() = runBlocking {
        val calls = CopyOnWriteArrayList<JSONObject>()
        val host = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        host.createContext("/mcp") { exchange ->
            val rpc = JSONObject(exchange.requestBody.bufferedReader().use { it.readText() })
            calls.add(rpc)
            val payload = when (rpc.getString("method")) {
                "initialize" -> JSONObject().put("protocolVersion", "2025-06-18")
                "notifications/initialized" -> null
                else -> {
                    val tool = rpc.getJSONObject("params").getString("name")
                    val result = if (tool == "list_agents") JSONObject("""{"agents":[{"id":"echo-id","name":"Echo"}]}""")
                        else JSONObject().put("messageId","receipt-1")
                    JSONObject().put("structuredContent",result)
                }
            }
            if (payload == null) {
                exchange.sendResponseHeaders(202, -1)
                exchange.close()
            } else {
                val json = JSONObject().put("jsonrpc", "2.0").put("id", rpc.getInt("id")).put("result", payload)
                val bytes = json.toString().toByteArray()
                exchange.responseHeaders.set("Content-Type","application/json")
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
        }
        host.start()
        val client = OpenBotClient("http://127.0.0.1:" + host.address.port + "/mcp", "test")
        val server = AgentServer(echo, deliver = client::deliver)
        try {
            assertEquals("Sent.", server.submit(request(echo,"Check my calendar.")))
            val tools = calls.filter { it.getString("method") == "tools/call" }.map { it.getJSONObject("params") }
            assertEquals(listOf("list_agents","send_chat_message"), tools.map { it.getString("name") })
            val args = tools.last().getJSONObject("arguments")
            assertEquals(echo.id, args.getString("agentId"))
            assertEquals("@[glasses](skill:example) Check my calendar.", args.getString("text"))
            assertTrue(args.getString("requestId").isNotBlank())
        } finally { server.close(); host.stop(0) }
    }
}
