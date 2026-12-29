package com.thegaultfamily.openbotglasses

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.Base64

internal object VisionInput {
    private val kinds = setOf("image_url", "input_image")
    fun hasPhoto(row: JSONObject?): Boolean {
        val parts = row?.optJSONArray("content") ?: return false
        return (0 until parts.length()).any { parts.optJSONObject(it)?.optString("type") in kinds }
    }

    // Never resolve a remote URL or accept an image from a previous exchange.
    fun current(row: JSONObject): JSONObject? {
        val parts = row.optJSONArray("content") ?: return null
        var photo: JSONObject? = null
        var audio = false
        for (i in 0 until parts.length()) {
            val part = parts.getJSONObject(i)
            when (part.optString("type")) {
                "text", "input_text" -> Unit
                "input_audio" -> audio = true
                in kinds -> {
                    if (photo != null) throw Refused("Multiple images in one request.")
                    val raw = part.optJSONObject("image_url")?.optString("url") ?: (part.opt("image_url") as? String)
                        ?: throw Refused("Missing inline photo.")
                    val type = when (raw.substringBefore(',').lowercase()) {
                        "data:image/jpeg;base64", "data:image/jpg;base64" -> "jpeg"
                        "data:image/png;base64" -> "png"
                        else -> throw Refused("Expected an inline JPEG or PNG.")
                    }
                    val data = raw.substringAfter(',', "").replace("\r","").replace("\n","")
                    if (data.isEmpty()) throw Refused("Photo bytes missing.")
                    val bytes = try { Base64.getDecoder().decode(data) } catch (_: IllegalArgumentException) {
                        throw Refused("Invalid photo encoding.")
                    }
                    if (bytes.isEmpty()) throw Refused("Empty photo.")
                    photo = JSONObject().put("type","image_url").put("image_url",
                        JSONObject().put("url","data:image/$type;base64,$data"))
                }
                else -> throw Refused("Unsupported message content.")
            }
        }
        if (audio && photo == null) throw Refused("Unsupported input_audio. Use text transcription.")
        return photo
    }

    fun info(photo: JSONObject): String {
        val url = photo.getJSONObject("image_url").getString("url")
        val n = url.length - url.indexOf(',') - 1
        val bytes = n * 3 / 4 - if (url.endsWith("==")) 2 else if (url.endsWith("=")) 1 else 0
        return (if (url.startsWith("data:image/jpeg")) "JPEG" else "PNG") + " · $bytes bytes"
    }

    fun absent(messages: JSONArray): String {
        for (i in 0 until messages.length() - 1) {
            val row = messages.optJSONObject(i) ?: continue
            if (row.optString("role") != "system") continue
            val note = row.optString("content")
            if (note.contains("photo from the glasses did not arrive") || note.contains("but it did not arrive")) {
                return if (note.contains("camera killswitch")) "Visor reports missing photo and camera flag."
                else "Visor reports the photo did not arrive."
            }
            if (note.contains("The glasses' OCR read this text")) return "Visor supplied OCR without a photo."
        }
        if ((0 until messages.length() - 1).any { hasPhoto(messages.optJSONObject(it)) })
            return "Only a past photo arrived. It was not reused."
        return "No current image or camera tool from Visor."
    }

    fun content(query: String, photo: JSONObject): JSONArray =
        JSONArray().put(JSONObject().put("type","text").put("text",query)).put(photo)

    fun answer(result: JSONObject): String {
        if ((result.optJSONArray("tool_calls")?.length() ?: 0) > 0) return ""
        val value = when (val content = result.opt("content")) {
            is String -> content
            is JSONArray -> (0 until content.length()).mapNotNull { i ->
                content.optJSONObject(i)?.takeIf { it.optString("type") in setOf("text","output_text") }?.optString("text")
            }.joinToString("\n")
            else -> ""
        }
        val text = value.replace(Regex("(?is)<think>.*?</think>"),"").trim()
        return text.takeUnless { it.contains("<think", true) || it.contains("tool_call") || it.contains("](skill:") }.orEmpty()
    }

    fun failure(e: Exception): String = when {
        e is java.io.InterruptedIOException -> "Vision endpoint timed out."
        e is IOException && e.message.orEmpty().matches(Regex("HTTP [0-9]{3}")) -> "Vision endpoint returned " + e.message
        e is IOException -> "Could not reach vision endpoint."
        else -> "Invalid vision response."
    }
}
