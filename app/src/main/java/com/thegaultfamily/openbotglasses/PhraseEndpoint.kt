package com.thegaultfamily.openbotglasses

import java.io.BufferedInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import org.json.JSONArray
import org.json.JSONObject

/** Visor's custom phrase provider. Never forward history, model instructions or tool definitions. */
internal class PhraseEndpoint(private val key:String, private val wake:()->String={"Echo"}, private val report:(String)->Unit={}, private val gateway:PhoneGateway?=null, private val routes:Map<String,DirectAgent> = emptyMap(), private val dispatch:suspend (String)->String) {
    companion object {
        const val PORT=18788
        const val URL="http://127.0.0.1:18788/v1"
        const val MODEL="openbot-primary"
    }
    private val server=ServerSocket()
    private val slots=Semaphore(4)
    private val receipts=linkedMapOf<String,String>()
    fun close() { server.close() }

    suspend fun serve()=withContext(Dispatchers.IO) {
        server.reuseAddress=true
        server.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"),PORT),8)
        try {
            while(isActive) {
                val socket=server.accept()
                if(!slots.tryAcquire()){socket.close();continue}
                launch {
                    try { socket.use { handle(it) } }
                    catch(e:CancellationException){throw e}
                    catch(_:Exception){ /* malformed or disconnected local client */ }
                    finally { slots.release() }
                }
            }
        } finally { close() }
    }

    private suspend fun handle(socket:Socket) {
        socket.soTimeout=4000
        val input=BufferedInputStream(socket.getInputStream())
        var remaining=16384
        fun line():String {
            val s=StringBuilder()
            while(--remaining>=0) {
                val c=input.read()
                require(c>=0)
                if(c==10)return s.toString().removeSuffix("\r")
                s.append(c.toChar())
            }
            error("Header too large")
        }
        fun send(status:Int,json:JSONObject=JSONObject().put("error","Request refused")) {
            val bytes=json.toString().toByteArray()
            val reason=if(status==200)"OK" else "Error"
            socket.getOutputStream().apply {
                write("HTTP/1.1 $status $reason\r\nContent-Type: application/json\r\nCache-Control: no-store\r\nConnection: close\r\nContent-Length: ${bytes.size}\r\n\r\n".toByteArray())
                write(bytes);flush()
            }
        }
        val request=line().split(' ')
        require(request.size==3)
        val headers=mutableMapOf<String,String>()
        while(true) {
            val header=line()
            if(header.isEmpty())break
            val name=header.substringBefore(':').lowercase()
            require(':' in header && name !in headers)
            headers[name]=header.substringAfter(':').trim()
        }
        if("origin" in headers || headers["host"]!="127.0.0.1:$PORT")return send(403)
        if(!MessageDigest.isEqual(headers["authorization"].orEmpty().toByteArray(),"Bearer $key".toByteArray())){report("Phrase key rejected");return send(401)}
        val path=request[1]
        val direct=routes[if(request[0]=="GET")path.removeSuffix("/models") else path.removeSuffix("/chat/completions")]
        if(direct!=null && request[0]=="GET" && path.endsWith("/models"))return send(200,direct.models())
        val link=gateway
        if(request[0]=="GET" && request[1]=="/v1/models" && link!=null)return send(200,link.models())
        if(request[0]=="GET" && request[1]=="/v1/models")return send(200,JSONObject().put("object","list")
            .put("data",JSONArray().put(JSONObject().put("id",MODEL).put("object","model").put("owned_by","openbot"))))
        val mcp=link!=null && request[1]=="/mcp"
        if(mcp && request[0]!="POST")return send(405)
        if(request[0]!="POST" || (!mcp && path!="/v1/chat/completions" && !(direct!=null && path.endsWith("/chat/completions"))))return send(404)
        if("transfer-encoding" in headers || headers["content-type"]?.substringBefore(';')?.trim()!="application/json")return send(415)
        val length=headers["content-length"]?.toIntOrNull() ?: return send(411)
        if(length !in 1..8388608)return send(413)
        val bytes=ByteArray(length)
        java.io.DataInputStream(input).readFully(bytes)
        val body=try {JSONObject(String(bytes,Charsets.UTF_8))}catch(_:Exception){return send(400)}
        if(direct!=null){
            val answer=try{direct.chat(body)}catch(e:CancellationException){throw e}
            catch(_:Exception){return send(400)}
            return send(200,answer)
        }
        if(link!=null) {
            val answer=try { if(mcp)link.mcp(body) else link.chat(body) }
            catch(e:CancellationException){throw e}
            catch(e:Exception){report("Gateway failed • check server settings");return send(502)}
            if(answer==null){
                socket.getOutputStream().write("HTTP/1.1 202 Accepted\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                return
            }
            return send(200,answer)
        }
        val result=try { completion(body) } catch(e:CancellationException){throw e} catch(_:Exception){report("Unsupported phrase request");return send(400)}
        send(200,result)
    }

    internal suspend fun completion(body:JSONObject):JSONObject {
        require(body.optString("model")==MODEL && !body.optBoolean("stream"))
        val messages=body.getJSONArray("messages")
        val last=messages.getJSONObject(messages.length()-1)
        fun response(message:JSONObject,reason:String="stop")=JSONObject().put("id","chatcmpl-"+UUID.randomUUID())
            .put("object","chat.completion").put("model",MODEL).put("created",System.currentTimeMillis()/1000)
            .put("choices",JSONArray().put(JSONObject().put("index",0).put("finish_reason",reason).put("message",message)))
        fun say(text:String)=response(JSONObject().put("role","assistant").put("content",text))
        // Visor posts a second round after running end_conversation. Never dispatch that round.
        if(last.optString("role")=="tool") {
            val id=last.getString("tool_call_id")
            return say(requireNotNull(synchronized(receipts){receipts[id]}))
        }
        require(last.getString("role")=="user")
        val content=last.get("content")
        val text=when(content) {
            is String -> content
            is JSONArray -> (0 until content.length()).map { content.getJSONObject(it) }.map {
                if(it.optString("type")!="text"){
                    report("Attachment received • use transcript mode")
                    return say("Please use text transcription in Visor. What would you like me to do?")
                }
                it.getString("text")
            }.joinToString(" ")
            else -> error("Missing text")
        }.trim()
        val clean=Router.phraseText(text,wake())
        if(clean.isBlank()){
            report("Wake word only • listening requested")
            return say("What would you like me to do?")
        }
        if(clean.length>GlassesFormat.maxRequestLength)return say("Please shorten that request.")
        val receipt=dispatch(clean)
        report(receipt)
        val tools=body.optJSONArray("tools")
        val canEnd=tools!=null && (0 until tools.length()).any {
            tools.optJSONObject(it)?.optJSONObject("function")?.optString("name")=="end_conversation"
        }
        if(!canEnd)return say(receipt)
        val id="call_"+UUID.randomUUID()
        synchronized(receipts){
            if(receipts.size>=32)receipts.remove(receipts.keys.first())
            receipts[id]=receipt
        }
        val function=JSONObject().put("name","end_conversation").put("arguments","{}")
        val call=JSONObject().put("id",id).put("type","function").put("function",function)
        return response(JSONObject().put("role","assistant").put("content","").put("tool_calls",JSONArray().put(call)),"tool_calls")
    }
}
