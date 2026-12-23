package com.thegaultfamily.openbotglasses

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.macedonga.visor.kit.RequestScopes
import com.macedonga.visor.kit.Visor
import com.macedonga.visor.kit.protocol.Scope
import kotlinx.coroutines.*
import org.json.JSONObject

class MainActivity:ComponentActivity() {
    private lateinit var store:Store
    private lateinit var status:TextView
    private lateinit var url:EditText
    private lateinit var token:EditText
    private lateinit var aliasBox:LinearLayout
    private lateinit var taskBox:LinearLayout
    private lateinit var primaryBox:LinearLayout
    private lateinit var wakeField:EditText
    private lateinit var agentSpinner:Spinner
    private val aliases=mutableMapOf<String,EditText>()
    private val checks=mutableMapOf<String,CheckBox>()
    private var selectionSave:Job?=null
    private var hostSave:Job?=null
    private var refreshJob:Job?=null
    private var spinnerIds=emptyList<String>()
    private lateinit var agentHint:TextView
    private lateinit var connectionToggle:Switch
    private var changingToggle=false
    private var applyingPermission=false
    private var rendering=false
    private val mint=Color.rgb(125,226,195)
    private val ink=Color.rgb(16,24,32)
    private val dim=Color.rgb(162,177,191)
    private val required=VISOR_SCOPES
    private val permissions=registerForActivityResult(RequestScopes()){held ->
        applyingPermission=false
        if(held.containsAll(required)) startBridge() else {
            store.enabled=false;updateToggle(false)
            message("Visor access is needed. Turn the glasses connection on to allow it.")
        }
    }
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState); store=Store(this)
        window.decorView.setOnApplyWindowInsetsListener{view,insets ->
            val bars=insets.getInsets(android.view.WindowInsets.Type.systemBars());view.setPadding(bars.left,bars.top,bars.right,bars.bottom);insets
        }
        val scroll=ScrollView(this).apply{setBackgroundColor(ink);isFillViewport=true}
        val root=column().apply{setPadding(dp(22),dp(22),dp(22),dp(30))};scroll.addView(root);setContentView(scroll)
        root.addView(label("OPENBOT / GLASSES",12,mint))
        root.addView(label("Your agents.\nOne request away.",30,Color.WHITE,true))
        root.addView(label("Name an agent. Send a task. Read answers on your Display.",15,dim))
        status=label(Live.status.value,14,mint);root.addView(status)
        val lastVoice=label(Live.voice.value,13,dim);root.addView(lastVoice)
        lifecycleScope.launch {Live.voice.collect{lastVoice.text=it}}
        val setup=card(root,"OpenBot host")
        setup.addView(label("Run the included host service on the computer running OpenBot. Enter its address and pairing token below.",14,dim))
        url=input("Host URL",store.url);setup.addView(url)
        token=input("Bridge token",store.token,true);setup.addView(token)
        setup.addView(label("Connection details save automatically. Agents refresh when the address or token changes.",13,dim))
        setup.addView(button("Refresh agents"){refreshAgents()})
        val agentCard=card(root,"Agents on your glasses")
        agentHint=label("Check an agent to make it available by voice. Changes save and reconnect automatically.",14,dim)
        agentCard.addView(agentHint)
        aliasBox=column();agentCard.addView(aliasBox)
        val primaryCard=card(root,"Primary assistant")
        primaryCard.addView(label("Choose who answers your custom wake phrase. Checked agents above still work by name with Hey Meta.",14,dim))
        primaryBox=column();primaryCard.addView(primaryBox)
        wakeField=input("Wake phrase",store.wake);primaryCard.addView(wakeField)
        wakeField.afterChange {
            val value=wakeField.text.toString().trim()
            if(value.length !in 4..40 || !value.all{it.isLetterOrDigit() || it==' '}) {
                wakeField.error="Use 4–40 letters, numbers or spaces";return@afterChange
            }
            try { Router.routes(store.aliases,store.primary,value) }
            catch(e:IllegalArgumentException){wakeField.error=e.message;return@afterChange}
            wakeField.error=null;store.wake=value;selectionChanged()
        }
        primaryCard.addView(label("In Visor → Meta AI, record the same custom wake phrase using a US English voice. Use the phone address below for the phrase server, paste its key, allow access and select openbot-primary. Keep the glasses connection on.",14,dim))
        primaryCard.addView(label(PhraseEndpoint.URL,15,mint).apply{setTextIsSelectable(true)})
        primaryCard.addView(button("Copy phrase server address"){copySetting("Phrase address",PhraseEndpoint.URL)})
        primaryCard.addView(button("Copy private phrase key"){copySetting("Phrase key",store.phraseKey,true)})
        val visorCard=card(root,"Glasses")
        connectionToggle=Switch(this).apply {
            text="Glasses connection";setTextColor(Color.WHITE);isChecked=store.enabled
            setOnCheckedChangeListener { _,checked -> if(!changingToggle) {
                if(checked)work{saveConnection();saveAliases();ensureConnection()}
                else {store.enabled=false;stopService(Intent(this@MainActivity,BridgeService::class.java));Live.status.value="Connection paused"}
            } }
        }
        visorCard.addView(connectionToggle)
        visorCard.addView(label("Say “Hey Meta, Home Machine please turn on the car.” Visor uses glasses status to detect a display. Spoken summaries work on either pair. Swipe up/down through long answers; say “Hey Meta” and the agent name again to follow up. Dismiss closes the Display. The view closes after 20 seconds without input.",14,dim))
        visorCard.addView(Switch(this).apply {
            text="Speak progress and response summaries";setTextColor(Color.WHITE);isChecked=store.speak
            setOnCheckedChangeListener{_,value->store.speak=value}
        })
        visorCard.addView(button("Test glasses audio"){audioCommand("testAudio")})
        val quick=card(root,"Try a request")
        agentSpinner=Spinner(this);quick.addView(agentSpinner)
        val request=input("What should the agent do?","");quick.addView(request)
        quick.addView(button("Send request"){work {
            saveAliases();require(spinnerIds.isNotEmpty()){ "Select an agent first." };require(request.text.isNotBlank()){"Enter a request."}
            saveConnection(); if(!store.enabled)startBridge()
            command("send").putExtra("agent",spinnerIds[agentSpinner.selectedItemPosition]).putExtra("text",request.text.toString()).also{startForegroundService(it)}
            request.setText("")
        }})
        val history=card(root,"Requests & responses")
        history.addView(label("Requests use each agent’s main conversation. Follow-ups stay with that agent. Approvals and private questions must be reviewed in OpenBot.",13,dim))
        taskBox=column();history.addView(taskBox)
        val installedVersion=packageManager.getPackageInfo(packageName,0).versionName.orEmpty()
        root.addView(label("OpenBot Glasses $installedVersion • Visor VDK 0.1.3",12,dim))
        renderAgents();renderTasks()
        fun hostChanged(){
            hostSave?.cancel()
            hostSave=lifecycleScope.launch {
                delay(1000)
                try { saveConnection();refreshAgents() }
                catch(e:Exception){if(e is CancellationException)throw e;status.text=e.message}
            }
        }
        url.afterChange{hostChanged()};token.afterChange{hostChanged()}
        if(store.enabled)work{ensureConnection();refreshAgents()}
        lifecycleScope.launch {Live.status.collect{status.text=it}}
        lifecycleScope.launch {Live.revision.collect{renderTasks()}}
    }
    private fun copySetting(title:String,value:String,secret:Boolean=false) {
        val clip=android.content.ClipData.newPlainText(title,value)
        if(secret)clip.description.extras=android.os.PersistableBundle().apply{putBoolean("android.content.extra.IS_SENSITIVE",true)}
        getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(clip)
        Toast.makeText(this,"$title copied",Toast.LENGTH_SHORT).show()
    }
    private fun renderPrimary() {
        primaryBox.removeAllViews()
        val choices=RadioGroup(this)
        val ids=mutableMapOf<Int,String>()
        fun choice(agent:String,name:String) {
            val radio=RadioButton(this).apply{id=View.generateViewId();text=name;setTextColor(Color.WHITE)}
            ids[radio.id]=agent;choices.addView(radio)
            if(agent==store.primary)choices.check(radio.id)
        }
        choice("","Off • named agents only")
        val agents=store.agents
        for(i in 0 until agents.length()) {
            val a=agents.getJSONObject(i);val agent=a.getString("id")
            if(agent in store.aliases.values)choice(agent,a.getString("name"))
        }
        choices.setOnCheckedChangeListener { _,id ->
            val selected=ids[id] ?: return@setOnCheckedChangeListener
            try { Router.routes(store.aliases,selected,store.wake) }
            catch(e:IllegalArgumentException){message(e.message ?: "Voice name conflict");renderPrimary();return@setOnCheckedChangeListener}
            store.primary=selected
            if(store.enabled)startBridge()
        }
        primaryBox.addView(choices)
    }
    private fun saveConnection(){Api.validateUrl(url.text.toString().trim());require(token.text.toString().trim().length>=32){"Enter the token generated by the host installer."};store.url=url.text.toString();store.token=token.text.toString()}
    private fun saveAliases(){
        val names=aliases.mapValues{it.value.text.toString()}
        val disabled=store.disabledAgents.toMutableSet()
        checks.forEach{(id,check)->if(check.isChecked)disabled.remove(id)else disabled.add(id)}
        val active=AgentChoices.aliases(names,disabled)
        if(store.primary !in active.values)store.primary=""
        Router.routes(active,store.primary,store.wake)
        store.voiceNames=store.voiceNames+names
        store.disabledAgents=disabled
        store.aliases=active
        renderSpinner();renderPrimary()
    }
    private fun selectionChanged() {
        if(rendering)return
        // Persist valid changes now; only the connection update is debounced.
        selectionSave?.cancel()
        try {saveAliases();agentHint.text="Saved • updating connection…"}
        catch(e:Exception){agentHint.text=e.message;return}
        selectionSave=lifecycleScope.launch {
            delay(800)
            try {
                if(store.enabled)ensureConnection()
                agentHint.text="${checks.values.count{it.isChecked}} agents available • changes saved"
            } catch(e:Exception){if(e is CancellationException)throw e;agentHint.text=e.message}
        }
    }
    private fun refreshAgents() {
        refreshJob?.cancel()
        refreshJob=lifecycleScope.launch {
            try {
                saveConnection()
                status.text="Finding agents…"
                val firstSetup=store.agents.length()==0
                val agents=Api(store).agents()
                store.agents=agents
                renderAgents();saveAliases()
                agentHint.text="${agents.length()} agents found. Check the ones you want on your glasses."
                if(store.enabled || (firstSetup && agents.length()>0)) {
                    ensureConnection()
                    // Reusing an unchanged connection emits no new StateFlow value. Clear our local loading label.
                    status.text=if(applyingPermission)"Allow Visor access to connect" else Live.status.value
                } else status.text="Agents refreshed • connection paused"
            } catch(e:Exception){if(e is CancellationException)throw e;message(e.message ?: "Could not refresh agents")}
        }
    }
    private suspend fun ensureConnection() {
        require(Visor.isInstalled(this)){"Install or update Visor before connecting."}
        if(applyingPermission)return
        val v=withTimeout(12000){Visor.connect(this@MainActivity)}
        val granted=try{v.scopes().containsAll(required)}finally{v.close()}
        if(granted)startBridge()
        else {
            applyingPermission=true
            permissions.launch(required)
        }
    }
    private fun updateToggle(value:Boolean) {changingToggle=true;connectionToggle.isChecked=value;changingToggle=false}
    private fun startBridge(){
        store.enabled=true;updateToggle(true)
        startForegroundService(command("configure"))
    }
    private fun command(action:String)=Intent(this,BridgeService::class.java).setAction(action)
    private fun renderAgents(){
        rendering=true
        aliasBox.removeAllViews();aliases.clear();checks.clear();val a=store.agents
        if(a.length()==0)aliasBox.addView(label("No agents found. Enable Local scripts in each OpenBot agent’s Permissions, then refresh.",14,dim))
        for(i in 0 until a.length()){
            val agent=a.getJSONObject(i);val id=agent.getString("id");val name=agent.getString("name")
            val saved=store.voiceNames[id] ?: store.aliases.filterValues{it==id}.keys.joinToString(", ").ifBlank{name}
            val field=input("Voice names, separated by commas",saved)
            val check=CheckBox(this).apply {text=name;setTextColor(Color.WHITE);textSize=17f;isChecked=id !in store.disabledAgents}
            field.visibility=if(check.isChecked)View.VISIBLE else View.GONE
            checks[id]=check;aliases[id]=field;aliasBox.addView(check);aliasBox.addView(field)
            check.setOnCheckedChangeListener { _,value -> field.visibility=if(value)View.VISIBLE else View.GONE;selectionChanged() }
            field.afterChange{selectionChanged()}
        }
        rendering=false;renderSpinner();renderPrimary()
    }
    private fun renderSpinner(){
        if(!::agentSpinner.isInitialized)return
        val selected=spinnerIds.getOrNull(agentSpinner.selectedItemPosition)
        val a=store.agents
        val agents=(0 until a.length()).map{a.getJSONObject(it)}.filter{checks[it.getString("id")]?.isChecked==true}
        spinnerIds=agents.map{it.getString("id")}
        agentSpinner.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,agents.map{it.getString("name")})
        spinnerIds.indexOf(selected).takeIf{it>=0}?.let{agentSpinner.setSelection(it)}
    }
    private fun EditText.afterChange(action:()->Unit){addTextChangedListener(object:TextWatcher {
        override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
        override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){}
        override fun afterTextChanged(s:Editable?){action()}
    })}
    private fun audioCommand(action:String,id:String?=null) {
        if(!store.enabled){message("Turn on Glasses connection first.");return}
        startForegroundService(command(action).putExtra("id",id))
    }
    private fun renderTasks(){
        if(!::taskBox.isInitialized)return
        taskBox.removeAllViews();val tasks=store.tasks().asReversed()
        if(tasks.isEmpty())taskBox.addView(label("Your requests will appear here.",14,dim))
        tasks.take(40).forEach{task ->
            taskBox.addView(label("${task.name} · ${task.status}",16,mint,true))
            taskBox.addView(label(task.text,14,dim))
            if(task.answer.isNotBlank())taskBox.addView(label(task.answer,15,Color.WHITE))
            if(task.error.isNotBlank())taskBox.addView(label(task.error,14,Color.rgb(255,185,135)))
            if(!task.active)taskBox.addView(button("Read aloud"){audioCommand("read",task.id)})
            taskBox.addView(button("Open on Display"){startForegroundService(command("show").putExtra("id",task.id))})
            if(task.status=="unconfirmed")taskBox.addView(button("Retry same request"){startForegroundService(command("retry").putExtra("id",task.id))})
            if(!task.active && store.aliases.containsValue(task.agent) && tasks.firstOrNull{it.agent==task.agent}?.id==task.id)taskBox.addView(button("Follow up with ${task.name}"){
                val answer=input("Follow-up","")
                AlertDialog.Builder(this).setTitle(task.name).setView(answer).setNegativeButton("Cancel",null).setPositiveButton("Send"){_,_->
                    startForegroundService(command("send").putExtra("agent",task.agent).putExtra("text",answer.text.toString()).putExtra("parent",task.id))
                }.show()
            })
            val line=View(this).apply{setBackgroundColor(Color.rgb(48,61,73))};taskBox.addView(line,LinearLayout.LayoutParams(-1,dp(1)).apply{topMargin=dp(14);bottomMargin=dp(14)})
        }
    }
    private fun work(block:suspend()->Unit){lifecycleScope.launch{try{block()}catch(e:Exception){if(e is CancellationException)throw e;updateToggle(store.enabled);message(e.message ?: "Operation failed")}}}
    private fun message(text:String){status.text=text;Live.status.value=text;Toast.makeText(this,text,Toast.LENGTH_LONG).show()}
    private fun column()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    private fun card(parent:LinearLayout,title:String):LinearLayout {
        val c=column().apply{setPadding(dp(16),dp(18),dp(16),dp(18));background=GradientDrawable().apply{setColor(Color.rgb(26,37,48));cornerRadius=dp(16).toFloat()}}
        parent.addView(c,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(20)});c.addView(label(title,18,Color.WHITE,true));return c
    }
    private fun label(value:String,size:Int,color:Int,bold:Boolean=false)=TextView(this).apply{text=value;textSize=size.toFloat();setTextColor(color);setPadding(0,dp(6),0,dp(8));if(bold)setTypeface(null,Typeface.BOLD)}
    private fun input(hintText:String,value:String,secret:Boolean=false)=EditText(this).apply{
        hint=hintText;setText(value);setTextColor(Color.WHITE);setHintTextColor(dim);textSize=15f
        inputType=if(secret)InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        setSingleLine(secret || hintText=="Host URL");setPadding(dp(4),dp(10),dp(4),dp(10));importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
    }
    private fun button(title:String,action:()->Unit)=Button(this).apply{text=title;isAllCaps=false;setTextColor(ink);backgroundTintList=android.content.res.ColorStateList.valueOf(mint);setOnClickListener{action()}}
    private fun dp(value:Int)=(value*resources.displayMetrics.density).toInt()
}
