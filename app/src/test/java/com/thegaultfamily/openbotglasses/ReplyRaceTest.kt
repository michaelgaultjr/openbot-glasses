package com.thegaultfamily.openbotglasses

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReplyRaceTest {
    private fun receipt() = JSONObject("""{"messageId":"msg","deliveries":[{"recipientAgentId":"other","id":"wrong"},{"recipientAgentId":"echo","id":"right"}]}""")

    @Test fun fastEchoAvoidsLocalInference() = runBlocking {
        var calls = 0
        val result = raceReply(3000, 500, { calls++; "On it." }, { receipt() }) { _, _ ->
            Delivery("Meeting at four.", "Reply received")
        }
        assertEquals("Meeting at four.", result.answer)
        assertEquals(0, calls)
    }

    @Test fun localWinsAfterHeadStartWithoutResending() = runBlocking {
        var sends = 0
        val start = System.nanoTime()
        val result = raceReply(2500, 100, { "I'll check." }, { sends++; receipt() }) { _, _ -> awaitCancellation() }
        assertEquals("I'll check.", result.answer)
        assertEquals(1, sends)
        assertTrue((System.nanoTime() - start) / 1000000 >= 90)
    }

    @Test fun echoWinsDuringGenerationAndCancelsDraft() = runBlocking {
        val started = CompletableDeferred<Unit>()
        var cancelled = false
        val result = raceReply(2000, 10, {
            started.complete(Unit)
            try { awaitCancellation() } finally { cancelled = true }
        }, { receipt() }) { _, _ ->
            started.await()
            Delivery("Actual reply", "Reply received")
        }
        assertEquals("Actual reply", result.answer)
        assertTrue(cancelled)
    }

    @Test fun timeoutAndMissingAcceptance() = runBlocking {
        val result = raceReply(120, 10, { awaitCancellation() }, { receipt() }) { _, _ -> awaitCancellation() }
        assertNull(result.answer)
        assertTrue(result.status.contains("Window elapsed"))
        val failed = runCatching {
            raceReply(500, 0, { "On it." }, { delay(40); JSONObject() }) { _, _ -> error("No receipt") }
        }
        assertTrue(failed.isFailure)
    }

    @Test fun bridgeOnlyReadsTheMatchingDelivery() = runBlocking {
        val host = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val calls = AtomicInteger()
        host.createContext("/v1/agents/echo/deliveries/right") { exchange ->
            val valid = exchange.requestMethod == "GET" && exchange.requestHeaders.getFirst("Authorization") == "Bearer separate"
            val result = when (calls.incrementAndGet()) {
                1 -> """{"id":"right","status":"running","answer":"premature"}"""
                2 -> """{"id":"right","status":"completed","answer":"correct"}"""
                else -> """{"id":"wrong","status":"completed","answer":"unrelated"}"""
            }
            exchange.sendResponseHeaders(if (valid) 200 else 403, result.length.toLong())
            exchange.responseBody.use { it.write(result.toByteArray()) }
        }
        host.start()
        try {
            val bridge = ReplyBridge("http://127.0.0.1:" + host.address.port,"separate")
            assertEquals("correct", bridge.awaitReply("echo", receipt(), 2500).answer)
            assertNull(bridge.awaitReply("echo", receipt(), 2500).answer)
            assertNull(bridge.awaitReply("absent", receipt(), 2500).answer)
            assertEquals(3, calls.get())
        } finally { host.stop(0) }
    }

    @Test fun visualContextBeforeRace() = runBlocking {
        val agent = AgentSettings("echo","Echo",18788,quick = true,windowMs = 3000,leadMs = 350)
        val events = mutableListOf<String>()
        val quick = QuickAssistant(agent, QuickSettings()) { _,_,_,picture ->
            events.add(if (picture) "vision" else "draft")
            JSONObject().put("content", if (picture) "Part 123" else "On it.")
        }
        val body = JSONObject("""{"messages":[{"role":"user","content":[{"type":"text","text":"What am I looking at?"},{"type":"image_url","image_url":{"url":"data:image/jpeg;base64,QUJD"}}]}]}""")
        val reply = quick.respond(body) { text, draft ->
            assertTrue(text.contains("Part 123"))
            events.add("send")
            checkNotNull(draft).invoke()
        }
        assertEquals(listOf("vision","send","draft"),events)
        assertEquals("On it.",reply.words)
    }
}
