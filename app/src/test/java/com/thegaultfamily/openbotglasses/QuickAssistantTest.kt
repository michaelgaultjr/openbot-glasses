package com.thegaultfamily.openbotglasses

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

class QuickAssistantTest {
    private val config = QuickSettings("https://example.com/v1", "quick")
    private val echo = AgentSettings("echo", "Echo", 0, enabled = true, replace = true, instructions = "@[glasses](skill:test)", quick = true)
    private val sent = mutableListOf<String>()
    private val dispatch: Dispatch = { text, _ -> sent.add(text); "" }
    private fun tool(name: String, args: String = "{}") = JSONObject().put("type", "function")
        .put("function", JSONObject().put("name", name).put("arguments", args))
    private fun ask(user: String, vararg names: String) = JSONObject().put("model", echo.model)
        .put("messages", JSONArray().put(JSONObject().put("role", "system").put("content", "Old system"))
            .put(JSONObject().put("role", "user").put("content", user)))
        .put("tools", JSONArray().apply { names.forEach { put(tool(it)) } })
    private fun result(body: JSONObject, call: JSONObject, text: String) {
        body.getJSONArray("messages").put(JSONObject().put("role","assistant").put("tool_calls",JSONArray().put(call)))
            .put(JSONObject().put("role","tool").put("tool_call_id",call.getString("id")).put("content",text))
    }
    private fun photo(label: String) = JSONArray().put(JSONObject().put("type","text").put("text",label))
        .put(JSONObject().put("type","image_url").put("image_url",JSONObject().put("url","data:image/jpeg;base64,QUJD")))

    @Test fun statementAndQuestionAlwaysReachEcho() = runBlocking {
        val quick = QuickAssistant(echo,config) { _, content, tools, _ ->
            assertFalse(tools.toString().contains("ask_echo"))
            assertFalse(tools.toString().contains("call\""))
            assertFalse(content.toString().contains("Old system"))
            JSONObject().put("content","The answer is 42.")
        }
        val body = ask("I just called Hal.", "call","ask_echo","end_conversation")
        val end = quick.respond(body, dispatch).tool!!
        assertEquals("end_conversation",end.getJSONObject("function").getString("name"))
        result(body,end,"the glasses stop listening after your answer")
        repeat(2) { assertEquals("On it.",quick.respond(body,dispatch).words) }
        val question = ask("What did Hal say?")
        repeat(2) { assertEquals("On it.",quick.respond(question,dispatch).words) }
        assertEquals(listOf("@[glasses](skill:test) I just called Hal.","@[glasses](skill:test) What did Hal say?"),sent)
    }

    @Test fun phoneAndCameraCommandsStayLocal() = runBlocking {
        val quick = QuickAssistant(echo,config) { _, _, tools, _ ->
            val name = tools!!.getJSONObject(0).getJSONObject("function").getString("name")
            JSONObject().put("tool_calls", JSONArray().put(tool(name, if (name == "call") """{"who":"Hal"}""" else "{}")))
        }
        for ((question,name) in listOf("Call Hal" to "call","Take a picture" to "take_photo",
            "Start recording" to "record_video","Stop recording" to "stop_recording")) {
            val body = ask(question,name,"ask_echo")
            val call = quick.respond(body,dispatch).tool!!
            assertEquals(name,call.getJSONObject("function").getString("name"))
            assertNull(quick.respond(body,dispatch).tool)
            result(body,call,"Command failed")
            assertEquals("Command failed",quick.respond(body,dispatch).words)
        }
        assertNull(quick.respond(ask("Call Paul"),dispatch).tool)
        assertTrue(sent.isEmpty())
    }

    @Test fun messageCheckAndDraftHaveDifferentDestinations() = runBlocking {
        val quick = QuickAssistant(echo,config) { _, _, tools, _ ->
            if (tools == null) JSONObject().put("content","One message from Hal.")
            else JSONObject().put("tool_calls", JSONArray().put(tool("messages")))
        }
        val simple = ask("Check my messages", "messages")
        result(simple,quick.respond(simple,dispatch).tool!!,"Hal: meet at 10")
        assertEquals("One message from Hal.",quick.respond(simple,dispatch).words)
        assertTrue(sent.isEmpty())
        val complex = ask("Read my messages and draft a response","messages")
        result(complex,quick.respond(complex,dispatch).tool!!,"Hal: meet at 10")
        quick.respond(complex,dispatch)
        assertTrue(sent.single().contains("meet at 10"))
    }

    @Test fun attachedAndRequestedPicturesKeepOriginalWords() = runBlocking {
        val quick = QuickAssistant(echo,config) { _, content, tools, picture ->
            assertTrue(picture)
            assertNull(tools)
            assertTrue(content.toString().contains("QUJD"))
            JSONObject().put("content","Text on the label is ABC.")
        }
        val body = ask("What am I looking at?", "look_at_view", "take_photo")
        val call = quick.respond(body,dispatch).tool!!
        assertEquals("look_at_view",call.getJSONObject("function").getString("name"))
        assertTrue(sent.isEmpty())
        result(body,call,"the glasses photo is attached")
        body.getJSONArray("messages").put(JSONObject().put("role","user").put("content",photo("[Visor: the picture that look_at_view returned]")))
        repeat(2) { quick.respond(body,dispatch) }
        assertTrue(sent.single().startsWith("@[glasses](skill:test) What am I looking at?"))
        assertTrue(sent.single().contains("ABC"))
        assertFalse(sent.single().contains("QUJD"))
        val upfront = ask("placeholder")
        upfront.getJSONArray("messages").getJSONObject(1).put("content", photo("Read this label"))
        quick.respond(upfront,dispatch)
        assertEquals(2,sent.size)
        assertTrue(sent.last().contains("Read this label"))
    }

