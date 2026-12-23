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
import com.macedonga.visor.kit.RequestScopes
import com.macedonga.visor.kit.Visor
import com.macedonga.visor.kit.protocol.Scope
import kotlinx.coroutines.*

class ListenerActivity:ComponentActivity(){
    private lateinit var store:Store
    private lateinit var url:EditText
    private lateinit var key:EditText
    private lateinit var toggle:Button
    private lateinit var fast:Switch
    private lateinit var status:TextView
    private lateinit var agentList:LinearLayout
    private lateinit var results:LinearLayout
    private val mint=Color.rgb(125,226,195)
    private val ink=Color.rgb(16,24,32)
    private val dim=Color.rgb(177,191,202)
    private val grant=registerForActivityResult(RequestScopes()){held->
        if(held.containsAll(listenerScopes))start() else fail("Allow Visor voice and glasses status to continue.")
    }
    private fun command(action:String)=Intent(this,ListenerService::class.java).setAction(action)
    private fun start(){
        store.enabled=true
        startForegroundService(command("start"))
        refresh()
    }
    private fun fail(msg:String){Live.status.value=msg;refresh()}
    private fun refresh(){
        toggle.text=if(store.enabled)"Pause listener" else "Connect and listen"
        toggle.isEnabled=true;fast.isEnabled=!store.enabled
        url.isEnabled=!store.enabled;key.isEnabled=!store.enabled
    }
    private fun connect(){
        if(store.enabled){
            store.enabled=false;stopService(command("stop"));refresh();return
        }
        val address=url.text.toString().trim()
        val secret=key.text.toString().trim()
        if(secret.isEmpty() || runCatching{TaskClient.validate(address)}.isFailure){
            fail("Enter the full MCP URL and key. Use HTTPS or a private network.");return
        }
        fast.isEnabled=false;toggle.isEnabled=false;url.isEnabled=false;key.isEnabled=false
        lifecycleScope.launch {
            Live.status.value="Checking task access…"
            try {
                val client=TaskClient(address,secret)
                val agents=client.connect()
                val snapshot=client.recent(0)
                if(store.url!=address || store.token!=secret || inbox().cursor==null){
                    val first=Inbox()
                    first.discover(snapshot.objects(),agents.objects().associate{it.getString("id") to it.getString("name")},emptySet())
                    check(inboxPrefs().edit().putString("snapshot",first.encode()).commit())
                    store.disabledAgents=emptySet()
                }
                store.url=address;store.token=secret;store.agents=agents;render()
                Live.status.value="Checking Visor…"
                val v=withTimeoutOrNull(10000){Visor.connect(this@ListenerActivity)}?:error("Visor unavailable")
                inboxPrefs().edit().putBoolean("fast",fast.isChecked).apply()
                val wanted=if(fast.isChecked)listenerScopes+Scope.CONVERSATIONS else listenerScopes
                val allowed=try{v.scopes().containsAll(wanted)}finally{v.close()}
                if(allowed)start()else grant.launch(wanted)
            }catch(e:CancellationException){throw e}
            catch(e:Exception){fail(if(e is ListenerProblem)e.message.orEmpty() else if(Live.status.value.contains("Visor"))"Open Visor and check permissions." else "Could not verify MCP. Check the address, network and Tasks permission.")}
        }
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState);store=Store(this)
        window.decorView.setOnApplyWindowInsetsListener{view,insets ->
            val bars=insets.getInsets(android.view.WindowInsets.Type.systemBars());view.setPadding(bars.left,bars.top,bars.right,bars.bottom);insets
        }
        val scroll=ScrollView(this).apply{setBackgroundColor(ink);isFillViewport=true}
        val root=column().apply{setPadding(dp(21),dp(20),dp(21),dp(32))};scroll.addView(root);setContentView(scroll)
        root.addView(label("OPENBOT   /   0.3.0",12,mint,true))
        root.addView(label("Agent updates",29,Color.WHITE,true))
        status=label("",16,mint);root.addView(status)
        val audio=label("",14,dim);root.addView(audio)
        val timing=label("",13,dim);root.addView(timing)
        lifecycleScope.launch{turnTiming.collect{timing.text=it}}
        val config=card(root,"OpenBot MCP")
        config.addView(label("Use the same URL and key as Visor. Use a dedicated connection for glasses so other tasks stay private. Changing connections clears local history.",14,dim))
        url=input("MCP URL",store.url).apply{inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI;setSingleLine(true)}
        key=input("MCP key",store.token,true).apply{isSaveEnabled=false}
        config.addView(url);config.addView(key)
        fast=Switch(this).apply{
            text="Check after Visor answers";setTextColor(Color.WHITE)
            isChecked=inboxPrefs().getBoolean("fast",false)
        }
        config.addView(fast)
        config.addView(label("Optional. Requires Visor conversation access. The listener uses turn timing and discards conversation text. Otherwise it checks every 3 seconds.",13,dim))
        toggle=button("Connect and listen"){connect()};config.addView(toggle)
        val agents=card(root,"Spoken updates")
        agents.addView(Switch(this).apply{
            text="Read results through Visor";setTextColor(Color.WHITE);isChecked=store.speak
            setOnCheckedChangeListener{_,v->store.speak=v}
        })
        agents.addView(button("Test glasses audio"){play("test")})
        agents.addView(label("Follow these agents",14,dim))
        agentList=column();agents.addView(agentList)
        results=column();root.addView(results)
        refresh();render()
        lifecycleScope.launch{Live.status.collect{status.text=it}}
        lifecycleScope.launch{Live.voice.collect{audio.text=if(it.startsWith("No voice"))"" else it}}
        lifecycleScope.launch{Live.revision.collect{render()}}
        if(store.enabled)start()
    }
    private fun play(action:String,id:String?=null){
        if(!store.enabled){Toast.makeText(this,"Connect the listener first.",Toast.LENGTH_SHORT).show();return}
        startForegroundService(command(action).putExtra("id",id))
    }
    private fun render(){
        agentList.removeAllViews()
        agentNames(store).forEach{(id,name)->
            agentList.addView(CheckBox(this).apply{
                text=name;setTextColor(Color.WHITE);isChecked=id !in store.disabledAgents
                setOnCheckedChangeListener{_,checked->store.disabledAgents=if(checked)store.disabledAgents-id else store.disabledAgents+id}
            })
        }
        results.removeAllViews()
        val items=inbox().items
        if(items.isEmpty())results.addView(label("New tasks will appear here. Earlier completed work stays silent.",14,dim))
        for(item in items){
            val state=item.getString("state")
            val tile=card(results,item.getString("name")+"  ·  "+state.replace('_',' '))
            tile.addView(label(item.optString("request"),14,dim))
            if(item.optString("answer").isNotBlank())tile.addView(label(item.getString("answer"),16,Color.WHITE))
            if(item.has("observedMs"))tile.addView(label("Tracked for "+item.getLong("observedMs")+" ms",12,dim))
            if(item.has("handled"))tile.addView(button("Read aloud"){play("read",item.getString("id"))})
        }
    }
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
