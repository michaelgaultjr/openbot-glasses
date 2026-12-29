package com.thegaultfamily.openbotglasses

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

internal class AgentServer(
    private val agent: AgentSettings,
    private val status: (String) -> Unit = {},
    private val quick: QuickAssistant? = null,
    private val photo: (String) -> Unit = {},
    private val deliver: suspend (String, String, String, Draft?) -> Delivery
) : java.io.Closeable {
    private val socket = ServerSocket()
    private val slots = Semaphore(4)
    private val mutex = Mutex()
    private var previous = ByteArray(0)
    private var completed = 0L
    private var receipt = ""

    val port get() = socket.localPort
    fun bind() {
        socket.reuseAddress = true
        socket.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), agent.port), 8)
    }

    override fun close() = socket.close()

    suspend fun serve() = withContext(Dispatchers.IO) {
        try {
            while (isActive) {
                val peer = socket.accept()
                if (!slots.tryAcquire()) { peer.close(); continue }
                launch {
                    try { peer.use { handle(it) } }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* The local client disconnected or sent a malformed header. */ }
                    finally { slots.release() }
                }
            }
        } catch (e: SocketException) {
            if (!socket.isClosed) throw e
        } finally { close() }
    }

    private fun models() = JSONObject().put("object", "list").put("data", JSONArray().put(
        JSONObject().put("object", "model").put("id", agent.model).put("owned_by", "openbot")))

    internal suspend fun submit(body: JSONObject): String {
        require(body.getString("model") == agent.model)
        val message = MessagePolicy.compose(agent, body.getJSONArray("messages"))
        return dispatch(message, null).ifEmpty { "Sent." }
    }

    private suspend fun dispatch(message: String, draft: Draft?): String {
        require(message.length in 1..32000)
        return mutex.withLock {
            val hash = MessageDigest.getInstance("SHA-256").digest(message.toByteArray())
            if (hash.contentEquals(previous) && System.nanoTime() - completed < 5_000_000_000L)
                return@withLock receipt
            val accepted = try { deliver(agent.id, message, UUID.randomUUID().toString(), draft) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
            receipt = if (accepted != null) accepted.answer.orEmpty() else "I couldn’t confirm delivery. Check OpenBot before repeating."
            previous = hash
            completed = System.nanoTime()
            status(accepted?.status ?: "Unconfirmed")
            receipt
        }
    }

    private suspend fun handle(peer: Socket) {
        peer.soTimeout = 5000
        val input = BufferedInputStream(peer.getInputStream())
        var remaining = 16384
        fun line(): String {
            val s = StringBuilder()
            while (--remaining >= 0) {
                val c = input.read()
                require(c >= 0)
                if (c == 10) return s.toString().removeSuffix("\r")
                s.append(c.toChar())
            }
            error("Header too large")
        }
        fun send(code: Int, data: String, mime: String = "application/json") {
            val bytes = data.toByteArray()
            val reason = if (code == 200) "OK" else "Error"
            peer.getOutputStream().apply {
                write(("HTTP/1.1 $code $reason\r\nContent-Type: $mime; charset=utf-8\r\n" +
                    "Cache-Control: no-store\r\nConnection: close\r\nContent-Length: "+bytes.size+"\r\n\r\n").toByteArray())
                write(bytes)
                flush()
            }
        }
        fun reject(code: Int, message: String = "Request refused") {
            val error = JSONObject().put("message", message).put("type", "invalid_request_error")
            send(code, JSONObject().put("error", error).toString())
        }
        val request = line().split(' ')
        require(request.size == 3)
        val headers = mutableMapOf<String, String>()
        while (true) {
            val header = line()
            if (header.isEmpty()) break
            val name = header.substringBefore(':').lowercase()
            require(':' in header && name !in headers)
            headers[name] = header.substringAfter(':').trim()
        }
        if ("origin" in headers || headers["host"] !in setOf("127.0.0.1:$port", "localhost:$port")) return reject(403)
        if (!MessageDigest.isEqual(headers["authorization"].orEmpty().toByteArray(), "Bearer ".plus(agent.key).toByteArray()))
            return reject(401)
        if (request[0] == "GET" && request[1] == "/v1/models") return send(200, models().toString())
        if (request[0] != "POST" || request[1] != "/v1/chat/completions") return reject(404)
        if ("transfer-encoding" in headers || headers["content-type"]?.substringBefore(';')?.trim() != "application/json")
            return reject(415)
        val length = headers["content-length"]?.toIntOrNull() ?: return reject(411)
        if (length !in 1..8388608) {
            photo("Request exceeds 8 MiB. Try a new Visor conversation.")
            return reject(413, "Request exceeds 8 MiB")
        }
        val bytes = ByteArray(length)
        DataInputStream(input).readFully(bytes)
        val body = try { JSONObject(String(bytes, Charsets.UTF_8)) } catch (_: Exception) { return reject(400) }
        val answer = try {
            require(body.getString("model") == agent.model)
            if (quick == null && VisionInput.hasPhoto(body.optJSONArray("messages")?.let { it.optJSONObject(it.length()-1) })) {
                photo("Image received. Enable Quick response and choose a vision model.")
                throw Refused("Enable Quick response for image questions in Link.")
            }
            quick?.respond(body, ::dispatch) ?: VoiceReply(submit(body))
        }
            catch (e: CancellationException) { throw e }
            catch (e: Refused) { return reject(400, e.reason) }
            catch (_: Exception) { return reject(400, "Check the model and final user message.") }
        val stream = body.optBoolean("stream")
        val id = "chatcmpl-" + UUID.randomUUID()
        val created = System.currentTimeMillis() / 1000
        fun completion(end: Boolean): JSONObject {
            val msg = JSONObject()
            if (!end) {
                msg.put("role", "assistant").put("content", answer.words)
                answer.tool?.let { call ->
                    val wire = JSONObject(call.toString())
                    if (stream) wire.put("index", 0)
                    msg.put("tool_calls", JSONArray().put(wire))
                }
            }
            val choice = JSONObject().put("index", 0).put(if (stream) "delta" else "message", msg)
                .put("finish_reason", if (stream && !end) JSONObject.NULL else if (answer.tool != null) "tool_calls" else "stop")
            return JSONObject().put("id", id).put("created", created).put("model", agent.model)
                .put("object", if (stream) "chat.completion.chunk" else "chat.completion")
                .put("choices", JSONArray().put(choice))
        }
        if (stream) send(200, "data: " + completion(false) + "\n\ndata: " + completion(true) +
            "\n\ndata: [DONE]\n\n", "text/event-stream")
        else send(200, completion(false).toString())
    }
}
