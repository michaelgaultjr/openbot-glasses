package com.thegaultfamily.openbotglasses

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MessagePolicyTest {
    private val skill = "@[glasses](skill:local-skill-example)"
    private val plain = AgentSettings("agent-a", "Echo", 18788, enabled = true, instructions = skill)
    private val custom = plain.copy(replace = true)
    private fun row(role: String, content: Any) = JSONObject().put("role", role).put("content", content)
    private fun turns(user: Any) = JSONArray()
        .put(row("system", "[Sent from Visor. Answer briefly.]"))
        .put(row("developer", "Use English."))
        .put(row("user", "Previous user message"))
        .put(row("assistant", "Old reply"))
        .put(row("user", user))

    @Test fun preserveInstructionsByDefaultWithoutReplayingChat() {
        assertEquals("[Sent from Visor. Answer briefly.]\n\nUse English.\n\nCheck my calendar.",
            MessagePolicy.compose(plain, turns("Check my calendar.")))
        val input = "  [do not strip]\nMy own message  "
        assertEquals(input, MessagePolicy.compose(plain, JSONArray().put(row("user", input))))
    }

    @Test fun replaceOnlyInstructions() {
        val user = "[tomorrow] ¿Dónde?\nRemind me at 9."
        assertEquals("$skill $user", MessagePolicy.compose(custom, turns(user)))
        assertEquals("$skill $user", MessagePolicy.compose(custom, turns("$skill $user")))
        val text = JSONArray().put(JSONObject().put("type", "text").put("text", "and Wednesday?"))
        assertEquals("Use this instead. and Wednesday?",
            MessagePolicy.compose(custom.copy(instructions = " Use this instead. "), turns(text)))
    }

    @Test fun handleAnExplicitInlineEnvelope() {
        val combined = "[Sent from Visor. Example.\n\nKeep @[glasses](skill:test)\r\n  ]\r\n\r\nwhat about today?"
        assertEquals("$skill what about today?", MessagePolicy.compose(custom, turns(combined)))
        assertEquals(combined, MessagePolicy.compose(plain, JSONArray().put(row("user", combined))))
        assertEquals("$skill [Work]\n\nCheck mail", MessagePolicy.compose(custom, turns("[Work]\n\nCheck mail")))
    }

    @Test fun noBackgroundOrUnsupportedSubmissions() {
        val image = JSONArray().put(JSONObject().put("type", "image_url"))
        val background = JSONArray().put(row("system", "You keep the diary of a person who wears smart glasses."))
            .put(row("user", "Do not submit this"))
        for (input in listOf(turns(" "), turns(image), turns("hello").put(row("tool", "result")), background)) {
            assertTrue(runCatching { MessagePolicy.compose(custom, input) }.isFailure)
        }
    }

    @Test fun refreshBindsToAgentAndGrant() {
        val rows = JSONArray("""[{"name":"B","id":"b"},{"name":"A","id":"agent-a"}]""")
        val saved = LinkSettings("url", "key", listOf(custom), 18789)
        val refreshed = LinkSettings.parse(saved.json().toString()).discovered("url", "key", rows)
        assertEquals(custom.copy(name = "A"), refreshed.agents.last())
        assertNotEquals(custom.key, refreshed.agents.first().key)
        assertEquals(18789, refreshed.agents.first().port)
        assertEquals(1, refreshed.active().size)
        val next = refreshed.discovered("url", "another grant", rows)
        assertTrue(next.agents.none { it.enabled || it.replace || it.key == custom.key })
        assertTrue(next.agents.all { it.port >= refreshed.nextPort })
        val upgraded = LinkSettings.parse("""{"openbot":"url","openbotKey":"key","visor":"old","pairing":"old","localKey":"old"}""")
        assertEquals(LinkSettings("url", "key"), upgraded)
        assertFalse(upgraded.json().toString().contains("old"))
    }
}
