package com.thegaultfamily.openbotglasses

import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

// Visor stores the first model returned by each base URL. Bind both to one approved chat.
internal fun agentModel(id:String)="openbot-"+UUID.nameUUIDFromBytes(id.toByteArray())
internal fun agentPath(id:String)="/agents/"+agentModel(id)+"/v1"

internal class DirectAgent(
    id:String,
    private val submit:suspend (String,String)->Boolean
) {
    private val model=agentModel(id)
    private val lock=Mutex()
    private var previous=""
    private var completed=0L
    private var receipt=""

    fun models()=JSONObject().put("object","list").put("data",JSONArray().put(
        JSONObject().put("object","model").put("id",model).put("owned_by","openbot")))

    private fun say(text:String)=JSONObject().put("id","chatcmpl-"+UUID.randomUUID())
        .put("model",model).put("object","chat.completion").put("created",System.currentTimeMillis()/1000)
        .put("choices",JSONArray().put(JSONObject().put("index",0).put("finish_reason","stop")
            .put("message",JSONObject().put("role","assistant").put("content",text))))

    suspend fun chat(body:JSONObject):JSONObject {
        require(body.getString("model")==model && !body.optBoolean("stream"))
        val messages=body.getJSONArray("messages")
        val last=messages.getJSONObject(messages.length()-1)
        require(last.getString("role")=="user")
        val content=last.get("content")
        val text=when(content){
            is String -> content
            is JSONArray -> {
                val parts=mutableListOf<String>()
                for(i in 0 until content.length()){
                    val part=content.getJSONObject(i)
                    if(part.optString("type")!="text")return say("This agent accepts text only. Nothing was sent.")
                    parts.add(part.getString("text"))
                }
                parts.joinToString("\n")
            }
            else -> error("Expected text")
        }.trim()
        if(text.length !in 1..4000)return say("Please give a short spoken request. Nothing was sent.")
        return lock.withLock {
            if(text==previous && System.nanoTime()-completed < 5_000_000_000L)return@withLock say(receipt)
            val accepted=try{submit(text,UUID.randomUUID().toString())}
            catch(e:CancellationException){throw e}
            catch(_:Exception){false}
            receipt=if(accepted)"Sent to OpenBot." else "Delivery is uncertain. Check OpenBot before repeating."
            previous=text
            completed=System.nanoTime()
            say(receipt)
        }
    }
}

internal fun directRoutes(config:JSONObject):Map<String,DirectAgent>{
    val ids=config.optJSONArray("direct")?:return emptyMap()
    return (0 until ids.length()).associate { index ->
        val id=ids.getString(index)
        require(id.isNotBlank())
        val client=TaskClient(config.getString("openbot"),config.getString("openbotKey"))
        var ready=false
        agentPath(id) to DirectAgent(id){text,requestId->
            try{
                if(!ready){
                    val agents=client.connect()
                    require((0 until agents.length()).any{agents.getJSONObject(it).getString("id")==id})
                    ready=true
                }
                val result=client.submitChat(id,text,requestId)
                !result.isNull("messageId") && result.optString("messageId").isNotBlank()
            }catch(e:Exception){ready=false;throw e}
        }
    }
}
