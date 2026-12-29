package com.thegaultfamily.openbotglasses

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SettingsBackupTest {
    private val password = "sample only café 😃".toCharArray()
    private val echo = AgentSettings("id-one", "Echo", 18791, "echo-key-private", true, true,
        "@[glasses](skill:example)\nRésumé · 你好", true, 3250, 450)
    private val idle = AgentSettings("id-two", "Other", 18794, "disabled-key-private", false, true,
        "Saved disabled settings", true, 1500, 300)
    private val config = LinkSettings("https://example.org/mcp", "openbot-token-private",
        listOf(echo, idle), 18888, QuickSettings("http://192.168.2.10:8080/v1", "fast-model",
            "model-key-private", "vision-model"), "http://100.75.2.10:8787", "bridge-token-private")

    @Test fun portableBackupRestoresEveryFieldAndPreservesVisorConnection() {
        val saved = SettingsBackup.seal(config, password)
        val file = SettingsBackup.read(saved.inputStream())
        val copy = SettingsBackup.open(file, password.copyOf())
        assertEquals(config, copy)
        assertEquals(listOf(echo), copy.active())
        assertEquals(copy, LinkSettings.parse(copy.json().toString()))
        assertEquals(echo.url, copy.agents.first().url)
        assertEquals(echo.model, copy.agents.first().model)
        val rows = JSONArray()
        for (id in listOf("id-two", "id-one", "new")) {
            rows.put(JSONObject().put("id", id).put("name", id))
        }
        val refreshed = copy.discovered(config.url, config.key, rows)
        assertEquals(idle.copy(name = idle.id), refreshed.agents[0])
        assertEquals(echo.copy(name = echo.id), refreshed.agents[1])
        assertEquals(config.nextPort, refreshed.agents.last().port)
        assertEquals(config.nextPort + 1, refreshed.nextPort)
    }

    @Test fun randomBackupsHideCredentialsAndRejectBadPasswordsOrChanges() {
        val file = SettingsBackup.seal(config, password)
        assertFalse(file.contentEquals(SettingsBackup.seal(config, password)))
        val bytes = String(file, Charsets.ISO_8859_1)
        for (secret in listOf(config.url, config.key, config.bridgeKey, config.bridgeUrl,
            config.assistant.key, config.assistant.url, echo.key, idle.key, "glasses", "fast-model")) {
            assertFalse(bytes.contains(secret))
        }
        assertThrows(Exception::class.java) { SettingsBackup.open(file, "different password".toCharArray()) }
        val altered = file.copyOf()
        altered[altered.lastIndex] = (altered.last().toInt() xor 1).toByte()
        assertThrows(Exception::class.java) { SettingsBackup.open(altered, password) }
        assertThrows(Exception::class.java) { SettingsBackup.open(file.copyOf(file.size - 1), password) }
        assertThrows(Exception::class.java) { SettingsBackup.seal(config, "short".toCharArray()) }
        assertThrows(Exception::class.java) { SettingsBackup.seal(config, " ".repeat(20).toCharArray()) }
    }

    @Test fun importDoesNotRequireRunningAgentsOrLiveServers() {
        val disabled = config.copy(agents = listOf(idle), assistant = QuickSettings(), bridgeUrl = "", bridgeKey = "")
        assertEquals(disabled, SettingsBackup.open(SettingsBackup.seal(disabled, password), password))
        val connection = LinkSettings(config.url, config.key)
        assertEquals(connection, SettingsBackup.decode(connection.json().toString()))
    }

    @Test fun rejectMalformedBackupsBeforeReplacement() {
        val raw = config.json().toString()
        val unknown = config.json().put("schema", LINK_SCHEMA + 1)
        val missing = config.json().apply { getJSONObject("assistant").remove("key") }
        val wrongType = config.json().apply { getJSONArray("servers").getJSONObject(0).put("windowMs", "3250") }
        for (data in listOf(unknown, missing, wrongType)) {
            assertThrows(Exception::class.java) { SettingsBackup.decode(data.toString()) }
        }
        for (file in listOf(raw.toByteArray(), ByteArray(0), ByteArray(SettingsBackup.MAX_BYTES + 1),
            "OBLINK".toByteArray() + 9.toByte() + ByteArray(64))) {
            assertThrows(Exception::class.java) { SettingsBackup.read(file.inputStream()) }
        }
        for (bad in listOf(config.copy(url = "file:///test"), config.copy(key = ""),
            config.copy(bridgeUrl = "http://example.org"), config.copy(nextPort = idle.port),
            config.copy(assistant = config.assistant.copy(url = echo.url)),
            config.copy(agents = listOf(echo, idle.copy(id = echo.id))),
            config.copy(agents = listOf(echo, idle.copy(port = echo.port))),
            config.copy(agents = listOf(echo, idle.copy(key = echo.key))),
            config.copy(agents = listOf(idle.copy(leadMs = 2))),
            config.copy(agents = listOf(echo.copy(windowMs = 20000))))) {
            assertThrows(Exception::class.java) { SettingsBackup.decode(bad.json().toString()) }
        }
    }
}
