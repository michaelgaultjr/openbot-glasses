package com.thegaultfamily.openbotglasses

internal object AgentChoices {
    fun aliases(names: Map<String,String>, disabled: Set<String>): Map<String,String> {
        val result=linkedMapOf<String,String>()
        val seen=mutableSetOf<String>()
        names.filterKeys{it !in disabled}.forEach { (id,names) ->
            val values=names.split(',').map{it.trim()}.filter{it.isNotEmpty()}
            require(values.isNotEmpty()){ "Enter a voice name for each checked agent." }
            values.forEach { name ->
                require(name.length in 2..60 && name.all{it.isLetterOrDigit() || it==' '}){"Use 2–60 letters, numbers, or spaces for voice names."}
                require(seen.add(name.lowercase())){"Two selected agents share the voice name “$name”. Choose different names."}
                result[name]=id
            }
        }
        return result
    }
}
