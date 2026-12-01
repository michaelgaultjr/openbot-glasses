package com.thegaultfamily.openbotglasses

import com.macedonga.visor.kit.protocol.*

internal fun responseLayout(name:String,meta:String,body:String,done:String,answer:String?=null)=Layout {
    padding=20;gap=10
    column {
        card=true;padding=16;gap=10
        text(name){style=LayoutStyle.HEADING;maxLines=1}
        text(meta){style=LayoutStyle.META;maxLines=1}
        text(body)
    }
    responseActions(done,answer)
}
