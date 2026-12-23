package com.thegaultfamily.openbotglasses

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.IBinder
import com.macedonga.visor.kit.Visor
import com.macedonga.visor.kit.protocol.Link
import com.macedonga.visor.kit.protocol.Scope
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

internal val listenerScopes=setOf(Scope.STATE,Scope.VOICE)
internal val turnTiming=MutableStateFlow("")
internal fun Context.inboxPrefs()=getSharedPreferences("receipts",Context.MODE_PRIVATE)
internal fun Context.inbox()=Inbox(JSONObject(inboxPrefs().getString("snapshot","{}")!!))
internal fun agentNames(store:Store)=store.agents.objects().associate{it.getString("id") to it.getString("name")}

class ListenerService:Service(){
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val audio=Mutex()
    private val wake=Channel<Unit>(Channel.CONFLATED)
    private var turns:Job?=null
    private lateinit var store:Store
    private lateinit var box:Inbox
    private var visor:Visor?=null
    private var ready=false
    private var last=""
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onCreate(){
        super.onCreate()
        val channel="monitor"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel,"Task listener",NotificationManager.IMPORTANCE_LOW).apply{setSound(null,null);setShowBadge(false)})
        startForeground(1,Notification.Builder(this,channel).setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("OpenBot Listener").setContentText("Monitoring agent tasks").setLocalOnly(true)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(PendingIntent.getActivity(this,0,
                Intent(this,ListenerActivity::class.java),PendingIntent.FLAG_IMMUTABLE)).build())
        store=Store(this)
        if(!store.enabled){stopSelf();return}
        box=inbox()
        scope.launch { connectGlasses() }
        scope.launch { monitor() }
        scope.launch {
            while(isActive){
                if(!store.speak || box.items.any{it.getString("agent") in store.disabledAgents && it.optBoolean("queued")}){
                    var changed=false
                    box.items.filter{it.optBoolean("queued") && (!store.speak || it.getString("agent") in store.disabledAgents)}
                        .forEach{it.put("queued",false);changed=true}
                    if(changed)save()
                }
                val next=box.items.lastOrNull{it.optBoolean("queued")}
                if(ready && next!=null && store.speak)play(next,true)
                delay(700)
            }
        }
    }
    private fun save(){
        val state=box.encode()
        if(last==state)return
        check(inboxPrefs().edit().putString("snapshot",state).commit())
        last=state
        Live.changed()
    }
    private suspend fun connectGlasses(){
        while(currentCoroutineContext().isActive){
            try {
                val v=withTimeoutOrNull(10000){Visor.connect(this@ListenerService)}?:error("No Visor")
                visor=v
                if(inboxPrefs().getBoolean("fast",false) && Scope.CONVERSATIONS in v.scopes()){
                    turns=scope.launch{
                        try {
                            turnTiming.value="Fast checks on"
                            v.assistant.turns.collect { turn ->
                                // Treat the event as a wake signal. Do not persist or forward its content.
                                val ms=System.currentTimeMillis()-turn.time
                                turnTiming.value="Last Visor turn • ${ms.coerceAtLeast(0)} ms to answer event"
                                wake.trySend(Unit)
                            }
                        }catch(e:CancellationException){throw e}
                        catch(_:Exception){turnTiming.value="Fast checks unavailable • polling"}
                    }
                }
                v.glasses.status.collect {
                    val connected=it.link==Link.CONNECTED && it.worn!=false && it.folded!=true
                    if(connected!=ready || !connected)Live.voice.value=if(connected)"Glasses ready" else "Waiting for glasses"
                    ready=connected
                }
            } catch(e:CancellationException){throw e}
            catch(_:Exception){Live.voice.value="Waiting for Visor • check voice and status access"}
            finally {turns?.cancel();ready=false;visor?.close();visor=null}
            delay(5000)
        }
    }
    private suspend fun play(item:JSONObject?,automatic:Boolean)=audio.withLock {
        if(!ready || visor==null){Live.voice.value="Connect and wear your glasses first";return@withLock}
        if(automatic && (!store.speak || item==null || !item.optBoolean("queued") || item.getString("agent") in store.disabledAgents))return@withLock
        val words=item?.let{box.speech(it,automatic)}?:"OpenBot audio is ready."
        if(item!=null){item.put("queued",false);save()}
        try{
            val started=android.os.SystemClock.elapsedRealtime()
            visor!!.voice.speak(words)
            Live.voice.value="Visor audio call • ${android.os.SystemClock.elapsedRealtime()-started} ms"
        }catch(e:Exception){
            if(e is CancellationException && e !is TimeoutCancellationException)throw e
            Live.voice.value="Audio failed • retry with Read aloud"
        }
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(!store.enabled){stopSelf();return START_NOT_STICKY}
        when(intent?.action){
            "test" -> scope.launch{play(null,false)}
            "read" -> box.items.find{it.getString("id")==intent.getStringExtra("id")}?.let{scope.launch{play(it,false)}}
        }
        return START_STICKY
    }
    private suspend fun monitor(){
        var backoff=3000L
        while(currentCoroutineContext().isActive){
            try{
                Live.status.value="Connecting to OpenBot…"
                val client=TaskClient(store.url,store.token)
                store.agents=client.connect()
                val names=agentNames(store)
                Live.changed()
                while(currentCoroutineContext().isActive){
                    val rows=mutableListOf<JSONObject>()
                    do {
                        val page=client.recent(rows.size).objects()
                        rows.addAll(page)
                    }while(page.size==50 && !box.cursor.isNullOrEmpty() && page.none{it.getString("receipt")==box.cursor} && rows.size<1000)
                    box.discover(rows,names,store.disabledAgents)
                    save()
                    val pending=box.items.filter{it.optBoolean("pending")}
                    Live.status.value=if(pending.isEmpty())"Listening for new tasks" else "Following ${pending.size} task(s)"
                    for(item in pending){
                        val receipt=item.getString("id")
                        val wait=pending.size==1 && item.getString("state") in setOf("running","queued","starting")
                        val result=try{client.result(receipt,wait)}catch(e:ListenerProblem){
                            if(e.message?.startsWith("OpenBot refused")!=true)throw e
                            item.put("pending",false).put("queued",false).put("state","unavailable")
                            save();continue
                        }
                        box.update(item,result,store.speak && item.getString("agent") !in store.disabledAgents)
                        save()
                    }
                    backoff=3000L
                    val interval=when {
                        pending.isEmpty() -> if(turns?.isActive==true)15000L else 3000L
                        pending.size==1 && pending.first().getString("state") in setOf("running","queued","starting") -> 300L
                        else -> 1800L
                    }
                    withTimeoutOrNull(interval){wake.receive()}
                }
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                Live.status.value=(if(e is ListenerProblem)e.message else "OpenBot unreachable or incompatible")+" • retrying"
                delay(backoff);backoff=(backoff*2).coerceAtMost(60000L)
            }
        }
    }
    override fun onDestroy(){scope.cancel();turnTiming.value="";Live.status.value="Paused";Live.voice.value="";super.onDestroy()}
}
