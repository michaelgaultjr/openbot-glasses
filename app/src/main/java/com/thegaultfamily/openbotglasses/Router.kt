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
    fun routes(aliases:Map<String,String>, primary:String, wake:String):Map<String,String> {
        if(primary.isBlank() || primary !in aliases.values)return aliases
        require(aliases.none{it.key.equals(wake,true) && it.value!=primary}){"That wake phrase belongs to another agent."}
        return aliases.filterKeys{!it.equals(wake,true)} + (wake to primary)
    }

    // Visor can preserve the greeting or remove the custom wake phrase entirely.
    fun phraseText(text:String,wake:String):String {
        val raw=text.trim()
        if(raw.none{it.isLetterOrDigit()} || raw.matches(Regex("(?i)hey\\s+meta[\\p{P}\\s]*")))return ""
        return strip(raw,wake) ?: strip(raw,"Hey $wake") ?: raw
    }

    fun voice(text:String,aliases:Map<String,String>,primary:String,wake:String,matched:String):Pair<String,String>? {
        val enabled=primary.isNotBlank() && primary in aliases.values
        val raw=text.trim().trimStart{!it.isLetterOrDigit()}
        if(enabled) {
            val clean=phraseText(raw,wake)
            if(clean!=raw)return primary to clean
        }
        choose(raw,aliases)?.let{return it}
        // Only an active VDK phrase may fall back to the coordinator. A mention in
        // the middle of a sentence must never address that specialist directly.
        if(!enabled || aliases.keys.none{it.equals(matched,true)} && !wake.equals(matched,true))return null
        return primary to raw
    }
}
