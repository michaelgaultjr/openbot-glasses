package com.thegaultfamily.openbotglasses

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress

class MonitorTest {
    private fun row(id:String,state:String)=JSONObject().put("receipt",id).put("state",state).put("agentId","echo").put("text","check")
    private val names=mapOf("echo" to "Echo")
    @Test fun firstSyncSilentAndFastTasksDetected(){
        val box=Inbox()
        box.discover(listOf(row("old","completed"),row("pending","running")),names,emptySet())
        assertEquals("pending",box.items.single().getString("id"))
        box.discover(listOf(row("fast","completed"),row("old","completed")),names,emptySet())
        assertEquals(2,box.items.size)
        assertEquals("fast",box.items.first().getString("id"))
    }
    @Test fun resumeAndDeduplicate(){
        val box=Inbox()
        box.discover(emptyList(),names,emptySet())
        box.discover(listOf(row("a","running")),names,emptySet())
        val item=box.items.single()
        box.update(item,row("a","waiting_for_person"),true)
        assertTrue(item.getBoolean("queued"))
        item.put("queued",false)
        box.update(item,row("a","waiting_for_person"),true)
        assertFalse(item.getBoolean("queued"))
        box.update(item,row("a","completed").put("answer","Garage closed.\n\nDetail"),true)
        assertEquals("Echo. Garage closed.",box.speech(item))
        assertTrue(item.getBoolean("queued"))
        item.put("queued",false)
        val reopened=Inbox(JSONObject(box.encode()))
        reopened.discover(listOf(row("a","completed")),names,emptySet())
        assertFalse(reopened.items.single().getBoolean("queued"))
        assertFalse(reopened.items.single().getBoolean("pending"))
    }
    @Test fun mutedAndFiltered(){
        val box=Inbox()
        box.discover(listOf(row("a","running")),names,setOf("echo"))
        assertTrue(box.items.isEmpty())
        box.discover(listOf(row("b","running")),names,emptySet())
        box.update(box.items.single(),row("b","failed"),false)
        assertFalse(box.items.single().getBoolean("queued"))
    }
    @Test fun httpContract()=runBlocking {
        val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        val calls=mutableListOf<String>()
        server.createContext("/mcp"){x->
            val request=JSONObject(x.requestBody.bufferedReader().readText())
            val method=request.getString("method")
            val name=request.getJSONObject("params").optString("name",method)
            calls.add(name)
            if(x.requestHeaders.getFirst("Authorization")!="Bearer test"){x.sendResponseHeaders(401,-1);x.close();return@createContext}
            if(!request.has("id")){x.sendResponseHeaders(202,-1);x.close();return@createContext}
            val result=if(method=="initialize")JSONObject().put("protocolVersion","2025-06-18") else
                JSONObject().put("structuredContent",when(name){
                    "list_agents" -> JSONObject("""{"agents":[{"id":"echo","name":"Echo"}]}""")
                    "list_tasks" -> JSONObject("""{"tasks":[]}""")
                    else -> row("r","completed")
                })
            val body=JSONObject().put("id",request.getInt("id")).put("result",result).toString().toByteArray()
            x.sendResponseHeaders(200,body.size.toLong());x.responseBody.use{it.write(body)}
        }
        server.start()
        try{
            val client=TaskClient("http://127.0.0.1:${server.address.port}/mcp","test")
            assertEquals(1,client.connect().length())
            assertEquals(0,client.recent(0).length())
            client.result("r",true);client.result("r",false)
            assertEquals(listOf("initialize","notifications/initialized","list_agents","list_tasks","wait_for_task","get_task_result"),calls)
        }finally{server.stop(0)}
    }

    @Test fun agentCanReduceSpeechButCannotOverrideMute(){
        fun result(text:String,enabled:Boolean):JSONObject {
            val box=Inbox()
            box.discover(listOf(row("a","running")),names,emptySet())
            return box.items.single().also{box.update(it,row("a","completed").put("answer",text),enabled)}
        }
        val silent=result("[silent] Archived.",true)
        assertFalse(silent.getBoolean("queued"))
        assertEquals("Archived.",silent.getString("answer"))
        assertFalse(result("[speak] Done.",false).getBoolean("queued"))
        val alert=result("[alert] Private.",true)
        assertTrue(alert.getBoolean("queued"))
        assertFalse(Inbox().speech(alert).contains("Private"))
        assertEquals("Echo. Private.",Inbox().speech(alert,false))
        assertEquals("speak",result("Use [silent] here",true).getString("mode"))
    }
}
