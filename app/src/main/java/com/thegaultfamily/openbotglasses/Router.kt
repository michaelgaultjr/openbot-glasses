package com.thegaultfamily.openbotglasses

object Router {
    // Anchor the address to the start: a quoted agent name later in a task must not switch agents.
    fun strip(text: String, alias: String): String? {
        val name = alias.trim().split(Regex("\\s+")).joinToString("[\\s,.:;!?-]+") { Regex.escape(it) }
        val prefix = Regex("^\\s*(?:hey\\s+meta[\\s,.:;!?-]*)?(?:(?:ask|tell)\\s+)?$name(?=\\b)[\\s,.:;!?-]*(?:(?:to|please)\\s+)?", RegexOption.IGNORE_CASE)
        val match = prefix.find(text) ?: return null
        return text.substring(match.range.last + 1).trim()
    }
    fun choose(text: String, aliases: Map<String,String>): Pair<String,String>? = aliases.keys.sortedByDescending { it.length }
        .firstNotNullOfOrNull { alias -> strip(text,alias)?.let { aliases.getValue(alias) to it } }
}
