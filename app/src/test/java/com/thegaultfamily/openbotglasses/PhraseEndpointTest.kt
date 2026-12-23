package com.thegaultfamily.openbotglasses

import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

class PhraseEndpointTest {
    private fun body()=JSONObject("""{"model":"openbot-primary","messages":[{"role":"system","content":"Visor instructions"},{"role":"user","content":"old task"},{"role":"assistant","content":"old answer"},{"role":"user","content":"check the lights"}],"tools":[{"type":"function","function":{"name":"end_conversation"}}]}""")
    @Test fun endRoundDoesNotSendAgain()=runBlocking {
        val sent=mutableListOf<String>()
        val api=PhraseEndpoint("secret"){sent.add(it);"Sending."}
        val req=body()
        val msg=api.completion(req).getJSONArray("choices").getJSONObject(0).getJSONObject("message")
        val call=msg.getJSONArray("tool_calls").getJSONObject(0)
        assertEquals("end_conversation",call.getJSONObject("function").getString("name"))
        req.getJSONArray("messages").put(msg).put(JSONObject().put("role","tool").put("tool_call_id",call.getString("id")))
        repeat(2){assertEquals("Sending.",api.completion(req).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content"))}
        assertEquals(listOf("check the lights"),sent)
    }
    @Test fun rejectUnknownToolsAndMedia()=runBlocking {
        val api=PhraseEndpoint("secret"){error("Unexpected dispatch")}
        val req=body()
        req.getJSONArray("messages").put(JSONObject("""{"role":"user","content":[{"type":"image_url"}]}"""))
        assertTrue(api.completion(req).toString().contains("use text transcription"))
        req.getJSONArray("messages").put(JSONObject("""{"role":"tool","tool_call_id":"fake"}"""))
        assertTrue(runCatching{api.completion(req)}.isFailure)
    }
    @Test fun loopbackRequiresItsOwnKey()=runBlocking {
        val api=PhraseEndpoint("secret"){"Sending."}
        val job=launch(Dispatchers.IO){try{api.serve()}catch(_:java.net.SocketException){}}
        fun probe(key:String):Int {
            val connection=URL(PhraseEndpoint.URL+"/models").openConnection() as HttpURLConnection
            connection.setRequestProperty("Authorization","Bearer $key")
            return try {connection.responseCode} finally {connection.disconnect()}
        }
        try {
            withTimeout(4000){while(runCatching{probe("wrong")}.getOrNull()==null)delay(50)}
            assertEquals(401,probe("wrong"));assertEquals(200,probe("secret"))
        } finally {api.close();job.cancelAndJoin()}
    }
    @Test fun explicitWakeNameWinsOverMentionedSpecialist() {
        val aliases=mapOf("Assistant" to "a","Home Machine" to "b")
        val routes=Router.routes(aliases,"a","Echo")
        assertEquals("a" to "have Home Machine check the lights",Router.choose("Echo, have Home Machine check the lights",routes))
        assertEquals("b" to "check the lights",Router.choose("Hey Meta, Home Machine, check the lights",routes))
        assertNull(Router.choose("Echo, test",Router.routes(aliases,"removed","Echo")))
        assertTrue(runCatching{Router.routes(aliases,"a","Home Machine")}.isFailure)
    }
    @Test fun wakeAloneKeepsTurnOpenThenSendsOnce()=runBlocking {
        val sent=mutableListOf<String>()
        val api=PhraseEndpoint("secret",{"Oswin"}){sent.add(it);"Sending."}
        val req=body()
        for(text in listOf("", "Oswin.", "hey Oswin!", "Hey Meta, Oswin", "...")) {
            req.getJSONArray("messages").getJSONObject(3).put("content",text)
            val msg=api.completion(req).getJSONArray("choices").getJSONObject(0).getJSONObject("message")
            assertFalse(msg.has("tool_calls"))
            assertTrue(msg.getString("content").endsWith("?"))
        }
        assertTrue(sent.isEmpty())
        req.getJSONArray("messages").put(JSONObject().put("role","user").put("content","Oswin, test"))
        api.completion(req)
        assertEquals(listOf("test"),sent)
    }
    @Test fun claimedRequestsRespectPrimaryAndDirectNames() {
        val aliases=mapOf("Assistant" to "a","Home Machine" to "b")
        fun route(text:String,primary:String="a")=Router.voice(text,aliases,primary,"Echo","Home Machine")
        assertEquals("a" to "",route("Echo!"))
        assertEquals("a" to "have Home Machine check",route("Hey Echo, have Home Machine check"))
        assertEquals("a" to "what did Home Machine do?",route("what did Home Machine do?"))
        assertNull(route("what did Home Machine do?","disabled"))
        assertEquals("b" to "check",route("Hey Meta, Home Machine, check"))
    }
}