    @Test fun noInventedPhotoOrFalseSuccess() = runBlocking {
        val quick = QuickAssistant(echo,config) { _, _, _, _ -> JSONObject().put("content","I'll check.") }
        val body = ask("Read this label", "look_at_view")
        result(body,quick.respond(body,dispatch).tool!!,"camera failed")
        assertTrue(quick.respond(body,dispatch).words.contains("didn't get"))
        assertTrue(sent.isEmpty())
        assertEquals("Unconfirmed",quick.respond(ask("Check email")) { _, _ -> "Unconfirmed" }.words)
    }

    @Test fun modelFlagsAndVoiceEndpoint() = runBlocking {
        val requests = CopyOnWriteArrayList<JSONObject>()
        val host = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        host.createContext("/v1/chat/completions") { exchange ->
            requests.add(JSONObject(exchange.requestBody.bufferedReader().use { it.readText() }))
            val data = """{"choices":[{"message":{"content":"I'll check your email."}}]}""".toByteArray()
            exchange.sendResponseHeaders(200, data.size.toLong())
            exchange.responseBody.use { it.write(data) }
        }
        host.start()
        val settings = config.copy(url = "http://127.0.0.1:" + host.address.port + "/v1")
        val server = AgentServer(echo, quick = QuickAssistant(echo,settings)) { _, text, _, _ -> sent.add(text); Delivery() }
        server.bind()
        val job = launch(Dispatchers.IO) { server.serve() }
        try {
            val conn = URL("http://127.0.0.1:" + server.port + "/v1/chat/completions").openConnection() as HttpURLConnection
            conn.setRequestProperty("Authorization","Bearer " + echo.key)
            conn.setRequestProperty("Content-Type","application/json")
            conn.doOutput = true
            conn.readTimeout = 5000
            val input = ask("Check email", "ask_echo", "send_chat_message").put("stream",true)
            conn.outputStream.use { it.write(input.toString().toByteArray()) }
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            assertTrue(text.contains("I'll check your email."))
            assertEquals(listOf("@[glasses](skill:test) Check email"),sent)
            val payload = requests.single()
            assertEquals("none",payload.getString("reasoning_effort"))
            assertFalse(payload.getJSONObject("chat_template_kwargs").getBoolean("enable_thinking"))
            assertFalse(payload.has("tools"))
            assertFalse(payload.toString().contains("skill:test"))
        } finally { server.close(); job.cancelAndJoin(); host.stop(0) }
    }

    @Test fun absentPhotoDiagnosticsNeverReuseEarlierFrames() = runBlocking {
        val traces = mutableListOf<String>()
        val quick = QuickAssistant(echo,config,photoStatus={ traces.add(it) }) { _,_,_,_ -> error("Unexpected inference") }
        val input = ask("What am I looking?")
        val rows = input.getJSONArray("messages")
        rows.getJSONObject(1).put("content",photo("Earlier question"))
        rows.put(JSONObject().put("role","assistant").put("content","old"))
        rows.put(JSONObject().put("role","user").put("content","What am I looking?"))
        assertTrue(quick.respond(input,dispatch).words.contains("past photo"))
        assertTrue(traces.single().contains("not reused"))
        val miss = ask("What am I looking at?")
        miss.getJSONArray("messages").getJSONObject(0).put("content","The photo from the glasses did not arrive. The glasses have a camera killswitch on.")
        quick.respond(miss,dispatch)
        assertTrue(traces.last().contains("camera flag"))
        val tool = ask("Read this sign", "look_at_view")
        result(tool,quick.respond(tool,dispatch).tool!!,"no photo arrived from the glasses")
        quick.respond(tool,dispatch)
        assertTrue(traces.last().contains("waited"))
        assertTrue(sent.isEmpty())
    }

    @Test fun pictureInToolResultAndCombinedAudio() = runBlocking {
        val quick = QuickAssistant(echo,config) { _,content,_,picture ->
            assertTrue(picture)
            assertFalse(content.toString().contains("audio"))
            JSONObject().put("content","Blue.")
        }
        val body = ask("Read this sign","look_at_view")
        val tool = quick.respond(body,dispatch).tool!!
        val response = JSONObject().put("role","tool").put("tool_call_id",tool.getString("id"))
            .put("content",photo("attached"))
        body.getJSONArray("messages").put(response)
        quick.respond(body,dispatch)
        assertTrue(sent.single().contains("Read this sign"))
        val mixed = ask("ignored")
        mixed.getJSONArray("messages").getJSONObject(1).put("content",photo("Describe the light")
            .put(JSONObject().put("type","input_audio").put("input_audio","not forwarded")))
        quick.respond(mixed,dispatch)
        assertTrue(sent.last().contains("Describe the light"))
        assertEquals(2, sent.size)
    }
}
