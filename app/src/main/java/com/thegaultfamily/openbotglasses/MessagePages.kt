package com.thegaultfamily.openbotglasses

import android.graphics.Paint
import android.text.StaticLayout
import android.text.TextPaint

/** Visor renders body text at 28sp / 36sp on a 600×600 canvas. Leave room for the card padding and one action row. */
internal object MessagePages {
    fun split(text:String):List<String> {
        if(text.isEmpty())return listOf("")
        val paint=TextPaint(Paint.ANTI_ALIAS_FLAG).apply{textSize=28f}
        // Reserve width for differences between Android's font and the Display's Iris font.
        val layout=StaticLayout.Builder.obtain(text,0,text.length,paint,480).setIncludePad(false).build()
        return (0 until layout.lineCount step 7).map { first ->
            text.substring(layout.getLineStart(first),layout.getLineEnd(minOf(first+6,layout.lineCount-1)))
        }.filter{it.isNotEmpty()}.ifEmpty{listOf("")}
    }
}
