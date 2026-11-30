package com.thegaultfamily.openbotglasses

import com.macedonga.visor.kit.protocol.*
import kotlinx.serialization.json.*

/** Own the complete navigation path when Visor streams DAT inputs instead of native button clicks. */
internal class DisplayNavigation {
    private var layout:Layout?=null
    private var buttons=emptyList<LayoutNode>()
    var selected:String?=null; private set

    fun install(value:Layout):Layout {
        layout=value
        buttons=value.root.buttons()
        selected=(buttons.firstOrNull{it.primary==true} ?: buttons.firstOrNull())?.id
        return focused()
    }
    fun clear(){layout=null;buttons=emptyList();selected=null}
    fun move(direction:Int):Layout? {
        val current=buttons.indexOfFirst{it.id==selected}
        if(current<0)return null
        val next=(current+direction).coerceIn(0,buttons.lastIndex)
        if(next==current)return null
        selected=buttons[next].id
        return focused()
    }
    private fun LayoutNode.buttons():List<LayoutNode> =
        (if(type==LayoutType.BUTTON && id!=null)listOf(this)else emptyList()) + children.flatMap{it.buttons()}

    private fun focused():Layout {
        // Round-trip only our own protocol tree, preserving all layout fields. Protocol constructors are internal.
        fun focus(node:JsonElement):JsonElement {
            if(node is JsonArray)return JsonArray(node.map(::focus))
            if(node !is JsonObject)return node
            val fields=node.mapValues{(_,value)->focus(value)}.toMutableMap()
            if(node["type"]?.jsonPrimitive?.content=="button") {
                val chosen=node["id"]?.jsonPrimitive?.content==selected
                fields["primary"]=JsonPrimitive(chosen)
                // Native icon buttons expand their labels on focus. Explicitly hide other labels as well.
                if(node["icon"]!=null && !chosen)fields["text"]=JsonPrimitive("")
            }
            return JsonObject(fields)
        }
        return Json.decodeFromJsonElement(Layout.serializer(),focus(Json.encodeToJsonElement(Layout.serializer(),layout!!)))
    }
}

/** A touch can arrive as both Select and a native click. Never apply it again on the next screen. */
internal class DisplayActivationGate {
    private var last:Long?=null
    fun accept(time:Long):Boolean {
        if(last?.let{time-it<350}==true)return false
        last=time
        return true
    }
}
