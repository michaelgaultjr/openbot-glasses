package com.thegaultfamily.openbotglasses

import android.app.*
import android.content.Intent
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import com.macedonga.visor.kit.*
import com.macedonga.visor.kit.protocol.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

class BridgeService:Service() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val commands=Channel<Intent>(Channel.UNLIMITED)
    private val speech=Mutex()
    private val pollNow=Channel<Unit>(Channel.CONFLATED)
    private var hasDisplay:Boolean?=null
    private fun announce(text:String,kind:String,allowed:()->Boolean={true}) {
        scope.launch {
            speech.withLock {
                if(!allowed())return@withLock
                try {
                    val v=visor ?: error("Connect to Visor first.")
                    reportVoice("VDK audio","Speaking $kind…")
                    v.voice.speak(text.take(500))
                    reportVoice("VDK audio","$kind accepted")
                } catch(e:Exception) {
                    if(e is CancellationException && e !is TimeoutCancellationException)throw e
                    reportVoice("VDK audio",e.message ?: "Speech failed. Try Read aloud.")
                }
            }
        }
    }
    private fun readAnswer(task:Task,manual:Boolean=false) {
        val text=GlassesFormat.readback(task.name,responseContent(task))
        if(manual || store.speak) announce(text,"Response"){manual || store.speak}
    }
    private lateinit var store:Store
    private lateinit var api:Api
    private lateinit var tasks:MutableList<Task>
    private var visor:Visor?=null
    private var endpoint:PhraseEndpoint?=null
    private var endpointJob:Job?=null
    private var lastPhrase:String?=null
    private var lastPhraseAt=0L
    private fun routes()=Router.routes(store.aliases,store.primary,store.wake)
    private fun reportVoice(source:String,result:String) {
        val time=java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.US).format(java.util.Date())
        Live.voice.value="$time • $source • $result"
    }
    private fun updateEndpoint() {
        val enabled=store.primary.isNotBlank() && store.primary in store.aliases.values
        if(!enabled) {
            endpoint?.close();endpoint=null;endpointJob?.cancel();endpointJob=null
            return
        }
        if(endpointJob?.isActive==true)return
        val local=PhraseEndpoint(store.phraseKey,{store.wake},{reportVoice("Phrase server",it)}) { text -> withContext(Dispatchers.Main.immediate) {
            val agent=store.primary
            val clean=text.trim()
            val now=SystemClock.elapsedRealtime()
            when {
                !store.enabled || agent.isBlank() || agent !in store.aliases.values || visor==null ->
                    "Open OpenBot Glasses and check the primary agent connection."
                lastPhrase==agent+"|"+clean && now-lastPhraseAt<4000 -> "Already received."
                tasks.any{it.agent==agent && it.active} -> "${store.name(agent)} is still working. Please wait."
                else -> {
                    lastPhrase=agent+"|"+clean;lastPhraseAt=now
                    scope.launch { guarded { submit(agent,clean,acknowledge=false) } }
                    "On it."
                }
            }
        } }
        endpoint=local
        endpointJob=scope.launch {
            try { local.serve() }
            catch(e:Exception) {
                if(e is CancellationException)throw e
                if(endpoint===local)Live.status.value="Custom wake connection unavailable. Check phone port 18788."
            } finally { local.close() }
        }
    }
    private var connection:Job?=null
    private var configured:Triple<String,String,Map<String,String>>?=null
    private var inputs:Job?=null
    private val displayLock=Mutex()
    private val navigation=DisplayNavigation()
    private val activationGate=DisplayActivationGate()
    private val display=DisplaySession(scope){closeDisplay()}
    private var shown:String?=null
    private var page=0
    private var pageCount=1
    private var readerContent=""
    private var readerChunks=listOf("")
    private var reader=false
    private var responseOnScreen:String?=null
    private val pendingResponses=ArrayDeque<Task>()
    private var screen=0
    private val actions=mutableMapOf<String,suspend()->Unit>()
    private val prompts=mutableMapOf<String,JSONObject>()
    private val pendingChecks=mutableMapOf<String,Long>()
    private val inFlightVoice=mutableSetOf<String>()

    override fun onBind(intent:Intent?):IBinder?=null
    override fun onCreate() {
        super.onCreate(); store=Store(this); api=Api(store); tasks=store.tasks()
        tasks.filter{it.status=="sending" && it.delivery.isBlank()}.forEach{it.status="unconfirmed"}
        store.save(tasks)
        val manager=getSystemService(NotificationManager::class.java)
        // Clear pre-0.1.4 banners and retire their channel. Only the silent service notice remains.
        manager.cancelAll()
        manager.deleteNotificationChannel("results")
        manager.createNotificationChannel(NotificationChannel("connection_silent","Glasses connection",NotificationManager.IMPORTANCE_LOW).apply {
            setSound(null,null); enableVibration(false); setShowBadge(false)
        })
        startForeground(1,notification("Connecting to Visor"))
        reconnect()
        scope.launch { for (command in commands) guarded { handleCommand(command) } }
        scope.launch { while (isActive) { poll(); withTimeoutOrNull(if(tasks.any{it.active})500L else 1500L){pollNow.receive()} } }
    }
    private fun reconnect() {
        val desired=Triple(store.url,store.token,routes())
        updateEndpoint()
        // Opening the phone UI or refreshing unchanged agents must not interrupt a reply.
        if(connection?.isActive==true && configured==desired)return
        configured=desired
        val previous=connection
        connection=scope.launch {
            previous?.cancelAndJoin()
            closeDisplay()
            visor?.close(); visor=null; hasDisplay=null
            try {
                Live.status.value="Connecting to Visor…"
                val v=withTimeout(12000){Visor.connect(this@BridgeService)}
                if(!v.scopes().containsAll(VISOR_SCOPES)) {v.close();error("Open the app and allow Visor access, including glasses status and input.")}
                visor=v
                Live.status.value=if(store.aliases.isEmpty())"Connected • no agents selected" else "Connected • microphone off"
                startForeground(1,notification("Ready for agent-name requests"))
                supervisorScope {
                    launch { feed { v.glasses.status.collect { pair ->
                        hasDisplay=pair.display
                        if(hasDisplay==false) {
                            pendingResponses.clear()
                            if(display.visible)forgetDisplay()
                        }
                    } } }
                    if(desired.third.isNotEmpty()) launch { feed { v.voice.requests(desired.third.keys.toList()).collect { request -> scope.launch { guarded { handleVoice(request) } } } } }
                    launch { feed { v.display.layout.clicks.collect { event ->
                        activate(event.id,event.time)
                    } } }
                    launch { feed { v.display.cards.clicks.collect { event -> tasks.find{it.id==event.card}?.let{task -> scope.launch{displayAction{show(task)}}} } } }
                    launch { feed { v.display.layout.state.collect {
                        // The subscription starts with showing=false, even while show() is opening.
                        // Only an actual close/back/replacement invalidates this visit and its callbacks.
                        if(display.externallyClosed(it.showing,it.reason)) forgetDisplay()
                    } } }
                    awaitCancellation()
                }
            } catch(e:Exception) { if(e is CancellationException)throw e; Live.status.value=e.message ?: "Visor connection failed" }
        }
    }
    private suspend fun feed(block:suspend()->Unit) {
        while(currentCoroutineContext().isActive) {
            try { block() } catch(e:Exception) {
                if(e is CancellationException)throw e
                Live.status.value="Reconnecting Visor events • ${e.message}"
            }
            delay(2000)
        }
    }
    private fun forgetDisplay() {
        display.hide(); navigation.clear(); inputs?.cancel(); inputs=null
        shown=null; reader=false; responseOnScreen=null; actions.clear()
    }
    private suspend fun closeDisplay() {
        // Keep the input lease until layout.close has released the display lease. The last input
        // unsubscribe then ends the toolkit session immediately, instead of leaving its blank UI open.
        val heldInputs=inputs; inputs=null
        forgetDisplay()
        try {
            displayLock.withLock { visor?.let { v -> guarded { withTimeout(3000){v.display.layout.close()} } } }
        } finally {heldInputs?.cancelAndJoin()}
    }
    private fun activate(id:String,time:Long) {
        if(!display.visible || !display.hasAction(id) || !activationGate.accept(time))return
        display.take(id)?.let { action -> scope.launch { displayAction { action() } } }
    }
    private suspend fun handleInput(input:GlassesInput) {
        if(!display.visible)return
        display.touch()
        when(input.action) {
            InputAction.SELECT,InputAction.TAP -> {
                val id=displayLock.withLock{navigation.selected}
                if(id!=null)activate(id,input.time)
            }
            InputAction.BACK -> scope.launch{closeDisplay()}
            InputAction.NAV_LEFT,InputAction.NAV_RIGHT,InputAction.SWIPE_FORWARD,InputAction.SWIPE_BACKWARD -> {
                val direction=if(input.action==InputAction.NAV_RIGHT || input.action==InputAction.SWIPE_FORWARD)1 else -1
                moveFocus(direction)
            }
            InputAction.NAV_UP,InputAction.NAV_DOWN -> {
                if(reader) {
                    val next=readerPage(page,pageCount,input.action)
                    if(next!=page)tasks.find{it.id==shown}?.let{task -> page=next;displayAction{show(task)}}
                } else moveFocus(if(input.action==InputAction.NAV_DOWN)1 else -1)
            }
        }
    }
    private suspend fun moveFocus(direction:Int) {
        displayLock.withLock {
            if(!display.visible)return
            navigation.move(direction)?.let{visor?.display?.layout?.show(it)}
        }
    }
    private suspend fun render(layout:Layout, callbacks:Map<String,suspend()->Unit>, visit:Long) {
        displayLock.withLock {
            if(!display.visible || display.revision!=visit)return
            val v=visor ?: error("Connect to Visor first.")
            display.stage(callbacks)
            try {
                val started=SystemClock.elapsedRealtime()
                v.display.layout.show(navigation.install(layout))
                Log.i("OpenBotGlasses", "VDK layout acknowledged in ${SystemClock.elapsedRealtime()-started} ms")
                display.commit(visit)
                if(display.visible && inputs?.isActive!=true) inputs=scope.launch {
                    guarded { v.glasses.inputs.collect { handleInput(it) } }
                }
            } catch(e:Exception){display.rollback();throw e}
        }
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if (intent?.action=="stop") {store.enabled=false; stopSelf(); return START_NOT_STICKY}
        if (!store.enabled) {stopSelf(); return START_NOT_STICKY}
        intent?.let{commands.trySend(it)}
        return START_STICKY
    }
    private suspend fun guarded(block:suspend()->Unit) { try{block()}catch(e:Exception){if(e is CancellationException)throw e; Live.status.value=e.message ?: "Operation failed"} }
    private suspend fun displayAction(block:suspend()->Unit) {
        val visit=display.revision
        try { block() } catch(e:Exception) {
            if(e is CancellationException)throw e
            val message=e.message ?: "Could not complete this interaction."
            if(display.visible && display.revision==visit)problem(message) else Live.status.value=message
        }
    }
    private suspend fun problem(message:String) {
        Live.status.value=message
        if(visor==null)return
        val visit=display.open()
        reader=false
        actions.clear(); screen++; val id="$screen-dismiss"
        actions[id]={closeDisplay()}
        try { withTimeout(3000){render(Layout{padding=20;gap=12;text("OpenBot Glasses"){style=LayoutStyle.HEADING};text(message.take(800));responseActions(id)},actions.toMap(),visit)} }
        catch(e:Exception){if(e is CancellationException && e !is TimeoutCancellationException)throw e}
    }
    private fun notification(text:String):Notification = Notification.Builder(this,"connection_silent")
        .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("OpenBot Glasses").setContentText(text)
        .setOnlyAlertOnce(true).setLocalOnly(true).setCategory(Notification.CATEGORY_SERVICE)
        .setContentIntent(PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        .setOngoing(true).build()
    private suspend fun handleCommand(intent:Intent) {
        VoiceLaunch.request(intent)?.let{request ->
            withTimeout(12000){while(visor==null)delay(50)}
            handleVoice(request);return
        }
        when(intent.action) {
            "configure" -> reconnect()
            "send" -> {
                val agent=intent.getStringExtra("agent")!!
                intent.getStringExtra("parent")?.let{require(tasks.lastOrNull{it.agent==agent}?.id==it){"A newer request exists for this agent. Open its latest response."}}
                submit(agent,intent.getStringExtra("text")!!)
            }
            "testAudio" -> announce("Your glasses are ready for spoken answers.","Audio test")
            "read" -> tasks.find{it.id==intent.getStringExtra("id")}?.let{readAnswer(it,manual=true)}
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
        val routed=Router.voice(request.text,store.aliases,store.primary,store.wake,request.phrase)
        val listen=routed!=null && routed.second.isBlank()
        val message=when {
            routed==null -> "Start with an agent name configured in OpenBot Glasses."
            listen -> "What would you like me to do?"
            tasks.any{it.agent==routed.first && it.active} -> "${store.name(routed.first)} already has a request in progress. Wait for the answer, or review a pending question in OpenBot."
            routed.second.trim().length>GlassesFormat.maxRequestLength -> "That request is too long. Please shorten it."
            // Complete the original native interaction, not a separate unsolicited speech turn.
            else -> "On it."
        }
        // Return the native turn immediately, before HTTP dispatch. Visor owns actual mic/session closure.
        val replyStarted=SystemClock.elapsedRealtime()
        reportVoice("VDK",if(listen)"Wake word only • listening requested" else message)
        withTimeout(10000){v.voice.reply(request,message,listen=listen)}
        Log.i("OpenBotGlasses", "VDK voice reply accepted in ${SystemClock.elapsedRealtime()-replyStarted} ms; listen=$listen")
        store.rememberVoice(request.id)
        if(routed!=null && routed.second.isNotBlank() && routed.second.trim().length<=GlassesFormat.maxRequestLength && tasks.none{it.agent==routed.first && it.active}) submit(routed.first,routed.second,acknowledge=false)
        } finally {inFlightVoice.remove(request.id)}
    }
    private suspend fun submit(agent:String,text:String,acknowledge:Boolean=true) {
        val requestText=GlassesFormat.request(text)
        require(tasks.none{it.agent==agent && it.active}){"This agent already has a request in progress."}
        require(store.aliases.containsValue(agent)){"This agent is not enabled. Select it in the app first."}
        val task=Task(store.newId(),agent,store.name(agent),text.trim(),requestText=requestText); tasks.add(task); store.save(tasks)
        if(!acknowledge && store.speak) scope.launch {
            delay(3000)
            fun pending()=store.speak && task.active && task.status!="unconfirmed" && !hasAttention(task.id)
            if(pending()) {
                val update=GlassesFormat.progress(task.name,task.status)
                if(update!=null)announce(update,"Progress"){pending() && GlassesFormat.progress(task.name,task.status)==update}
            }
        }
        if(display.visible)closeDisplay()
        send(task,acknowledge)
    }
    private suspend fun send(task:Task,acknowledge:Boolean=true) {
        task.status="sending"; task.error=""; store.save(tasks)
        try {
            val receipt=JSONObject(api.call("/v1/agents/${Api.segment(task.agent)}/messages",JSONObject().put("text",task.requestText).put("clientMessageId",task.id)))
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
        val receipt=when {
            task.delivery.isNotBlank() -> "Sent to ${task.name}."
            task.status=="unconfirmed" -> "I couldn't confirm delivery. Check OpenBot Glasses on your phone."
            else -> "The request wasn't sent. Check OpenBot Glasses on your phone."
        }
        if(acknowledge || task.delivery.isBlank())announce(receipt,"Receipt")
        if(task.delivery.isNotBlank())pollNow.trySend(Unit)
    }
    private fun hasAttention(id:String)=listOf("prompts","approvals","browserTakeovers").any{(prompts[id]?.optJSONArray(it)?.length()?:0)>0}
    private suspend fun poll() {
        for(task in tasks.toList().filter{(it.active || !it.announced) && it.delivery.isNotBlank()}) {
            try {
                val d=JSONObject(api.call("/v1/agents/${Api.segment(task.agent)}/deliveries/${Api.segment(task.delivery)}"))
                task.status=d.getString("status"); task.answer=if(d.isNull("answer"))"" else d.optString("answer")
                task.error=if(d.isNull("error"))"" else d.optString("error")
                if(task.active && SystemClock.elapsedRealtime()>=(pendingChecks[task.id] ?: 0L)) {
                    pendingChecks[task.id]=SystemClock.elapsedRealtime()+3000
                    val p=api.pending(task.agent)
                    val before=prompts[task.id]?.toString()
                    prompts[task.id]=p
                    if(before!=p.toString()) {
                        if(shown==task.id) guarded{show(task)}
                        val hasAttention=listOf("prompts","approvals","browserTakeovers").any{(p.optJSONArray(it)?.length()?:0)>0}
                        if(hasAttention) attention(task)
                    }
                } else if(!task.active) { pendingChecks.remove(task.id); prompts.remove(task.id); if(!task.announced) finishTask(task) }
                store.save(tasks)
            } catch(e:Exception) {if(e is CancellationException)throw e; Live.status.value="Waiting for host • ${e.message}"}
        }
        guarded{presentResponse()}
    }
    private suspend fun presentResponse() {
        if(visor==null || hasDisplay==false)return
        // Give each result a chance to be read. Dismiss/timeout advances to the next result.
        if(display.visible && responseOnScreen==shown && responseOnScreen!=null && pendingResponses.firstOrNull()?.id!=shown)return
        val task=pendingResponses.removeFirstOrNull() ?: return
        try {
            page=0
            display.responseArrived()
            responseOnScreen=task.id
            show(task)
        } catch(e:Exception) {
            responseOnScreen=null
            forgetDisplay()
            throw e
        }
    }
    private suspend fun finishTask(task:Task) {
        // Wait for Visor on service restart. Speech never depends on opening the reader.
        if(visor==null)return
        task.announced=true; store.save(tasks)
        readAnswer(task)
        if(hasDisplay==false)return
        val answer=task.answer.ifBlank{task.error.ifBlank{"Request ${task.status}. No text answer returned."}}
        pendingResponses.removeAll{it.id==task.id}
        if(shown==task.id)pendingResponses.addFirst(task)else pendingResponses.addLast(task)
        // Open the actual reader first; cards are optional history, not the entry point.
        guarded{presentResponse()}
        val v=visor ?: return
        guarded{v.display.cards.set(task.id,task.name.take(40)) {
            text(task.name){style=LayoutStyle.HEADING}; text(answer.take(300))
            detail {text(task.name){style=LayoutStyle.HEADING}; text(answer.take(1800)); button("open","Open response")}
        }}
        // Bounded Briefing history, matching the phone history's retention policy.
        tasks.filter{!it.active}.dropLast(5).forEach{old -> guarded{v.display.cards.remove(old.id)}}
    }
    private suspend fun attention(task:Task) {
        if(store.speak)announce("${task.name.take(80)} needs your input. Check OpenBot.","Attention"){store.speak && hasAttention(task.id)}
        if(hasDisplay==false)return
        if(shown!=task.id && pendingResponses.none{it.id==task.id})pendingResponses.addLast(task)
        guarded{presentResponse()}
        val v=visor ?: return
        guarded{v.display.cards.set(task.id,task.name.take(40)) {
            text(task.name){style=LayoutStyle.HEADING};text("Waiting for your response")
            detail{text("Open to review this agent's pending question.");button("open","Review question")}
        }}
    }
    private fun responseContent(task:Task):String {
        val pending=prompts[task.id]
        val requests=pending?.optJSONArray("prompts")
        val request=if(requests!=null && requests.length()>0)requests.getJSONObject(0)else null
        val privateRequest=request?.optBoolean("requiresOpenBot")==true
        val questions=request?.optJSONArray("questions")
        val questionText=if(questions!=null && !privateRequest)(0 until questions.length()).joinToString("\n\n"){questions.getJSONObject(it).optString("question")}else ""
        val needsOpenBot=privateRequest || listOf("approvals","browserTakeovers").any{(pending?.optJSONArray(it)?.length()?:0)>0}
        val answer=task.answer.ifBlank{task.error}
        return listOf(answer,questionText,if(needsOpenBot)"Open OpenBot on your phone or computer to review the required approval or private request." else "")
            .filter{it.isNotBlank()}.joinToString("\n\n").ifBlank {
                if(task.active)"${task.status.replaceFirstChar{it.uppercase()}}… You can close this screen while the agent works." else "No text response returned."
            }
    }
    private suspend fun show(task:Task) {
        check(visor!=null){"Connect to Visor first."}
        check(hasDisplay!=false){"This pair has no display. Use Read aloud."}
        val visit=display.open()
        if(shown!=task.id) page=0
        shown=task.id; reader=true; actions.clear(); screen++
        val content=responseContent(task)
        if(content!=readerContent){readerChunks=MessagePages.split(content);readerContent=content}
        val chunks=readerChunks; pageCount=chunks.size; page=page.coerceIn(0,chunks.lastIndex)
        val generation=screen
        fun action(label:String, work:suspend()->Unit):Pair<String,String> {
            val id="$generation-${actions.size}"; actions[id]={if(display.visible && display.revision==visit && shown==task.id)work()}; return id to label
        }
        var answer:Pair<String,String>?=null
        val pending=prompts[task.id]
        val questionArray=pending?.optJSONArray("prompts")
        val request=questionArray?.let{if(it.length()>0)it.getJSONObject(0)else null}
        if(request!=null && store.aliases.containsValue(task.agent) && !request.optBoolean("requiresOpenBot")) answer=action("Answer question"){question(task,request,0,JSONObject())}
        val done=action("Dismiss"){closeDisplay()}
        render(responseLayout(task.name,
            if(chunks.size>1)"${page+1}/${chunks.size} • swipe up/down" else task.status,
            chunks[page],done.first,answer?.first),actions.toMap(),visit)
        Live.status.value="Connected • microphone off"
    }
    private suspend fun question(task:Task,request:JSONObject,index:Int,answers:JSONObject) {
        reader=false
        val visit=display.revision
        val fresh=api.pending(task.agent).getJSONArray("prompts")
        if(!display.visible || display.revision!=visit)return
        require((0 until fresh.length()).any{fresh.getJSONObject(it).getString("requestId")==request.getString("requestId")}){"This question expired. Reopen the response."}
        val questions=request.getJSONArray("questions"); val q=questions.getJSONObject(index)
        actions.clear(); screen++; val generation=screen
        var answered=false
        suspend fun answer(value:String) {
            if(answered || !display.visible || display.revision!=visit)return
            answered=true
            answers.put(q.getString("id"),JSONArray().put(value))
            if(index+1<questions.length()) question(task,request,index+1,answers)
            else {
                api.call("/v1/agents/${Api.segment(task.agent)}/prompts/${Api.segment(request.getString("requestId"))}/answer",JSONObject().put("answers",answers))
                prompts.remove(task.id); if(display.visible && display.revision==visit)show(task)
            }
        }
        val buttons=mutableListOf<Pair<String,String>>()
        val options=q.optJSONArray("options")
        if(options!=null) for(i in 0 until options.length().coerceAtMost(5)) {
            val label=options.getJSONObject(i).getString("label"); val id="$generation-choice-$i"
            actions[id]={if(display.visible && display.revision==visit){actions.clear();answer(label)}}; buttons+=id to label.take(70)
        }
        val done="$generation-done";actions[done]={closeDisplay()}
        render(Layout {
            padding=20; gap=10
            column {card=true;padding=16;gap=10
                text("${task.name} • question ${index+1}/${questions.length()}"){style=LayoutStyle.HEADING}
                text(q.getString("question").take(1400))
            }
            responseActions(done)
            buttons.forEach{(id,label)->button(id,label)}
            text("For a different or written answer, open this question in OpenBot."){style=LayoutStyle.META}
        },actions.toMap(),visit)
    }
    override fun onDestroy() {endpoint?.close();forgetDisplay();scope.cancel();visor?.close();Live.status.value="Stopped";super.onDestroy()}
}
