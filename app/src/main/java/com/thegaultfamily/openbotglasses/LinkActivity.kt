package com.thegaultfamily.openbotglasses

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class LinkActivity:ComponentActivity(){
    private val mint=Color.rgb(125,226,195)
    private val ink=Color.rgb(16,24,32)
    private val dim=Color.rgb(177,191,202)
    private val fields=linkedMapOf<String,EditText>()
    private val boxes=linkedMapOf<String,CheckBox>()
    private lateinit var saved:JSONObject
    private lateinit var list:LinearLayout
    private lateinit var store:Store
    private lateinit var toggle:Button
    private lateinit var discover:Button
    private lateinit var agents:Button
    private lateinit var test:Button
    private lateinit var hint:TextView
    private lateinit var agentList:RadioGroup
    private lateinit var directList:LinearLayout
    private val directBoxes=linkedMapOf<String,CheckBox>()
    private var selected=""
    private var checkedVisor=""
    private var checkedBot=""
    private fun field(parent:LinearLayout,id:String,title:String,secret:Boolean=false) {
        parent.addView(label(title,13,dim))
        val input=input(title,saved.optString(id),secret)
        if(!secret)input.inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        input.setSingleLine(true);input.isSaveEnabled=false
        parent.addView(input);fields[id]=input
    }
    private fun read(id:String)=fields.getValue(id).text.toString().trim()
    private fun botIdentity()=read("openbot")+" "+read("openbotKey")
    private fun populate(tools:List<JSONObject>,selectedNames:Set<String>){
        list.removeAllViews();boxes.clear()
        val names=tools.map{it.getString("name")}
        val shown=if("voice_speak" in names && "glasses_status" in names)listOf(notifySchema)+tools else tools
        shown.forEach{tool->
            val name=tool.getString("name")
            val box=CheckBox(this).apply{
                text=name;setTextColor(Color.WHITE);isChecked=name in selectedNames
                isEnabled=!store.enabled
            }
            list.addView(box);boxes[name]=box
            list.addView(label(tool.optString("description").take(150),12,dim))
        }
    }
    private fun populateAgents(rows:List<JSONObject>,enabled:Set<String>){
        directList.removeAllViews()
        directBoxes.clear()
        rows.forEach { row ->
            val agentId=row.getString("id")
            val name=row.getString("name")
            val box=CheckBox(this).apply{
                text=name
                setTextColor(Color.WHITE)
                isChecked=agentId in enabled
                isSaveEnabled=false
            }
            directBoxes[agentId]=box
            directList.addView(box)
            val copyUrl=button("Copy $name URL"){
                copy("Agent URL","http://127.0.0.1:18788"+agentPath(agentId))
            }
            copyUrl.visibility=if(box.isChecked)View.VISIBLE else View.GONE
            box.setOnCheckedChangeListener{_,on->copyUrl.visibility=if(on)View.VISIBLE else View.GONE}
            directList.addView(copyUrl)
        }
        agentList.removeAllViews()
        if(rows.none{it.getString("id")==selected})selected=""
        fun add(value:String,title:String){
            val option=RadioButton(this).apply{
                id=View.generateViewId();text=title;setTextColor(Color.WHITE);isEnabled=!store.enabled
                setOnClickListener{selected=value}
            }
            agentList.addView(option)
            if(value==selected)agentList.check(option.id)
        }
        add("","Off • Qwen only")
        rows.forEach{add(it.getString("id"),it.getString("name"))}
    }
    private fun controls(busy:Boolean=false){
        val edit=!store.enabled && !busy
        fields.values.forEach{it.isEnabled=edit}
        boxes.values.forEach{it.isEnabled=edit}
        directBoxes.values.forEach{it.isEnabled=edit}
        for(i in 0 until agentList.childCount)agentList.getChildAt(i).isEnabled=edit
        discover.isEnabled=edit;agents.isEnabled=edit
        toggle.isEnabled=!busy;test.isEnabled=!busy && store.enabled
        toggle.text=if(store.enabled)"Stop and edit" else "Start link"
    }
    private fun work(step:String,block:suspend()->Unit){
        lifecycleScope.launch{
            controls(true);hint.text=step
            try{block()}catch(e:CancellationException){throw e}
            catch(e:Exception){hint.text=if(e is ListenerProblem)e.message else "Check the address, token and permissions for this step."}
            finally{controls()}
        }
    }
    private fun copy(title:String,text:String){
        val clip=android.content.ClipData.newPlainText(title,text)
        clip.description.extras=android.os.PersistableBundle().apply{putBoolean("android.content.extra.IS_SENSITIVE",true)}
        getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(clip)
        Toast.makeText(this,"Copied "+title,Toast.LENGTH_SHORT).show()
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        store=Store(this)
        saved=JSONObject(store.token.ifBlank{"{}"})
        if(!saved.has("localKey")){
            saved.put("localKey",UUID.randomUUID().toString()+UUID.randomUUID())
            store.token=saved.toString()
        }
        window.decorView.setOnApplyWindowInsetsListener{view,insets ->
            val bars=insets.getInsets(android.view.WindowInsets.Type.systemBars());view.setPadding(bars.left,bars.top,bars.right,bars.bottom);insets
        }
        val scroll=ScrollView(this).apply{setBackgroundColor(ink);isFillViewport=true}
        val root=column().apply{setPadding(dp(21),dp(20),dp(21),dp(32))};scroll.addView(root);setContentView(scroll)
        root.addView(label("OPENBOT    /    LINK   0.5",12,mint,true))
        root.addView(label("Echo and your glasses",26,Color.WHITE,true))
        val status=label("",16,mint);root.addView(status)
        val relay=label("",14,dim);root.addView(relay)
        lifecycleScope.launch{Live.status.collect{status.text=it;controlsIfStopped()}}
        lifecycleScope.launch{Live.voice.collect{relay.text=if(it.startsWith("No voice"))"" else it}}
        val setup=card(root,"1   Visor on this phone")
        setup.addView(label("Enable Programs and agents in Visor. Leave local network access off. Create a program with voice, glasses status and any other tools you want to share.",14,dim))
        field(setup,"visor","Visor program token",true)
        field(setup,"pairing","Linux pairing code • optional for local tests",true)
        hint=label("",14,mint);setup.addView(hint)
        discover=button("Discover Visor tools"){work("Checking Visor on port 7333…"){
            val token=read("visor");require(token.isNotBlank())
            val all=visorClient(token,emptySet()).available()
            val chosen=if(checkedVisor==token)boxes.filterValues{it.isChecked}.keys.toSet() else setOf("notify_user","glasses_status")
            populate(all,chosen)
            checkedVisor=token
            hint.text=if("notify_user" in boxes)"Choose tools below, then start the link." else "Grant Visor voice and status for notify_user."
        }}
        setup.addView(discover)
        val control=card(root,"Connection")
        toggle=button("Start link"){
            val intent=Intent(this,LinkService::class.java)
            if(store.enabled){
                store.enabled=false;stopService(intent);Live.status.value="Stopped";Live.voice.value="";controls()
            }else work("Checking settings…"){
                if(checkedVisor.isBlank() || checkedVisor!=read("visor"))throw ListenerProblem("Discover Visor tools first.")
                if(read("pairing").isNotBlank())Pairing(read("pairing"))
                val config=JSONObject().put("localKey",saved.getString("localKey"))
                fields.keys.forEach{config.put(it,read(it))}
                val url=read("omlx").trimEnd('/')
                config.put("omlx",url)
                if(url.isNotEmpty() || read("model").isNotEmpty() || selected.isNotEmpty()){
                    TaskClient.validate(url);require(read("model").isNotBlank())
                }
                val direct=directBoxes.filterValues{it.isChecked}.keys.toList()
                config.put("direct",JSONArray(direct))
                if((selected.isNotBlank() || direct.isNotEmpty()) && checkedBot!=botIdentity())throw ListenerProblem("Refresh agents after changing OpenBot settings.")
                val tools=boxes.filterValues{it.isChecked}.keys.toList()
                config.put("tools",JSONArray(tools)).put("agent",selected)
                config.put("choices",JSONArray(boxes.keys.toList()))
                config.put("agents",if(checkedBot==botIdentity())saved.optJSONArray("agents")?:JSONArray() else JSONArray())
                store.token=config.toString();saved=config
                store.enabled=true
                try{startForegroundService(intent)}catch(e:Exception){store.enabled=false;throw e}
                hint.text="Enabled ${direct.size} direct agents and ${tools.size} tools"
            }
        }
        control.addView(toggle)
        test=button("Test notify_user"){work("Waiting for Visor…"){
            val message=JSONObject("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"notify_user","arguments":{"mode":"speak","message":"Echo can reach your glasses."}}}""")
            val response=postJson(safeHttp(),"http://127.0.0.1:18788/mcp",saved.getString("localKey"),message)
            hint.text=response.optJSONObject("result")?.getJSONArray("content")?.getJSONObject(0)?.getString("text")?:"Check notify_user access."
        }}
        control.addView(test)
        val bot=card(root,"2   Direct agents • Visor 4.2+")
        bot.addView(label("Use an OpenBot MCP grant with Tasks and Chats for trusted agents only. Chats includes history. Select direct agents, start Link and add each URL under Visor → Agents → Other. Each receives the last request in its main chat. Use notify_user for the final answer.",14,dim))
        field(bot,"openbot","OpenBot MCP URL");field(bot,"openbotKey","OpenBot MCP key",true)
        agentList=RadioGroup(this)
        agents=button("Find agents"){work("Checking OpenBot…"){
            val client=TaskClient(read("openbot"),read("openbotKey"))
            val rows=client.connect()
            val keep=if(checkedBot==botIdentity())directBoxes.filterValues{it.isChecked}.keys.toSet() else emptySet()
            if(checkedBot!=botIdentity())selected=""
            saved.put("agents",rows);checkedBot=botIdentity();populateAgents(rows.objects(),keep)
            hint.text="Check each agent you want Visor to reach."
        }}
        bot.addView(agents)
        directList=column()
        bot.addView(directList)
        bot.addView(button("Copy local API key"){copy("API key",saved.getString("localKey"))})
        val proxy=card(root,"3   Qwen proxy • optional")
        proxy.addView(label("Use your oMLX base URL ending in /v1. Direct agents skip this proxy. Leave blank for direct only. Select a delegation target below only for Qwen.",14,dim))
        field(proxy,"omlx","oMLX base URL");field(proxy,"model","Exact model ID");field(proxy,"omlxKey","oMLX API key • optional",true)
        proxy.addView(button("Copy local /v1 address"){copy("Proxy URL",PhraseEndpoint.URL)})
        proxy.addView(button("Copy local API key"){copy("API key",saved.getString("localKey"))})
        proxy.addView(agentList)
        val access=card(root,"Tools available to Echo")
        access.addView(label("Only checked tools are shared. Native voice_speak bypasses notify_user limits. Leave sensitive tools unchecked unless needed.",14,dim))
        list=column();access.addView(list)
        selected=saved.optString("agent")
        val direct=saved.optJSONArray("direct")?:JSONArray()
        populateAgents(saved.optJSONArray("agents")?.objects().orEmpty(),(0 until direct.length()).map{direct.getString(it)}.toSet())
        checkedBot=botIdentity()
        val enabled=saved.optJSONArray("tools")?:JSONArray()
        val options=saved.optJSONArray("choices")?:JSONArray()
        checkedVisor=read("visor")
        populate((0 until options.length()).map{JSONObject().put("name",options.getString(it))},(0 until enabled.length()).map{enabled.getString(it)}.toSet())
        controls()
        if(store.enabled)startForegroundService(Intent(this,LinkService::class.java))
    }
    private fun controlsIfStopped(){if(::toggle.isInitialized && !store.enabled && toggle.text=="Stop and edit")controls()}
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
