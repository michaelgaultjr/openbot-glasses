package com.thegaultfamily.openbotglasses

import org.json.JSONObject
import org.json.JSONArray

internal class Refused(val reason: String) : Exception(reason)

internal object MessagePolicy {
    private val background = listOf(
        "You keep the diary of a person who wears smart glasses",
        "A person recorded a voice note for themselves",
        "You write one short sentence that smart glasses speak",
        "You write down speech. Answer with exactly the words"
    )

    private fun text(row: JSONObject): String = when (val content = row.get("content")) {
        is String -> content
        is JSONArray -> (0 until content.length()).joinToString("\n") {
            val part = content.getJSONObject(it)
            if (part.optString("type") != "text") throw Refused("Unsupported input_audio or image. Use text transcription. Nothing was sent.")
            part.getString("text")
        }
        else -> throw Refused("Missing text. Nothing was sent.")
    }

    // Some clients flatten the known bracketed envelope into the user turn.
    // Only remove a leading, complete envelope separated by a blank line.
    private val inline = Regex("""\A\s*\[Sent from Visor\.[\s\S]*?][ \t]*\r?\n[ \t]*\r?\n""")
    fun request(value: String): String {
        val match = inline.find(value) ?: return value
        return value.substring(match.range.last + 1)
    }

    fun compose(agent: AgentSettings, messages: JSONArray): String {
        val last = messages.getJSONObject(messages.length() - 1)
        require(last.getString("role") == "user")
        val instructions = (0 until messages.length() - 1).mapNotNull { index ->
            val row = messages.getJSONObject(index)
            when (row.getString("role")) {
                "system", "developer" -> text(row).takeIf { it.isNotBlank() }
                else -> null // OpenBot already owns the conversation.
            }
        }
        if (instructions.any { prompt -> background.any { prompt.trimStart().startsWith(it) } })
            throw Refused("Background writing is disabled on this server.")
        val user = text(last)
        if (user.isBlank()) throw Refused("Missing request. Nothing was sent.")
        val result = if (!agent.replace) {
            (instructions + user).joinToString("\n\n")
        } else {
            val prefix = agent.instructions.trim()
            require(prefix.isNotBlank())
            val actual = request(user).trim()
            if (actual.isBlank()) throw Refused("Missing request. Nothing was sent.")
            if (actual.startsWith("$prefix ")) actual else "$prefix $actual"
        }
        if (result.length > 32000) throw Refused("The request is too long. Nothing was sent.")
        return result
    }
}
