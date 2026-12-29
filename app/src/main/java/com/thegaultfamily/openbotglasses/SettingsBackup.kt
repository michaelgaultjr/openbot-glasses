package com.thegaultfamily.openbotglasses

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

// Portable backup. Store's Android Keystore key never leaves its installation.
internal object SettingsBackup {
    const val MIN_PASSWORD = 12
    const val MAX_BYTES = 1024 * 1024
    private val magic = "OBLINK".toByteArray(Charsets.US_ASCII)
    private const val VERSION: Byte = 1
    private const val SALT = 16
    private const val NONCE = 12
    private const val TAG = 16
    private val headerSize = magic.size + 1 + SALT + NONCE

    // V1 fixes the work factor. No file-supplied size or cost controls allocation or KDF work.
    private fun cipher(mode: Int, password: CharArray, header: ByteArray): Cipher {
        val salt = header.copyOfRange(magic.size + 1, headerSize - NONCE)
        val iv = header.copyOfRange(headerSize - NONCE, headerSize)
        val spec = PBEKeySpec(password, salt, 600_000, 256)
        val key = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally { spec.clearPassword() }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, iv))
                updateAAD(header)
            }
        } finally { key.fill(0) }
    }

    fun seal(settings: LinkSettings, password: CharArray): ByteArray {
        require(password.size >= MIN_PASSWORD && password.any { !it.isWhitespace() })
        val bytes = validate(settings).json().toString().toByteArray()
        try {
            require(bytes.size <= MAX_BYTES - headerSize - TAG)
            val random = ByteArray(SALT + NONCE).also { SecureRandom().nextBytes(it) }
            val header = magic + VERSION + random
            return header + cipher(Cipher.ENCRYPT_MODE, password, header).doFinal(bytes)
        } finally { bytes.fill(0) }
    }

    fun read(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            require(n > 0 && out.size() + n <= MAX_BYTES)
            out.write(buffer, 0, n)
        }
        return out.toByteArray().also { checkHeader(it) }
    }

    private fun checkHeader(file: ByteArray) {
        require(file.size in (headerSize + TAG + 1)..MAX_BYTES)
        require(file.copyOf(magic.size).contentEquals(magic) && file[magic.size] == VERSION)
    }

    fun open(file: ByteArray, password: CharArray): LinkSettings {
        checkHeader(file)
        val c = cipher(Cipher.DECRYPT_MODE, password, file.copyOf(headerSize))
        val plain = c.doFinal(file, headerSize, file.size - headerSize)
        return try { decode(String(plain, Charsets.UTF_8)) } finally { plain.fill(0) }
    }

    // Local upgrades may fill missing fields. A portable backup must restore every field.
    internal fun decode(text: String): LinkSettings {
        val data = JSONObject(text)
        require(data.opt("schema") == LINK_SCHEMA)
        val settings = LinkSettings.parse(text)
        require(matches(data, settings.json()))
        return validate(settings)
    }

    private fun matches(value: Any?, expected: Any?): Boolean = when (expected) {
        is JSONObject -> value is JSONObject && value.length() == expected.length() &&
            expected.keys().asSequence().all { matches(value.opt(it), expected.get(it)) }
        is JSONArray -> value is JSONArray && value.length() == expected.length() &&
            (0 until expected.length()).all { matches(value.opt(it), expected.get(it)) }
        else -> value == expected
    }

    fun validate(settings: LinkSettings): LinkSettings = settings.apply {
        fun address(value: String) {
            OpenBotClient.validate(value)
            val port = URI(value).port
            require(port == -1 || port in 1..65535)
        }
        address(url)
        if (assistant.url.isNotBlank()) address(assistant.url)
        if (bridgeUrl.isNotBlank()) address(bridgeUrl)
        require(key.isNotBlank() && nextPort in FIRST_PORT..65536)
        require(agents.size <= 1000 && agents.distinctBy { it.port }.size == agents.size)
        require(agents.distinctBy { it.id }.size == agents.size && agents.distinctBy { it.key }.size == agents.size)
        for (agent in agents) {
            require(agent.id.isNotBlank() && agent.name.isNotBlank() && agent.key.isNotBlank())
            require(agent.port in 1024 until nextPort)
            require(agent.windowMs in 0..10000 && agent.windowMs % 250 == 0)
            require(agent.leadMs in 0..1000 && agent.leadMs % 50 == 0)
        }
        for (credential in listOf(key, assistant.key, bridgeKey) + agents.map { it.key }) {
            require(credential.all { it.code in 32..126 } && credential == credential.trim())
        }
        if (agents.any { it.enabled }) active()
    }
}
