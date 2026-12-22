package dev.aigw.core.provider.custom

import com.sun.net.httpserver.HttpServer
import dev.aigw.core.gateway.CustomProviderConfig
import dev.aigw.core.provider.AggregatedChatCall
import dev.aigw.core.provider.ProviderAccount
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CustomProviderStreamingRequiredTest {
    @Test
    fun `non streaming client is sent upstream as streaming then aggregated`() {
        var upstreamStream = false
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { exchange ->
            val request = exchange.requestBody.bufferedReader().use { it.readText() }
            upstreamStream = com.google.gson.JsonParser.parseString(request).asJsonObject
                .get("stream").asBoolean
            val body = "data: {\"id\":\"chatcmpl-test\",\"model\":\"m\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"hello\"},\"finish_reason\":null}]}\n\n" +
                "data: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n" +
                "data: [DONE]\n\n"
            val bytes = body.toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val provider = CustomProvider(CustomProviderConfig(
                key = "test", name = "test", baseUrl = "http://127.0.0.1:${server.address.port}/v1",
                apiKeys = listOf("sk-test"),
            ))
            val account = ProviderAccount("custom:test", "test", "test", CustomProvider.secretOf("sk-test"))
            val call = provider.openChat(account,
                """{"model":"m","stream":false,"messages":[{"role":"user","content":"hi"}]}""")
            assertTrue(upstreamStream, "custom upstream must receive stream:true")
            assertTrue(call is AggregatedChatCall, "non-streaming client must receive aggregated completion")
            assertTrue(call.aggregated.orEmpty().contains("hello"))
            assertEquals("chat.completion", com.google.gson.JsonParser.parseString(call.aggregated).asJsonObject
                .get("object").asString)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `streaming client still receives SSE stream`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/chat/completions") { exchange ->
            exchange.requestBody.close()
            val bytes = "data: {\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}\n\ndata: [DONE]\n\n".toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val provider = CustomProvider(CustomProviderConfig("test", "test",
                "http://127.0.0.1:${server.address.port}/v1", listOf("sk-test")))
            val account = ProviderAccount("custom:test", "test", "test", CustomProvider.secretOf("sk-test"))
            val call = provider.openChat(account,
                """{"model":"m","stream":true,"messages":[{"role":"user","content":"hi"}]}""")
            assertNotNull(call.stream)
            val response = call.stream!!.bufferedReader().use { it.readText() }
            assertTrue(response.contains("data:"))
        } finally {
            server.stop(0)
        }
    }
}
