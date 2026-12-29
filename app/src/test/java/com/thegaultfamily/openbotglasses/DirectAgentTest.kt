package com.thegaultfamily.openbotglasses

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DirectAgentTest {
    private fun request(id:String)=JSONObject("""{"stream":false,"messages":[{"role":"system","content":"private"},{"role":"user","content":"earlier"},{"role":"assistant","content":"old"},{"role":"user","content":" check mail "}]}""")
        .put("model",agentModel(id))
    private fun answer(result:JSONObject)=result.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")

    @Test fun separateAgentsAndDuplicateDelivery()=runBlocking {
        val sent=mutableListOf<String>()
        val echo=DirectAgent("a"){text,_->sent.add(text);true}
        val other=DirectAgent("b"){_,_->false}
        assertNotEquals(agentPath("a"),agentPath("b"))
        assertEquals(agentModel("a"),echo.models().getJSONArray("data").getJSONObject(0).getString("id"))
        repeat(2){assertEquals("Sent to OpenBot.",answer(echo.chat(request("a"))))}
        assertTrue(runCatching{echo.chat(request("b"))}.isFailure)
        assertTrue(answer(other.chat(request("b"))).contains("uncertain"))
        assertEquals(listOf("check mail"),sent)
    }

    @Test fun noImplicitForwarding()=runBlocking {
        var calls=0
        val echo=DirectAgent("a"){_,_->calls++;true}
        val body=request("a")
        assertTrue(runCatching{echo.chat(body.put("stream",true))}.isFailure)
        body.put("stream",false)
        val last=body.getJSONArray("messages").getJSONObject(3)
        last.put("content",org.json.JSONArray("""[{"type":"text","text":"check"},{"type":"image_url"}]"""))
        assertTrue(answer(echo.chat(body)).contains("text only"))
        last.put("role","tool")
        assertTrue(runCatching{echo.chat(body)}.isFailure)
        assertTrue(directRoutes(JSONObject()).isEmpty())
        assertEquals(0,calls)
    }
}
