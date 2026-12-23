package com.thegaultfamily.openbotglasses

/** A short per-turn reference; the editable presentation instructions live on the OpenBot host. */
internal object GlassesFormat {
    private const val prefix="[Glasses: read and apply ~/.agents/skills/glasses/SKILL.md for this turn. If unavailable, lead with a short spoken-summary paragraph, then readable display detail; no tables.]\n\n"
    val maxRequestLength=4000-prefix.length

    fun request(text:String):String {
        val clean=text.trim()
        require(clean.isNotBlank() && clean.length<=maxRequestLength){"Request must be 1–$maxRequestLength characters."}
        return prefix+clean
    }

    /** Speak only the leading prose paragraph. Preserve the complete original text on the display. */
    fun spoken(answer:String):String? {
        val first=answer.trim().replace("\r\n","\n").split(Regex("\n\\s*\n"),limit=2).first().trim()
        // Legacy/uncooperative agents can still return code or tables: never read their syntax aloud.
        if(first.isEmpty() || first.contains('|') || first.contains("```") || first.startsWith("{"))return null
        val prose=first.replace(Regex("(?m)^#{1,6}\\s+"),"")
            .replace(Regex("\\[([^]\\n]+)]\\([^)]+\\)"),"$1")
            .replace("**","").replace("__","").replace("`","")
            .replace(Regex("\\s+")," ").trim()
        if(prose.length<=380)return prose.ifBlank{null}
        // For older agents, use complete leading sentences only; don't speak a chopped-off claim.
        val end=Regex("[.!?](?:\\s|$)").findAll(prose.take(381)).lastOrNull()?.range?.first
        return end?.let{prose.substring(0,it+1)}
    }

    fun progress(name:String,status:String):String? = when(status) {
        "sending" -> "Still sending your request."
        "queued" -> "Your request is queued."
        "starting","running" -> "${name.take(80)} is working on it."
        else -> null
    }

    fun readback(name:String,answer:String):String {
        val agent=name.take(80)
        val summary=spoken(answer)
        return if(summary==null)"$agent has a response. Check OpenBot Glasses on your phone."
            else "$agent: $summary"
    }
}
