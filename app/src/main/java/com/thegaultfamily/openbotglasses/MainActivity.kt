package com.thegaultfamily.openbotglasses

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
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
    private lateinit var agentSpinner:Spinner
    private val aliases=mutableMapOf<String,EditText>()
    private val mint=Color.rgb(125,226,195)
    private val ink=Color.rgb(16,24,32)
    private val dim=Color.rgb(162,177,191)
    private val required=setOf(Scope.VOICE,Scope.DISPLAY,Scope.MICROPHONE,Scope.NOTIFY)
    private val permissions=registerForActivityResult(RequestScopes()){held ->
        if(held.containsAll(required)) startBridge() else message("Visor access was not granted. Use Grant Visor access to try again.")
    }
    private val notificationPermission=registerForActivityResult(ActivityResultContracts.RequestPermission()){}
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState); store=Store(this)
        window.decorView.setOnApplyWindowInsetsListener{view,insets ->
            val bars=insets.getInsets(android.view.WindowInsets.Type.systemBars());view.setPadding(bars.left,bars.top,bars.right,bars.bottom);insets
        }
        val scroll=ScrollView(this).apply{setBackgroundColor(ink);isFillViewport=true}
        val root=column().apply{setPadding(dp(22),dp(22),dp(22),dp(30))};scroll.addView(root);setContentView(scroll)
        root.addView(label("OPENBOT / GLASSES",12,mint))
        root.addView(label("Your agents.\nOne request away.",30,Color.WHITE,true))
        root.addView(label("Name an agent. Send a task. Read or reply on your Display.",15,dim))
        status=label(Live.status.value,14,mint);root.addView(status)
        val setup=card(root,"01  Connect your OpenBot host")
        setup.addView(label("Run the included host service on the computer running OpenBot. Enter its address and pairing token below.",14,dim))
        url=input("Host URL",store.url);setup.addView(url)
        token=input("Bridge token",store.token,true);setup.addView(token)
        setup.addView(button("Save & find agents"){work {
            saveConnection(); val agents=Api(store).agents();store.agents=agents
            val existing=store.aliases.toMutableMap()
            for(i in 0 until agents.length()){val a=agents.getJSONObject(i);if(!existing.containsValue(a.getString("id"))) existing[a.getString("name")]=a.getString("id")}
            val ids=(0 until agents.length()).map{agents.getJSONObject(it).getString("id")}.toSet()
            store.aliases=existing.filterValues{it in ids};renderAgents()
            message("Found ${agents.length()} agents. Save aliases, then connect Visor.")
        }})
        val agentCard=card(root,"02  Choose your voice names")
        agentCard.addView(label("Say “Hey Meta, Home Machine please turn on the car.” Separate alternate names with commas. Custom names work while the connection is running.",14,dim))
        aliasBox=column();agentCard.addView(aliasBox)
        agentCard.addView(button("Save voice names"){work{saveAliases();message("Voice names saved. Reconnect Visor to activate changes.")}})
        val visorCard=card(root,"03  Connect your glasses")
        visorCard.addView(label("Visor handles the wake phrase and glasses connection. Reply listens for one utterance, for at most 12 seconds. Done closes the view while work continues.",14,dim))
        val spoken=Switch(this).apply{text="Speak completed answers";setTextColor(Color.WHITE);isChecked=store.speak;setOnCheckedChangeListener{_,value->store.speak=value}}
        visorCard.addView(spoken)
        visorCard.addView(button("Grant Visor access & connect") {
            work {
                saveConnection(); saveAliases()
                require(store.aliases.isNotEmpty()){ "Find agents and save at least one voice name first." }
                require(Visor.isInstalled(this@MainActivity)){ "Install or update Visor before connecting." }
                if(Build.VERSION.SDK_INT>=33)notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                permissions.launch(required)
            }
        })
        visorCard.addView(button("Stop connection"){store.enabled=false;stopService(Intent(this,BridgeService::class.java))})
        val quick=card(root,"Try a request")
        agentSpinner=Spinner(this);quick.addView(agentSpinner)
        val request=input("What should the agent do?","");quick.addView(request)
        quick.addView(button("Send request"){work {
            val a=store.agents;require(a.length()>0){"Find agents first."};require(request.text.isNotBlank()){"Enter a request."}
            saveConnection(); if(!store.enabled)startBridge()
            command("send").putExtra("agent",a.getJSONObject(agentSpinner.selectedItemPosition).getString("id")).putExtra("text",request.text.toString()).also{startForegroundService(it)}
            request.setText("")
        }})
        val history=card(root,"Requests & responses")
        history.addView(label("Requests use each agent’s main conversation. Follow-ups stay with that agent. Approvals and private questions must be reviewed in OpenBot.",13,dim))
        taskBox=column();history.addView(taskBox)
        root.addView(label("Preview 0.1.0 • Visor VDK 0.1.2\nGlasses and firmware compatibility still require device testing.",12,dim))
        renderAgents();renderTasks()
        lifecycleScope.launch {Live.status.collect{status.text=it}}
        lifecycleScope.launch {Live.revision.collect{renderTasks()}}
    }
    private fun saveConnection(){Api.validateUrl(url.text.toString().trim());require(token.text.toString().trim().length>=32){"Enter the token generated by the host installer."};store.url=url.text.toString();store.token=token.text.toString()}
    private fun saveAliases(){
        val result=mutableMapOf<String,String>(); val normalized=mutableSetOf<String>()
        aliases.forEach{(agent,field)->field.text.toString().split(',').map{it.trim()}.filter{it.isNotEmpty()}.forEach{alias->
            require(alias.length in 2..60 && alias.all{it.isLetterOrDigit() || it==' '}){"Use 2–60 letters, numbers, or spaces for voice names."}
            require(normalized.add(alias.lowercase())){"Voice names must be unique."};result[alias]=agent
        }}
        store.aliases=result
    }
    private fun startBridge(){store.enabled=true;startForegroundService(Intent(this,BridgeService::class.java));message("Connection starting. Use Stop, then Connect to refresh changed settings.")}
    private fun command(action:String)=Intent(this,BridgeService::class.java).setAction(action)
    private fun renderAgents(){
        aliasBox.removeAllViews();aliases.clear();val a=store.agents
        if(a.length()==0)aliasBox.addView(label("No agents yet. Enable Local scripts in each OpenBot agent’s Permissions, then find agents.",14,dim))
        for(i in 0 until a.length()){val agent=a.getJSONObject(i);val id=agent.getString("id");aliasBox.addView(label(agent.getString("name"),15,Color.WHITE,true))
            val field=input("Voice names, comma separated",store.aliases.filterValues{it==id}.keys.joinToString(", "));aliases[id]=field;aliasBox.addView(field)
        }
        if(::agentSpinner.isInitialized){agentSpinner.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,(0 until a.length()).map{a.getJSONObject(it).getString("name")})}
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
            taskBox.addView(button("Open on Display"){startForegroundService(command("show").putExtra("id",task.id))})
            if(task.status=="unconfirmed")taskBox.addView(button("Retry same request"){startForegroundService(command("retry").putExtra("id",task.id))})
            if(!task.active && tasks.firstOrNull{it.agent==task.agent}?.id==task.id)taskBox.addView(button("Follow up with ${task.name}"){
                val answer=input("Follow-up","")
                AlertDialog.Builder(this).setTitle(task.name).setView(answer).setNegativeButton("Cancel",null).setPositiveButton("Send"){_,_->
                    startForegroundService(command("send").putExtra("agent",task.agent).putExtra("text",answer.text.toString()).putExtra("parent",task.id))
                }.show()
            })
            val line=View(this).apply{setBackgroundColor(Color.rgb(48,61,73))};taskBox.addView(line,LinearLayout.LayoutParams(-1,dp(1)).apply{topMargin=dp(14);bottomMargin=dp(14)})
        }
    }
    private fun work(block:suspend()->Unit){lifecycleScope.launch{try{block()}catch(e:Exception){if(e is CancellationException)throw e;message(e.message ?: "Operation failed")}}}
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
