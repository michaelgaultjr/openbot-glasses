package com.thegaultfamily.openbotglasses

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal const val FIRST_PORT = 18788
internal const val LINK_SCHEMA = 6

internal data class AgentSettings(
    val id: String,
    val name: String,
    val port: Int,
    val key: String = UUID.randomUUID().toString() + UUID.randomUUID(),
    val enabled: Boolean = false,
    val replace: Boolean = false,
    val instructions: String = "",
    val quick: Boolean = false,
    val windowMs: Int = 0,
    val leadMs: Int = 350
) {
    val url get() = "http://127.0.0.1:$port/v1"
    val model get() = "openbot-" + UUID.nameUUIDFromBytes(id.toByteArray())

    fun json() = JSONObject()
        .put("id", id).put("name", name).put("port", port).put("key", key)
        .put("enabled", enabled).put("replace", replace).put("instructions", instructions).put("quick", quick).put("windowMs", windowMs).put("leadMs", leadMs)
}

internal data class LinkSettings(
    val url: String = "",
    val key: String = "",
    val agents: List<AgentSettings> = emptyList(),
    val nextPort: Int = FIRST_PORT,
    val assistant: QuickSettings = QuickSettings(),
    val bridgeUrl: String = "", val bridgeKey: String = ""
) {
    fun json() = JSONObject().put("schema", LINK_SCHEMA)
        .put("openbot", url).put("openbotKey", key).put("nextPort", nextPort)
        .put("assistant", assistant.json()).put("bridgeUrl", bridgeUrl).put("bridgeKey", bridgeKey)
        .put("servers", JSONArray().apply { agents.forEach { put(it.json()) } })

    // Never carry an approved server or its prompt to another grant or another agent.
    fun discovered(endpoint: String, token: String, rows: JSONArray): LinkSettings {
        val previous = if (url == endpoint && key == token) agents.associateBy { it.id } else emptyMap()
        var port = nextPort
        val found = (0 until rows.length()).mapNotNull { i ->
            val row = rows.getJSONObject(i)
            if (row.optBoolean("deleting")) return@mapNotNull null
            val id = row.getString("id")
            val name = row.getString("name")
            require(id.isNotBlank() && name.isNotBlank())
            previous[id]?.copy(name = name) ?: AgentSettings(id, name, port++)
        }
        require(found.distinctBy { it.id }.size == found.size && port <= 65536)
        return copy(url = endpoint, key = token, agents = found, nextPort = port)
    }

    fun active(): List<AgentSettings> {
        val active = agents.filter { it.enabled }
        require(active.isNotEmpty() && active.distinctBy { it.port }.size == active.size)
        require(active.all { it.port in 1024..65535 && it.key.isNotBlank() && (!it.replace || it.instructions.isNotBlank()) })
        if (active.any { it.quick }) assistant.validate(agents)
        require(active.all { it.windowMs in 0..10000 && it.leadMs in 0..1000 })
        if (active.any { it.windowMs > 0 }) ReplyBridge.validate(bridgeUrl, bridgeKey)
        return active
    }

    companion object {
        fun parse(raw: String): LinkSettings {
            if (raw.isBlank()) return LinkSettings()
            val data = JSONObject(raw)
            val base = LinkSettings(data.optString("openbot"), data.optString("openbotKey"))
            // A 0.4/0.5 update preserves only connection fields. Require fresh agent selection.
            if (data.optInt("schema") != LINK_SCHEMA) return base
            val list = data.getJSONArray("servers")
            return base.copy(bridgeUrl = data.optString("bridgeUrl"), bridgeKey = data.optString("bridgeKey"), nextPort = data.getInt("nextPort"), assistant = QuickSettings.parse(data.optJSONObject("assistant") ?: JSONObject()), agents = (0 until list.length()).map { i ->
                val a = list.getJSONObject(i)
                AgentSettings(a.getString("id"), a.getString("name"), a.getInt("port"), a.getString("key"),
                    a.getBoolean("enabled"), a.getBoolean("replace"), a.getString("instructions"), a.optBoolean("quick"), a.optInt("windowMs"), a.optInt("leadMs", 350))
            })
        }
    }
}
