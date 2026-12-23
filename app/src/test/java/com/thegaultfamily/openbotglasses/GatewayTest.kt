package com.thegaultfamily.openbotglasses

import org.json.*
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking

class GatewayTest {
    private val nativeCalls=mutableListOf<String>()
    private fun bridge()=ToolBridge(setOf("notify_user","glasses_status")){method,p->
        if(method=="tools/list")JSONObject("""{"tools":[{"name":"voice_speak"},{"name":"glasses_status"},{"name":"camera_photo"}]}""")
        else{
            nativeCalls.add(p.getString("name"))
            JSONObject().put("content",JSONArray().put(JSONObject().put("text","""{"link":"connected","worn":true}""")))
        }
    }
    private fun rpc(name:String)=JSONObject().put("method","tools/call").put("id",1)
        .put("params",JSONObject().put("name",name).put("arguments",JSONObject().put("mode","alert")))
    @Test fun permissionChecksForListAndInvoke()=runBlocking{
        val b=bridge()
        val tools=b.rpc(JSONObject("""{"method":"tools/list","id":1}"""))!!.getJSONObject("result").getJSONArray("tools")
        assertEquals(listOf("notify_user","glasses_status"),tools.objects().map{it.getString("name")})
        assertTrue(b.rpc(rpc("camera_photo"))!!.has("error"))
        assertTrue(b.rpc(rpc("voice_speak"))!!.has("error"))
        assertTrue(nativeCalls.isEmpty())
        repeat(2){assertFalse(b.rpc(rpc("notify_user"))!!.getJSONObject("result").getBoolean("isError"))}
        assertEquals(listOf("glasses_status","voice_speak"),nativeCalls)
    }
    @Test fun nativeToolResultPassesThrough()=runBlocking{
        val b=bridge()
        assertTrue(b.rpc(rpc("glasses_status"))!!.getJSONObject("result").has("content"))
        assertEquals(listOf("glasses_status"),nativeCalls)
        assertNull(b.rpc(rpc("glasses_status").apply{remove("id")}))
    }
    @Test fun asynchronousDelegationHasOneInferenceAndOneDelivery()=runBlocking{
        var rounds=0
        val sent=mutableListOf<String>()
        val g=Gateway(bridge(),"local",{req->
            rounds++
            assertEquals("none",req.getString("reasoning_effort"))
            assertFalse(req.getJSONObject("chat_template_kwargs").getBoolean("enable_thinking"))
            assertEquals("ask_echo",req.getJSONArray("tools").getJSONObject(1).getJSONObject("function").getString("name"))
            JSONObject("""{"choices":[{"message":{"tool_calls":[{"function":{"name":"ask_echo","arguments":"{\"request\":\"check the garage\"}"}}]}}]}""")
        },{text,_->sent.add(text);true})
        val req=JSONObject("""{"model":"local","messages":[{"role":"system","content":"private history"},{"role":"user","content":"check"}],"tools":[{"function":{"name":"end_conversation"}}]}""")
        val call=g.chat(req).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getJSONArray("tool_calls").getJSONObject(0)
        assertEquals("end_conversation",call.getJSONObject("function").getString("name"))
        req.getJSONArray("messages").put(JSONObject().put("role","tool").put("tool_call_id",call.getString("id")))
        repeat(2){assertTrue(g.chat(req).toString().contains("On it."))}
        assertEquals(1,rounds)
        assertEquals(listOf("check the garage"),sent)
    }
    @Test fun unrelatedToolsRemainVisors()=runBlocking{
        val output=JSONObject("""{"choices":[{"message":{"tool_calls":[{"function":{"name":"read_time"}}]}}]}""")
        val g=Gateway(bridge(),"local",{output},{_,_->error("No delegation")})
        assertSame(output,g.chat(JSONObject("""{"model":"local","messages":[{"role":"user","content":"Time?"}]}""")))
    }
}
