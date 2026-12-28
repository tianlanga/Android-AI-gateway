package dev.aigw.core.provider.custom

import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import dev.aigw.core.gateway.CustomProviderConfig
import dev.aigw.core.provider.ProviderAccount
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CustomStreamPolicyTest {
    @Test
    fun `old configs keep defaults and custom settings round trip`() {
        val config = CustomProviderConfig("t", "Test", "https://example.com", emptyList(), streamOnly = "YES", originator = "relay-a", keepBasePath = true)
        assertTrue(config.forceStream)
        assertEquals(config, CustomProviderConfig.fromJson(config.toJson()))
        val old = config.toJson().apply { remove("streamOnly"); remove("originator") }
        assertEquals("", CustomProviderConfig.fromJson(old)?.originator)
        assertFalse(requireNotNull(CustomProviderConfig.fromJson(old)).forceStream)
        assertFalse(config.copy(streamOnly = "no").forceStream)
        assertFalse(JsonParser.parseString(ResponsesAdapter.request("""{"stream":true}""")).asJsonObject["stream"].asBoolean)
    }

    @Test
    fun `both protocols force upstream SSE but respect downstream format`() {
        for (protocol in listOf("openai", "responses")) {
            for (streaming in listOf(false, true)) checkExchange(protocol, streaming)
        }
    }

    @Test
    fun `follow and buffer drive actual requests on both protocols`() {
        for (protocol in listOf("openai", "responses")) {
            for (client in listOf(true, false)) {
                checkExchange(protocol, client, "follow", client)
                checkExchange(protocol, client, "buffer", false)
                checkExchange(protocol, client, "", client && protocol != "responses")
            }
        }
    }

    @Test
    fun `convert nanoMuse fields and text arrays without leaking chat fields`() {
        val body = """{"model":"gpt-6.1-sol","max_completion_tokens":128,"parallel_tool_calls":true,
            "messages":[{"role":"system","content":[{"type":"text","text":"guide"}]},
            {"role":"user","content":"Hi!","tool_calls":null},
            {"role":"tool","tool_call_id":"c","content":[{"type":"text","text":"result"}]}]}"""
        val sent = JsonParser.parseString(ResponsesAdapter.request(body, true)).asJsonObject
        assertEquals("guide", sent["instructions"].asString)
        assertEquals(128, sent["max_output_tokens"].asInt)
        assertTrue(sent["parallel_tool_calls"].asBoolean)
        assertFalse(sent.has("messages") || sent.has("max_completion_tokens"))
        assertEquals("result", sent.getAsJsonArray("input")[1].asJsonObject["output"].asString)
    }

    private fun checkExchange(protocol: String, streaming: Boolean, policy: String = "streamOnly=yes", expected: Boolean = true) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val received = AtomicReference("")
        val header = AtomicReference<String?>()
        val responses = protocol == "responses"
        val prefix = if (streaming) "/relay" else "/v1"
        server.createContext(prefix + if (responses) "/responses" else "/chat/completions") { exchange ->
            header.set(exchange.requestHeaders.getFirst("originator"))
            received.set(exchange.requestBody.bufferedReader().use { it.readText() })
            val frames = if (responses) {
                listOf(
                    """{"type":"response.output_text.delta","delta":"hello"}""",
                    """{"type":"response.completed","response":{"status":"completed"}}""",
                )
            } else {
                listOf("""{"choices":[{"index":0,"delta":{"content":"hello"}}]}""", "[DONE]")
            }
            val bytes = if (!expected && responses) {
                """{"status":"completed","usage":null,"output":[{"type":"message","content":[{"type":"output_text","text":"hello"}]}]}""".toByteArray()
            } else if (!expected) {
                """{"object":"chat.completion","choices":[{"index":0,"message":{"role":"assistant","content":"hello"},"finish_reason":"stop"}]}""".toByteArray()
            } else frames.joinToString("") { "data: $it\n\n" }.toByteArray()
            exchange.responseHeaders.add("Content-Type", if (expected) "text/event-stream" else "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val config = CustomProviderConfig(
                "t", "Test", "http://127.0.0.1:${server.address.port}$prefix", listOf("key"), keepBasePath = streaming,
                protocol = protocol, streamOnly = policy, originator = if (streaming) "header.originator=relay-a" else "",
            )
            val account = ProviderAccount("custom:t", "u1", "Test", CustomProvider.secretOf("key"))
            val body = """{"model":"m","messages":[{"role":"system","content":"guide"},{"role":"user","content":"hi"}],"stream":$streaming}"""
            CustomProvider(config).openChat(account, body).use { call ->
                assertEquals(200, call.status, call.errorBody)
                assertEquals(if (streaming) "relay-a" else null, header.get())
                val sent = JsonParser.parseString(received.get()).asJsonObject
                assertTrue(sent["stream"].asJsonPrimitive.isBoolean)
                assertEquals(expected, sent["stream"].asBoolean)
                if (responses) assertEquals("guide", sent["instructions"].asString)
                if (streaming) {
                    val text = requireNotNull(call.stream).bufferedReader().use { it.readText() }
                    assertTrue(text.contains("hello") && text.contains("[DONE]"), text)
                    assertFalse(text.contains("response.output_text.delta"))
                } else {
                    val result = JsonParser.parseString(requireNotNull(call.aggregated)).asJsonObject
                    val message = result.getAsJsonArray("choices")[0].asJsonObject.getAsJsonObject("message")
                    assertEquals("hello", message["content"].asString)
                }
            }
        } finally {
            server.stop(0)
        }
    }
}
