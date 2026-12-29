package com.thegaultfamily.openbotglasses

import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.selects.select
import okhttp3.*
import org.json.JSONObject

// Cancel the actual network read when the window expires or the other model wins.
internal suspend fun Call.readTextAsync(): String = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWith(Result.failure(e))
        }
        override fun onResponse(call: Call, response: Response) {
            continuation.resumeWith(runCatching {
                response.use {
                    if (!it.isSuccessful) throw IOException("HTTP " + it.code)
                    it.body!!.string()
                }
            })
        }
    })
}

internal data class Delivery(val answer: String? = null, val status: String = "Accepted")

internal typealias Draft = suspend () -> String
internal typealias Dispatch = suspend (String, Draft?) -> String

// Never cancel the send to OpenBot. Only the draft and the read-only lookup compete.
internal suspend fun raceReply(
    windowMs: Int, leadMs: Int, draft: Draft?,
    send: suspend () -> JSONObject, read: suspend (JSONObject, Long) -> Delivery
): Delivery = coroutineScope {
    val started = System.nanoTime()
    fun elapsed() = (System.nanoTime() - started) / 1_000_000L
    val quick = if (draft != null && leadMs < windowMs) async {
        delay((leadMs - elapsed()).coerceAtLeast(0L))
        try { draft() } catch (e: CancellationException) { throw e } catch (_: Exception) { "On it." }
    } else null
    try {
        val receipt = send()
        val marker = receipt.opt("messageId") as? String
        require(!marker.isNullOrBlank() && !marker.equals("null", true))
        if (windowMs == 0) return@coroutineScope Delivery()
        val remaining = windowMs - elapsed()
        val winner = withTimeoutOrNull(remaining) {
            val echo = async { read(receipt, remaining) }
            try {
                select<Delivery> {
                    if (quick != null) quick.onAwait { Delivery(it, "Quick reply") }
                    echo.onAwait { result ->
                        if (result.answer != null || quick == null) result
                        else result.copy(answer = quick.await())
                    }
                }
            } finally { echo.cancel() }
        } ?: Delivery(status = "Window elapsed")
        winner.copy(status = winner.status + " · " + elapsed() + " ms")
    } finally { quick?.cancel() }
}

internal class ReplyBridge(private val url: String, private val key: String) {
    companion object {
        private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(10, TimeUnit.SECONDS).build()
        private val segment = Regex("[A-Za-z0-9_:-][A-Za-z0-9_.:-]{0,255}")
        fun validate(url: String, key: String) {
            try {
                OpenBotClient.validate(url)
                require(URI(url).path.orEmpty().trim('/').isEmpty() && key.isNotBlank())
            } catch (_: Exception) { throw SetupError("Enter a bridge base URL and token below, or set the window to zero.") }
        }
    }
    init { validate(url, key) }

    suspend fun awaitReply(agent: String, receipt: JSONObject, budgetMs: Long): Delivery {
        if (budgetMs <= 0) return Delivery(status = "Window elapsed")
        val rows = receipt.optJSONArray("deliveries") ?: return Delivery(status = "No delivery ID")
        val row = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
            .singleOrNull { it.optString("recipientAgentId") == agent } ?: return Delivery(status = "No matching delivery")
        val id = row.opt("id") as? String ?: return Delivery(status = "No delivery ID")
        if (!segment.matches(agent) || !segment.matches(id)) return Delivery(status = "Invalid delivery ID")
        return try {
            withTimeoutOrNull(budgetMs) { poll(agent, id) } ?: Delivery(status = "Window elapsed")
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { Delivery(status = "Check reply bridge") }
    }

    private suspend fun poll(agent: String, id: String): Delivery {
        val request = Request.Builder().url(url.trimEnd('/') + "/v1/agents/$agent/deliveries/$id")
            .header("Authorization", "Bearer $key").get().build()
        while (true) {
            val result = JSONObject(http.newCall(request).readTextAsync())
            if (result.optString("id") != id) return Delivery(status = "Mismatched delivery")
            when (result.optString("status")) {
                "queued", "starting", "running" -> delay(125)
                "completed" -> {
                    val answer = (result.opt("answer") as? String)?.trim()
                    if (answer.isNullOrEmpty()) return Delivery(status = "No text reply")
                    return Delivery(answer, "Reply received")
                }
                "failed", "cancelled", "interrupted" -> return Delivery("OpenBot couldn't finish that request.", "Agent stopped")
                else -> return Delivery(status = "Unexpected bridge result")
            }
        }
    }
}
