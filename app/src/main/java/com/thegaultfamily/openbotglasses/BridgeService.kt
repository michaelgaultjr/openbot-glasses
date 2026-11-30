package com.thegaultfamily.openbotglasses

import android.app.*
import android.content.Intent
import android.os.IBinder
import com.macedonga.visor.kit.*
import com.macedonga.visor.kit.protocol.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

class BridgeService:Service() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val commands=Channel<Intent>(Channel.UNLIMITED)
    private val speech=Mutex()
    private lateinit var store:Store
    private lateinit var api:Api
    private lateinit var tasks:MutableList<Task>
    private var visor:Visor?=null
    private var listening:Job?=null
    private var shown:String?=null
    private var page=0
    private var screen=0
    private val actions=mutableMapOf<String,suspend()->Unit>()
    private val prompts=mutableMapOf<String,JSONObject>()
    private val inFlightVoice=mutableSetOf<String>()
    private var noticeId=10

    override fun onBind(intent:Intent?):IBinder?=null
    override fun onCreate() {
        super.onCreate(); store=Store(this); api=Api(store); tasks=store.tasks()
        tasks.filter{it.status=="sending" && it.delivery.isBlank()}.forEach{it.status="unconfirmed"}
        store.save(tasks)
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("connection","Glasses connection",NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(NotificationChannel("results","Agent responses",NotificationManager.IMPORTANCE_DEFAULT))
        startForeground(1,notification("connection","OpenBot Glasses","Connecting to Visor"))
        scope.launch {
            try {
                val v=withTimeout(12000){Visor.connect(this@BridgeService)}; visor=v
                val required=setOf(Scope.VOICE,Scope.DISPLAY,Scope.MICROPHONE,Scope.NOTIFY)
                require(v.scopes().containsAll(required)){"Open setup and grant Visor voice, display, microphone and notifications access."}
                Live.status.value="Connected • microphone off"
                manager.notify(1,notification("connection","OpenBot Glasses","Ready for agent-name requests"))
                launch { guardedFeed { v.voice.requests(store.aliases.keys.toList()).collect { request -> launch { guarded { handleVoice(request) } } } } }
                launch { guardedFeed { v.display.layout.clicks.collect { event -> actions[event.id]?.let{ action -> launch{displayAction{action()}} } } } }
                launch { guardedFeed { v.display.cards.clicks.collect { event -> tasks.find{it.id==event.card}?.let{task -> launch{guarded{show(task)}}} } } }
                launch { guardedFeed { v.display.layout.state.collect { if (!it.showing) { listening?.cancel(); shown=null; actions.clear() } } } }
            } catch (e:Exception) { if (e is CancellationException) throw e; Live.status.value=e.message ?: "Visor connection failed" }
            // Phone requests and recovery still work if the glasses are unavailable.
            launch { for (command in commands) guarded { handleCommand(command) } }
            while (isActive) { poll(); delay(1500) }
        }
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if (intent?.action=="stop") {store.enabled=false; stopSelf(); return START_NOT_STICKY}
        if (!store.enabled) {stopSelf(); return START_NOT_STICKY}
        intent?.let{commands.trySend(it)}
        return START_STICKY
    }
    private suspend fun guarded(block:suspend()->Unit) { try{block()}catch(e:Exception){if(e is CancellationException)throw e; Live.status.value=e.message ?: "Operation failed"} }
    private suspend fun guardedFeed(block:suspend()->Unit) { guarded(block) }
    private suspend fun displayAction(block:suspend()->Unit) {
        try { block() } catch(e:Exception) {
            if(e is CancellationException)throw e
            problem(e.message ?: "Could not complete this interaction.")
        }
    }
    private suspend fun problem(message:String) {
        Live.status.value=message
        val v=visor ?: return
        actions.clear(); screen++; val id="$screen-dismiss"
        actions[id]={shown=null;actions.clear();v.display.layout.close()}
        try {withTimeout(3000){v.display.layout.show(Layout{padding=20;gap=12;text("OpenBot Glasses"){style=LayoutStyle.HEADING};text(message.take(800));button(id,"Done")})}}
        catch(e:Exception){if(e is CancellationException && e !is TimeoutCancellationException)throw e}
    }
    private fun notification(channel:String,title:String,text:String):Notification = Notification.Builder(this,channel)
        .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(title).setContentText(text)
        .setContentIntent(PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        .setOngoing(channel=="connection").build()
    private suspend fun handleCommand(intent:Intent) {
        VoiceLaunch.request(intent)?.let{handleVoice(it); return}
        when(intent.action) {
            "send" -> {
                val agent=intent.getStringExtra("agent")!!
                intent.getStringExtra("parent")?.let{require(tasks.lastOrNull{it.agent==agent}?.id==it){"A newer request exists for this agent. Open its latest response."}}
                submit(agent,intent.getStringExtra("text")!!)
            }
            "show" -> tasks.find{it.id==intent.getStringExtra("id")}?.let{show(it)}
            "retry" -> tasks.find{it.id==intent.getStringExtra("id") && it.status=="unconfirmed"}?.let {
                require(System.currentTimeMillis()-it.created < 23*60*60*1000L){"Retry key has expired. Check OpenBot before sending again."}; send(it)
            }
        }
    }
    private suspend fun handleVoice(request:VoiceRequest) {
        val v=visor ?: return
        if(store.hasVoice(request.id) || !inFlightVoice.add(request.id))return
        try {
        val routed=Router.choose(request.text,store.aliases)
        val message=when {
            routed==null -> "Start with an agent name configured in OpenBot Glasses."
            routed.second.isBlank() -> "Say the agent name followed by your request."
            tasks.any{it.agent==routed.first && it.active} -> "${store.name(routed.first)} already has a request in progress. Use its Reply button, or wait for the answer."
            else -> "Sending to ${store.name(routed.first)}. I'll let you know when there is a response."
        }
        listening?.cancelAndJoin()
        // Authenticate the voice invocation with Visor before any host action. This also ends listening.
        speech.withLock { withTimeout(10000){v.voice.reply(request,message,listen=false)} }
        store.rememberVoice(request.id)
        if(routed!=null && routed.second.isNotBlank() && tasks.none{it.agent==routed.first && it.active}) submit(routed.first,routed.second)
        } finally {inFlightVoice.remove(request.id)}
    }
    private suspend fun submit(agent:String,text:String) {
        require(text.isNotBlank() && text.length<=4000){"Request must be 1–4000 characters."}
        require(tasks.none{it.agent==agent && it.active}){"This agent already has a request in progress."}
        val task=Task(store.newId(),agent,store.name(agent),text.trim()); tasks.add(task); store.save(tasks)
        send(task)
        if(visor!=null) guarded{show(task)}
    }
    private suspend fun send(task:Task) {
        task.status="sending"; task.error=""; store.save(tasks)
        try {
            val receipt=JSONObject(api.call("/v1/agents/${Api.segment(task.agent)}/messages",JSONObject().put("text",task.text).put("clientMessageId",task.id)))
            val deliveries=receipt.getJSONArray("deliveries")
            val delivery=(0 until deliveries.length()).map{deliveries.getJSONObject(it)}.first{it.getString("recipientAgentId")==task.agent}
            task.delivery=delivery.getString("id"); task.status=delivery.getString("status")
        } catch(e:Exception) {
            if(e is CancellationException)throw e
            // Network failures may occur after acceptance. Preserve the retry key; never invent another.
            task.status=if(e is ApiError && e.status in listOf(400,401,403,404,409,413,415,429))"failed" else "unconfirmed"
            task.error=e.message ?: "Delivery could not be confirmed. Retry from the phone with the same key."
        }
        store.save(tasks)
    }
    private suspend fun poll() {
        for(task in tasks.toList().filter{(it.active || !it.announced) && it.delivery.isNotBlank()}) {
            try {
                val d=JSONObject(api.call("/v1/agents/${Api.segment(task.agent)}/deliveries/${Api.segment(task.delivery)}"))
                task.status=d.getString("status"); task.answer=if(d.isNull("answer"))"" else d.optString("answer")
                task.error=if(d.isNull("error"))"" else d.optString("error")
                if(task.active) {
                    val p=api.pending(task.agent)
                    val before=prompts[task.id]?.toString()
                    prompts[task.id]=p
                    if(before!=p.toString()) {
                        if(shown==task.id && listening?.isActive!=true) guarded{show(task)}
                        val hasAttention=listOf("prompts","approvals","browserTakeovers").any{(p.optJSONArray(it)?.length()?:0)>0}
                        if(hasAttention) attention(task)
                    }
                } else { prompts.remove(task.id); if(!task.announced) finishTask(task) }
                store.save(tasks)
            } catch(e:Exception) {if(e is CancellationException)throw e; Live.status.value="Waiting for host • ${e.message}"}
        }
    }
    private suspend fun finishTask(task:Task) {
        task.announced=true; store.save(tasks)
        val answer=task.answer.ifBlank{task.error.ifBlank{"Request ${task.status}. No text answer returned."}}
        runCatching{getSystemService(NotificationManager::class.java).notify(noticeId++,notification("results",task.name,answer.take(200)))}
        val v=visor ?: return
        guarded{v.notify.post(task.id,task.name,answer.take(200))}
        guarded{v.display.cards.set(task.id,task.name.take(40)) {
            text(task.name){style=LayoutStyle.HEADING}; text(answer.take(300))
            detail {text(task.name){style=LayoutStyle.HEADING}; text(answer.take(1800)); button("open","Open response")}
        }}
        // Bounded Briefing history, matching the phone history's retention policy.
        tasks.filter{!it.active}.dropLast(5).forEach{old -> guarded{v.display.cards.remove(old.id)}}
        if(shown==task.id && listening?.isActive!=true) guarded{show(task)}
        if(store.speak && listening?.isActive!=true) scope.launch {guarded{speech.withLock {
            v.voice.speak((if(answer.length<=380)"${task.name}: $answer" else "${task.name} has a response. Open the card to read it.").take(500))
        }}}
    }
    private suspend fun attention(task:Task) {
        runCatching{getSystemService(NotificationManager::class.java).notify(noticeId++,notification("results",task.name,"A question or approval needs your attention."))}
        val v=visor ?: return
        guarded{v.notify.post(task.id,task.name,"A question or approval needs your attention.")}
        guarded{v.display.cards.set(task.id,task.name.take(40)) {
            text(task.name){style=LayoutStyle.HEADING};text("Waiting for your response")
            detail{text("Open to review this agent's pending question.");button("open","Review question")}
        }}
    }
    private suspend fun show(task:Task) {
        val v=visor ?: error("Connect to Visor first.")
        if(shown!=task.id) page=0
        shown=task.id; actions.clear(); screen++
        val content=task.answer.ifBlank{task.error.ifBlank{if(task.active)"${task.status.replaceFirstChar{it.uppercase()}}… You can close this screen while the agent works." else "No text response returned."}}
        val chunks=content.chunked(650).ifEmpty{listOf("")}; page=page.coerceIn(0,chunks.lastIndex)
        val generation=screen
        fun action(label:String, work:suspend()->Unit):Pair<String,String> {
            val id="$generation-${actions.size}"; actions[id]={if(shown==task.id && screen==generation)work()}; return id to label
        }
        val buttons=mutableListOf<Pair<String,String>>()
        if(page>0)buttons+=action("Previous"){page--;show(task)}
        if(page<chunks.lastIndex)buttons+=action("Next"){page++;show(task)}
        if(!task.active && tasks.lastOrNull{it.agent==task.agent}?.id==task.id && tasks.none{it.agent==task.agent && it.active}) buttons+=action("Reply"){listen(task,null,null)}
        val pending=prompts[task.id]
        val questionArray=pending?.optJSONArray("prompts")
        val request=questionArray?.let{if(it.length()>0)it.getJSONObject(0)else null}
        if(request!=null && !request.optBoolean("requiresOpenBot")) buttons+=action("Answer question"){question(task,request,0,JSONObject())}
        buttons+=action("Done"){listening?.cancelAndJoin(); shown=null; actions.clear(); v.display.layout.close()}
        v.display.layout.show(Layout {
            padding=20; gap=10
            text(task.name){style=LayoutStyle.HEADING}
            text("${task.status} • ${page+1}/${chunks.size}"){style=LayoutStyle.META}
            text(chunks[page])
            if(request!=null)text("${task.name} has a pending question.")
            if((pending?.optJSONArray("approvals")?.length()?:0)>0 || (pending?.optJSONArray("browserTakeovers")?.length()?:0)>0 || request?.optBoolean("requiresOpenBot")==true)
                text("Open OpenBot on your phone or computer to review the required approval or private request.")
            buttons.forEach{(id,label)->button(id,label)}
        })
        Live.status.value="Connected • microphone off"
    }
    private suspend fun question(task:Task,request:JSONObject,index:Int,answers:JSONObject) {
        val fresh=api.pending(task.agent).getJSONArray("prompts")
        require((0 until fresh.length()).any{fresh.getJSONObject(it).getString("requestId")==request.getString("requestId")}){"This question expired. Reopen the response."}
        val questions=request.getJSONArray("questions"); val q=questions.getJSONObject(index)
        actions.clear(); screen++; val generation=screen
        suspend fun answer(value:String) {
            answers.put(q.getString("id"),JSONArray().put(value))
            if(index+1<questions.length()) question(task,request,index+1,answers)
            else {
                api.call("/v1/agents/${Api.segment(task.agent)}/prompts/${Api.segment(request.getString("requestId"))}/answer",JSONObject().put("answers",answers))
                prompts.remove(task.id); show(task)
            }
        }
        val buttons=mutableListOf<Pair<String,String>>()
        val options=q.optJSONArray("options")
        if(options!=null) for(i in 0 until options.length().coerceAtMost(5)) {
            val label=options.getJSONObject(i).getString("label"); val id="$generation-choice-$i"
            actions[id]={if(screen==generation){actions.clear();answer(label)}}; buttons+=id to label.take(70)
        }
        val reply="$generation-reply"; actions[reply]={if(screen==generation)listen(task,q){answer(it)}}; buttons+=reply to "Speak answer"
        val done="$generation-done";actions[done]={show(task)};buttons+=done to "Back"
        visor!!.display.layout.show(Layout {
            padding=20; gap=10; text("${task.name} • question ${index+1}/${questions.length()}"){style=LayoutStyle.HEADING}
            text(q.getString("question").take(1400)); buttons.forEach{(id,label)->button(id,label)}
        })
    }
    private suspend fun listen(task:Task,question:JSONObject?,onAnswer:(suspend(String)->Unit)? = null) {
        if(onAnswer==null)require(tasks.lastOrNull{it.agent==task.agent}?.id==task.id){"A newer request exists. Open its latest response."}
        listening?.cancelAndJoin()
        listening=scope.launch {
            speech.withLock {
                try {
                    val v=visor ?: return@withLock
                    actions.clear(); screen++; val generation=screen
                    actions["$generation-cancel"]={listening?.cancelAndJoin(); show(task)}
                    v.display.layout.show(Layout{padding=20;gap=12;text(task.name){style=LayoutStyle.HEADING}
                        text(question?.optString("question")?.take(500) ?: "Speak your follow-up.");text("Listening • up to 12 seconds");button("$generation-cancel","Cancel")})
                    Live.status.value="Listening to your reply"
                    val heard=withTimeoutOrNull(12000){v.voice.transcripts(TranscriptRequest{partials=false}).first{!it.partial && it.text.isNotBlank()}}
                    // first() cancels the subscription before a network request or another TTS utterance.
                    Live.status.value="Connected • microphone off"
                    if(heard==null) show(task)
                    else scope.launch {displayAction {
                        // Network work outlives capture, so a new voice command can stop capture immediately.
                        if(onAnswer!=null) onAnswer(heard.text)
                        else {
                            require(tasks.lastOrNull{it.agent==task.agent}?.id==task.id){"A newer request exists. Open its latest response."}
                            submit(task.agent,heard.text)
                        }
                    }}
                } catch(e:Exception) {if(e is CancellationException)throw e; problem(e.message ?: "Reply failed")}
                finally {if(Live.status.value=="Listening to your reply")Live.status.value="Connected • microphone off"}
            }
        }
    }
    override fun onDestroy() {listening?.cancel(); scope.cancel(); visor?.close(); Live.status.value="Stopped"; super.onDestroy()}
}
