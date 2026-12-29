package com.thegaultfamily.openbotglasses

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import java.io.ByteArrayOutputStream
import java.util.Base64
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal object VisionProbe {
    // Use a different number on each attempt. It appears only in the pixels.
    suspend fun test(settings: QuickSettings): Boolean = withContext(Dispatchers.Default) {
        val digits = Random.nextInt(1000, 10000).toString()
        val bitmap = Bitmap.createBitmap(600, 300, Bitmap.Config.ARGB_8888)
        val jpeg = try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.BLACK
                textSize = 168f
                typeface = Typeface.MONOSPACE
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText(digits, 300f, 150f - (brush.ascent() + brush.descent()) / 2, brush)
            val bytes = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, bytes))
            Base64.getEncoder().encodeToString(bytes.toByteArray())
        } finally { bitmap.recycle() }
        val part = JSONObject().put("type","image_url").put("image_url", JSONObject().put("url","data:image/jpeg;base64,$jpeg"))
        val input = VisionInput.content("Read the four digits shown in the picture.", part)
        val result = QuickModel(settings).run("Return exactly the digits you see, without other text.", input, null, true)
        VisionInput.answer(result).filter { it.isDigit() } == digits
    }
}
