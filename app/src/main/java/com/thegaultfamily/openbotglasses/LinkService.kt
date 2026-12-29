package com.thegaultfamily.openbotglasses

import android.app.*
import android.content.Intent
import android.os.IBinder
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.net.ssl.*

internal class Pairing(code:String) {
    private val parts=code.trim().split('|')
    val endpoint=parts[0]
    val key=parts[1]
    val client:OkHttpClient
    init {
        require(parts.size==3 && endpoint.startsWith("https://") && key.length>=32)
        TaskClient.validate(endpoint)
        val cert=CertificateFactory.getInstance("X.509").generateCertificate(Base64.getDecoder().decode(parts[2]).inputStream())
        val keys=KeyStore.getInstance(KeyStore.getDefaultType()).apply{load(null);setCertificateEntry("relay",cert)}
        val tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply{init(keys)}.trustManagers.single() as X509TrustManager
        val context=SSLContext.getInstance("TLS").apply{init(null,arrayOf<TrustManager>(tm),null)}
        client=safeHttp().newBuilder().sslSocketFactory(context.socketFactory,tm)
            .readTimeout(35,TimeUnit.SECONDS).callTimeout(40,TimeUnit.SECONDS).build()
    }
    suspend fun run(gateway:PhoneGateway) {
        var ack=JSONObject()
        var backoff=1000L
        while(currentCoroutineContext().isActive){
            try {
                val next=postJson(client,endpoint+"/exchange",key,ack)
                Live.voice.value="Relay connected"
                backoff=1000L
                ack=JSONObject()
                if(next.has("ticket")){
                    val ticket=next.getString("ticket")
                    val request=next.getJSONObject("request")
                    val answer=gateway.mcp(request)?:JSONObject()
                    ack=JSONObject().put("ticket",ticket).put("answer",answer)
                }
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                Live.voice.value="Relay unreachable • check pairing and VPN"
                delay(backoff);backoff=(backoff*2).coerceAtMost(15000)
            }
        }
    }
}

internal fun configuredGateway(config:JSONObject):Gateway {
    val tools=visorClient(config.getString("visor"),config.getJSONArray("tools").let{a->(0 until a.length()).map{a.getString(it)}.toSet()})
    val model=config.optString("model")
    val http=safeHttp()
    val delegate:(suspend(String,String)->Boolean)?=if(config.optString("agent").isBlank())null else {
        val client=TaskClient(config.getString("openbot"),config.getString("openbotKey"))
        var initialized=false
        val submit:suspend(String,String)->Boolean={text,id->
            try{
                if(!initialized){client.connect();initialized=true}
                val response=client.submitChat(config.getString("agent"),text,id)
                response.optString("messageId").isNotBlank() && !response.isNull("messageId")
            }catch(e:Exception){initialized=false;throw e}
        }
        submit
    }
    return Gateway(tools,model,{body->
        postJson(http,config.getString("omlx")+"/chat/completions",config.optString("omlxKey"),body)
    },delegate,{Live.status.value=it})
}

class LinkService:Service() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var endpoint:PhraseEndpoint?=null
    private lateinit var store:Store
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onCreate(){
        super.onCreate()
        store=Store(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("link","Connection",NotificationManager.IMPORTANCE_LOW).apply{setSound(null,null);setShowBadge(false)})
        startForeground(1,Notification.Builder(this,"link").setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("OpenBot Link").setContentText("Phone gateway running").setLocalOnly(true)
            .setOnlyAlertOnce(true).setOngoing(true).setContentIntent(PendingIntent.getActivity(this,0,
                Intent(this,LinkActivity::class.java),PendingIntent.FLAG_IMMUTABLE)).build())
        if(!store.enabled){stopSelf();return}
        try{
            val config=JSONObject(store.token)
            val gateway=configuredGateway(config)
            val server=PhraseEndpoint(config.getString("localKey"),report={Live.status.value=it},gateway=gateway,routes=directRoutes(config)){error("Use proxy")}
            endpoint=server
            val relay=config.optString("pairing").takeIf{it.isNotBlank()}?.let{Pairing(it)}
            Live.voice.value=if(relay==null)"Local mode" else "Connecting to relay…"
            Live.status.value="Ready • 127.0.0.1:18788"
            scope.launch {
                try {server.serve()}catch(e:Exception){
                    if(isActive){Live.status.value="Cannot start on 18788 • stop the older bridge";store.enabled=false;stopSelf()}
                }
            }
            if(relay!=null)scope.launch{relay.run(gateway)}
        }catch(_:Exception){Live.status.value="Invalid configuration";store.enabled=false;stopSelf()}
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int)=START_STICKY
    override fun onDestroy(){scope.cancel();endpoint?.close();if(store.enabled)Live.status.value="Stopped";super.onDestroy()}
}
