package dev.aigw.core.provider.custom

import com.sun.net.httpserver.HttpServer
import dev.aigw.core.gateway.CustomProviderConfig
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CustomProviderUserAgentTest {
    @Test
    fun `UA survives config round trip and old configs default empty`() {
        val config = CustomProviderConfig("test", "Test", "https://example.com", emptyList(), userAgent = "TestAgent/1.0")
        assertEquals(config, CustomProviderConfig.fromJson(config.toJson()))
        val old = config.toJson().apply { remove("userAgent") }
        assertEquals("", CustomProviderConfig.fromJson(old)?.userAgent)
    }

    @Test
    fun `model fetch sends custom UA and rejects header injection`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var received = ""
        var origin = ""
        server.createContext("/v1/models") { exchange ->
            origin = exchange.requestHeaders.getFirst("originator").orEmpty()
            received = exchange.requestHeaders.getFirst("User-Agent").orEmpty()
            val bytes = "{\"data\":[{\"id\":\"test-model\"}]}".toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}"
            assertEquals(listOf("test-model"), CustomProvider.fetchModels(url, "test-key", "TestAgent/1.0", "relay-b").models)
            assertEquals("TestAgent/1.0", received)
            assertEquals("relay-b", origin)
            assertTrue(CustomProvider.fetchModels(url, "test-key", originator = "bad\r\nInjected: yes").error.isNotEmpty())
            assertTrue(CustomProvider.fetchModels(url, "test-key", "bad\r\nInjected: yes").error.isNotEmpty())
        } finally {
            server.stop(0)
        }
    }
}
