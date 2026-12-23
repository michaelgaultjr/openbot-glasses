package com.thegaultfamily.openbotglasses

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class Task(val id:String, val agent:String, val name:String, val text:String,
    var status:String = "sending", var delivery:String = "", var answer:String = "", var error:String = "",
    val created:Long = System.currentTimeMillis(), var announced:Boolean = false, val requestText:String = text) {
    fun json() = JSONObject().put("id",id).put("agent",agent).put("name",name).put("text",text).put("status",status)
        .put("delivery",delivery).put("answer",answer).put("error",error).put("created",created).put("announced",announced).put("requestText",requestText)
    val active get() = status in setOf("sending","unconfirmed","queued","starting","running")
    companion object { fun from(j:JSONObject) = Task(j.getString("id"),j.getString("agent"),j.getString("name"),j.getString("text"),
        j.getString("status"),j.optString("delivery"),j.optString("answer"),j.optString("error"),j.getLong("created"),j.optBoolean("announced"),j.optString("requestText",j.getString("text"))) }
}
object Live {
    val voice = MutableStateFlow("No voice request received this session")
    val status = MutableStateFlow("Stopped")
    val revision = MutableStateFlow(0L)
    fun changed() { revision.value++ }
}
class Store(context:Context) {
    private val prefs = context.getSharedPreferences("glasses",Context.MODE_PRIVATE)
    var url:String get()=prefs.getString("url","").orEmpty(); set(value){prefs.edit().putString("url",value.trim().trimEnd('/')).apply()}
    var enabled:Boolean get()=prefs.getBoolean("enabled",false); set(value){prefs.edit().putBoolean("enabled",value).apply()}
    var primary:String get()=prefs.getString("primary","").orEmpty(); set(value){prefs.edit().putString("primary",value).apply()}
    var wake:String get()=prefs.getString("wake","Echo") ?: "Echo"; set(value){prefs.edit().putString("wake",value).apply()}
    val phraseKey:String get() {
        prefs.getString("phraseKey",null)?.let{return it}
        val value=UUID.randomUUID().toString()+UUID.randomUUID().toString()
        check(prefs.edit().putString("phraseKey",value).commit())
        return value
    }
    var speak:Boolean get()=prefs.getBoolean("speak",true); set(value){prefs.edit().putBoolean("speak",value).apply()}
    var agents:JSONArray get()=JSONArray(prefs.getString("agents","[]")); set(value){prefs.edit().putString("agents",value.toString()).apply()}
    var disabledAgents:Set<String>
        get()=prefs.getStringSet("disabledAgents",emptySet())!!.toSet()
        set(value){prefs.edit().putStringSet("disabledAgents",value.toSet()).apply()}
    var voiceNames:Map<String,String>
        get() { val j=JSONObject(prefs.getString("voiceNames",null) ?: "{}"); return j.keys().asSequence().associateWith{j.getString(it)} }
        set(value){prefs.edit().putString("voiceNames",JSONObject(value).toString()).apply()}
    var aliases:Map<String,String>
        get() { val j=JSONObject(prefs.getString("aliases","{}") ?: "{}"); return j.keys().asSequence().associateWith{j.getString(it)} }
        set(value){prefs.edit().putString("aliases",JSONObject(value).toString()).apply()}
    private fun key():SecretKey {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey("bridge-token",null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("bridge-token",KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    var token:String
        get() { val saved=prefs.getString("token",null) ?: return ""
            return runCatching { val parts=saved.split('.'); val c=Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,Base64.decode(parts[0],Base64.NO_WRAP)))
                String(c.doFinal(Base64.decode(parts[1],Base64.NO_WRAP)),Charsets.UTF_8)
            }.getOrDefault("") }
        set(value) { val c=Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE,key())
            val encrypted=Base64.encodeToString(c.iv,Base64.NO_WRAP)+"."+Base64.encodeToString(c.doFinal(value.trim().toByteArray()),Base64.NO_WRAP)
            check(prefs.edit().putString("token",encrypted).commit()) {"Could not save token"} }
    fun tasks():MutableList<Task> { val a=JSONArray(prefs.getString("tasks","[]")); return (0 until a.length()).map {Task.from(a.getJSONObject(it))}.sortedBy{it.created}.toMutableList() }
    fun save(tasks:List<Task>) { val retained=tasks.filter{it.active} + tasks.filterNot{it.active}.takeLast(40)
        check(prefs.edit().putString("tasks",JSONArray(retained.map{it.json()}).toString()).commit()) {"Could not save task"}; Live.changed() }
    fun newId() = UUID.randomUUID().toString()
    fun hasVoice(id:String)=prefs.getStringSet("voices",emptySet())!!.contains(id)
    fun rememberVoice(id:String) { prefs.edit().putStringSet("voices",(prefs.getStringSet("voices",emptySet())!!.toList().takeLast(99)+id).toSet()).commit() }
    fun name(agent:String):String { val a=agents; return (0 until a.length()).map{a.getJSONObject(it)}.firstOrNull{it.getString("id")==agent}?.getString("name") ?: agent }
}
