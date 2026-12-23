package com.thegaultfamily.openbotglasses

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.*
import java.net.URI
import java.util.concurrent.TimeUnit

internal class ListenerProblem(message:String):Exception(message)

internal class TaskClient(private val url:String,private val key:String) {
    companion object {
        private val http=OkHttpClient.Builder().callTimeout(14,TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
        fun validate(url:String) {
            val u=URI(url)
            require(u.host!=null && u.userInfo==null && u.fragment==null && u.query==null)
            if(u.scheme!="https") { require(u.scheme=="http"); Api.validateUrl("http://"+u.rawAuthority) }
        }
        fun unpack(body:JSONObject):JSONObject {
            if(body.has("error"))throw ListenerProblem("MCP rejected the request. Check the endpoint and task permission.")
            val result=body.getJSONObject("result")
            if(result.optBoolean("isError"))throw ListenerProblem("OpenBot refused the task lookup. Check the MCP grant.")
            return result.optJSONObject("structuredContent")
                ?: JSONObject(result.getJSONArray("content").getJSONObject(0).getString("text"))
        }
    }
    init {validate(url);require(key.isNotBlank())}
    private var session:String?=null
    private var version="2025-06-18"
    private var seq=0
    private suspend fun rpc(method:String,params:JSONObject,notify:Boolean=false)=withContext(Dispatchers.IO) {
        val payload=JSONObject().put("jsonrpc","2.0").put("method",method).put("params",params)
        if(!notify)payload.put("id",++seq)
        val request=Request.Builder().url(url).header("Authorization","Bearer $key")
            .header("Accept","application/json, text/event-stream")
            .apply {
                if(method!="initialize")header("MCP-Protocol-Version",version)
                session?.let{header("Mcp-Session-Id",it)}
            }.post(payload.toString().toRequestBody("application/json".toMediaType())).build()
        http.newCall(request).execute().use { r ->
            if(!r.isSuccessful)throw ListenerProblem(when(r.code) {
                401,403 -> "Access refused. Use Visor’s OpenBot MCP key with Tasks enabled."
                else -> "MCP returned HTTP "+r.code+". Check the full URL."
            })
            if(method=="initialize")session=r.header("Mcp-Session-Id")
            if(notify)return@use JSONObject()
            val result=JSONObject(r.body!!.string())
            if(result.optInt("id")!=seq)throw ListenerProblem("Unexpected MCP response.")
            result
        }
    }
    suspend fun connect():JSONArray {
        session=null
        val hello=rpc("initialize",JSONObject().put("protocolVersion",version)
            .put("clientInfo",JSONObject().put("name","openbot-listener").put("version","0.3.0"))
            .put("capabilities",JSONObject()))
        version=hello.getJSONObject("result").getString("protocolVersion")
        rpc("notifications/initialized",JSONObject(),true)
        return call("list_agents").getJSONArray("agents")
    }
    suspend fun submitChat(agent:String,message:String,id:String):JSONObject {
        return call("send_chat_message",JSONObject().put("agentId",agent).put("text",message).put("requestId",id))
    }
    private suspend fun call(name:String,args:JSONObject=JSONObject())=
        unpack(rpc("tools/call",JSONObject().put("name",name).put("arguments",args)))
    suspend fun recent(offset:Int)=call("list_tasks",JSONObject().put("offset",offset).put("limit",50)).getJSONArray("tasks")
    suspend fun result(id:String,wait:Boolean):JSONObject {
        val args=JSONObject().put("receipt",id)
        return if(wait)call("wait_for_task",args.put("seconds",4)) else call("get_task_result",args)
    }
}

internal fun JSONArray.objects()=(0 until length()).map{getJSONObject(it)}
internal val terminal=setOf("completed","cancelled","failed","interrupted")
internal class Inbox(val data:JSONObject=JSONObject()) {
    var cursor:String?
        get()=if(data.has("cursor"))data.getString("cursor") else null
        set(value){data.put("cursor",value)}
    val items=(data.optJSONArray("items")?:JSONArray()).objects().toMutableList()
    fun discover(rows:List<JSONObject>,names:Map<String,String>,disabled:Set<String>) {
        val first=cursor==null
        val fresh=rows.takeWhile{it.getString("receipt")!=cursor}
        for(row in fresh.asReversed()) {
            val id=row.getString("receipt")
            val agent=row.getString("agentId")
            val state=row.getString("state")
            if((first && state in terminal) || agent in disabled || items.any{it.getString("id")==id})continue
            items.add(0,JSONObject().put("id",id).put("agent",agent).put("name",names[agent]?:"OpenBot")
                .put("request",row.optString("text")).put("state",state).put("pending",true).put("found",System.currentTimeMillis()))
        }
        cursor=rows.firstOrNull()?.getString("receipt")?:cursor.orEmpty()
    }
    fun update(item:JSONObject,response:JSONObject,speak:Boolean) {
        require(response.getString("receipt")==item.getString("id"))
        val state=response.getString("state")
        item.put("state",state)
        if(state in terminal) {
            item.put("pending",false).put("observedMs",(System.currentTimeMillis()-item.optLong("found")).coerceAtLeast(0L))
            if(state=="completed" && !response.isNull("answer")) {
                // One optional directive, only at the start of a final answer. No executable actions.
                val raw=response.getString("answer").trimStart()
                val marker=Regex("""^\[(speak|alert|silent)\](?:\s+|$)""",RegexOption.IGNORE_CASE).find(raw)
                item.put("mode",marker?.groupValues?.get(1)?.lowercase()?:"speak")
                item.put("answer",raw.drop(marker?.value?.length?:0).take(16000))
            }
        }
        if(state in terminal || state=="waiting_for_person") {
            if(item.optString("handled")!=state) {
                item.put("handled",state).put("queued",speak && item.optString("mode")!="silent")
            }
        } else {
            item.remove("handled")
            item.remove("queued")
        }
    }
    fun speech(item:JSONObject,automatic:Boolean=true):String {
        val name=item.getString("name").take(70)
        if(automatic && item.optString("mode")=="alert")return "$name has an update. Check OpenBot."
        return when(val state=item.getString("state")){
            "completed" -> if(item.optString("answer").isBlank())"$name finished. Check OpenBot for details."
                else GlassesFormat.spoken(item.getString("answer"))?.let{"$name. $it"}?:"$name finished. Check OpenBot for details."
            "waiting_for_person" -> "$name needs your input. Please check OpenBot."
            else -> "$name. The task was $state."
        }
    }
    fun encode():String {
        items.removeAll(items.filter{!it.optBoolean("pending") && !it.optBoolean("queued")}.drop(40).toSet())
        return data.put("items",JSONArray(items)).toString()
    }
}
