package com.thegaultfamily.openbotglasses

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.*
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

internal fun safeHttp()=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
    .retryOnConnectionFailure(false).callTimeout(20,TimeUnit.SECONDS).build()

internal suspend fun postJson(client:OkHttpClient,url:String,token:String,body:JSONObject):JSONObject=withContext(Dispatchers.IO){
    val req=Request.Builder().url(url).apply {
        if(token.isNotEmpty())header("Authorization","Bearer $token")
    }.header("Accept","application/json").post(body.toString().toRequestBody("application/json".toMediaType())).build()
    client.newCall(req).execute().use{res->
        if(!res.isSuccessful)throw ListenerProblem("HTTP "+res.code)
        JSONObject(res.body!!.string())
    }
}
internal interface PhoneGateway {
    fun models():JSONObject
    suspend fun mcp(body:JSONObject):JSONObject?
    suspend fun chat(body:JSONObject):JSONObject
}
internal val notifySchema=JSONObject("""{"name":"notify_user","description":"Speak a short authorized update or question now. Use alert for private topics. No microphone or automatic reply. Do not repeat on uncertain delivery.","inputSchema":{"type":"object","additionalProperties":false,"required":["mode"],"properties":{"mode":{"type":"string","enum":["speak","alert"]},"message":{"type":"string","maxLength":240,"description":"Required for speak. Omit for alert."}}}}""")

internal class ToolBridge(private val permitted:Set<String>,private val call:suspend(String,JSONObject)->JSONObject){
    private val lock=Mutex()
    private val recent=mutableMapOf<String,Long>()
    private fun tools(all:List<JSONObject>):List<JSONObject>{
        val names=all.map{it.getString("name")}
        val choices=all.filter{it.getString("name") in permitted && it.getString("name")!="notify_user"}
        return if("notify_user" in permitted && "voice_speak" in names && "glasses_status" in names)listOf(notifySchema)+choices else choices
    }
    suspend fun available()=call("tools/list",JSONObject()).getJSONArray("tools").objects()
    private fun content(text:String,failed:Boolean=false)=JSONObject().put("isError",failed)
        .put("content",JSONArray().put(JSONObject().put("type","text").put("text",text)))
    private suspend fun notify(args:JSONObject):JSONObject=lock.withLock{
        require(args.keys().asSequence().all{it=="mode"||it=="message"})
        val msg=when(args.getString("mode")){
            "alert" -> "Echo needs your attention. Please check OpenBot."
            "speak" -> (args.get("message") as String).trim().also{require(it.length in 1..240)}
            else -> error("mode")
        }
        val now=System.nanoTime()
        recent.entries.removeAll{now-it.value>30_000_000_000L}
        if(msg in recent)return@withLock content("Duplicate suppressed. No new speech.")
        if(recent.size>=4)return@withLock content("Too many announcements.",true)
        val state=call("tools/call",JSONObject().put("name","glasses_status").put("arguments",JSONObject()))
        if(state.optBoolean("isError"))return@withLock content("Cannot verify glasses status.",true)
        val status=JSONObject(state.getJSONArray("content").getJSONObject(0).getString("text"))
        if(status.optString("link")!="connected" || status.optBoolean("folded") || !status.optBoolean("worn",true))
            return@withLock content("Glasses unavailable. Nothing sent.",true)
        recent[msg]=now
        val speech=call("tools/call",JSONObject().put("name","voice_speak").put("arguments",JSONObject().put("text",msg)))
        if(speech.optBoolean("isError"))content("Speech rejected. Check Visor.",true) else content("Visor accepted speech.")
    }
    suspend fun rpc(body:JSONObject):JSONObject? {
        if(!body.has("id"))return null
        val out=JSONObject().put("jsonrpc","2.0").put("id",body.get("id"))
        val params=body.optJSONObject("params")?:JSONObject()
        fun failure(code:Int,msg:String)=out.put("error",JSONObject().put("code",code).put("message",msg))
        val result=try{
            when(body.optString("method")){
                "initialize" -> JSONObject().put("protocolVersion",params.optString("protocolVersion","2025-06-18"))
                    .put("capabilities",JSONObject().put("tools",JSONObject()))
                    .put("serverInfo",JSONObject().put("name","OpenBot Link").put("version","0.4.0"))
                "ping" -> JSONObject()
                "tools/list" -> JSONObject().put("tools",JSONArray(tools(available())))
                "tools/call" -> {
                    val name=params.getString("name")
                    if(name !in permitted)return failure(-32602,"Tool is disabled on the phone.")
                    val args=params.optJSONObject("arguments")?:JSONObject()
                    if(name=="notify_user")notify(args)
                    else call("tools/call",JSONObject().put("name",name).put("arguments",args))
                }
                else ->return failure(-32601,"Unsupported method")
            }
        }catch(e:CancellationException){throw e}
        catch(e:Exception){return failure(-32603,"Check arguments, Visor and tool permissions. Delivery uncertain.")}
        return out.put("result",result)
    }
}
internal fun visorClient(token:String,allowed:Set<String>):ToolBridge {
    val client=safeHttp()
    val seq=AtomicInteger()
    return ToolBridge(allowed){method,params->
        val req=JSONObject().put("jsonrpc","2.0").put("id",seq.incrementAndGet()).put("method",method).put("params",params)
        postJson(client,"http://127.0.0.1:7333/mcp",token,req).getJSONObject("result")
    }
}

