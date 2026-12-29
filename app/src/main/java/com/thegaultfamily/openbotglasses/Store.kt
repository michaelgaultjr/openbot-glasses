package com.thegaultfamily.openbotglasses

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class Store(context: Context) {
    private val prefs = context.getSharedPreferences("glasses", Context.MODE_PRIVATE)
    var enabled: Boolean
        get() = prefs.getBoolean("serversEnabled", false)
        set(value) { prefs.edit().putBoolean("serversEnabled", value).apply() }

    fun load() = LinkSettings.parse(token)
    fun save(config: LinkSettings) { token = config.json().toString() }

    private fun key():SecretKey {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (ks.getKey("bridge-token",null) as? SecretKey)?.let{return it}
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder("bridge-token",KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    private var token:String
        get() { val saved=prefs.getString("token",null) ?: return ""
            return runCatching { val parts=saved.split('.'); val c=Cipher.getInstance("AES/GCM/NoPadding")
                c.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,Base64.decode(parts[0],Base64.NO_WRAP)))
                String(c.doFinal(Base64.decode(parts[1],Base64.NO_WRAP)),Charsets.UTF_8)
            }.getOrDefault("") }
        set(value) { val c=Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE,key())
            val encrypted=Base64.encodeToString(c.iv,Base64.NO_WRAP)+"."+Base64.encodeToString(c.doFinal(value.trim().toByteArray()),Base64.NO_WRAP)
            check(prefs.edit().putString("token",encrypted).commit()) {"Could not save token"} }
}