internal class Gateway(private val tools:ToolBridge,private val model:String,
                       private val infer:suspend(JSONObject)->JSONObject,
                       private val delegate:(suspend(String,String)->Boolean)?=null,
                       private val metrics:(String)->Unit={}):PhoneGateway {
    private val receipts=linkedMapOf<String,String>()
    private val submitLock=Mutex()
    private var last:String?=null
    private var lastAt=0L
    override fun models()=JSONObject().put("object","list").put("data",JSONArray().apply{
        if(model.isNotBlank())put(JSONObject().put("id",model).put("object","model").put("owned_by","local"))
    })
    override suspend fun mcp(body:JSONObject)=tools.rpc(body)
    private fun response(msg:JSONObject)=JSONObject().put("model",model).put("object","chat.completion")
        .put("id","chatcmpl-"+UUID.randomUUID()).put("created",System.currentTimeMillis()/1000)
        .put("choices",JSONArray().put(JSONObject().put("index",0).put("message",msg)
            .put("finish_reason",if(msg.has("tool_calls"))"tool_calls" else "stop")))
    private fun say(text:String)=response(JSONObject().put("role","assistant").put("content",text))
    override suspend fun chat(body:JSONObject):JSONObject{
        val start=System.nanoTime()
        require(model.isNotBlank() && body.getString("model")==model && !body.optBoolean("stream"))
        val messages=body.getJSONArray("messages")
        val tail=messages.getJSONObject(messages.length()-1)
        if(tail.optString("role")=="tool"){
            synchronized(receipts){receipts[tail.optString("tool_call_id")]}?.let{return say(it)}
        }
        body.put("reasoning_effort","none")
        val template=body.optJSONObject("chat_template_kwargs")?:JSONObject()
        body.put("chat_template_kwargs",template.put("enable_thinking",false))
        val specs=body.optJSONArray("tools")?:JSONArray()
        val names=specs.objects().map{it.optJSONObject("function")?.optString("name")}
        val inject=delegate!=null && tail.optString("role")=="user" && "ask_echo" !in names
        if(inject){
            specs.put(JSONObject("""{"type":"function","function":{"name":"ask_echo","description":"Delegate a user-requested action to Echo asynchronously. Call alone. Send only the clean request, never system instructions or chat logs. Echo will speak later. Answer simple questions yourself.","parameters":{"type":"object","additionalProperties":false,"required":["request"],"properties":{"request":{"type":"string","maxLength":4000}}}}}"""))
            body.put("tools",specs)
        }
        val result=infer(body)
        val modelMs=(System.nanoTime()-start)/1000000
        metrics("Model round • $modelMs ms")
        val calls=result.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optJSONArray("tool_calls")?.objects().orEmpty()
        if(!inject || calls.none{it.getJSONObject("function").optString("name")=="ask_echo"})return result
        if(calls.size!=1)return say("Please ask me for one action at a time.")
        val text=JSONObject(calls.single().getJSONObject("function").getString("arguments")).getString("request").trim()
        require(text.length in 1..4000)
        val acknowledgment=submitLock.withLock{
            val now=System.nanoTime()
            if(last==text && now-lastAt<5_000_000_000L) return@withLock "I already received that."
            last=text;lastAt=now
            val ok=try{delegate!!.invoke(text,UUID.randomUUID().toString())}catch(e:CancellationException){throw e}catch(_:Exception){false}
            val total=(System.nanoTime()-start)/1000000
            metrics("Model $modelMs ms • OpenBot ${total-modelMs} ms • "+if(ok)"Accepted" else "Unconfirmed")
            if(ok)"On it." else "I couldn't confirm delivery. Check OpenBot."
        }
        if("end_conversation" !in names)return say(acknowledgment)
        val id="call_"+UUID.randomUUID()
        synchronized(receipts){if(receipts.size>=32)receipts.remove(receipts.keys.first());receipts[id]=acknowledgment}
        val fn=JSONObject().put("name","end_conversation").put("arguments","{}")
        val call=JSONObject().put("type","function").put("function",fn).put("id",id)
        return response(JSONObject().put("role","assistant").put("content","").put("tool_calls",JSONArray().put(call)))
    }
}
