package dev.aigw.core.gateway

import com.google.gson.JsonParser
import dev.aigw.core.InMemoryKeyValueStore
import dev.aigw.core.protocol.ResponsesInput
import dev.aigw.core.protocol.ResponsesOutput
import dev.aigw.core.provider.AggregatedChatCall
import dev.aigw.core.provider.AuthKind
import dev.aigw.core.provider.ChatCall
import dev.aigw.core.provider.ErrorKind
import dev.aigw.core.provider.Provider
import dev.aigw.core.provider.ProviderAccount
import dev.aigw.core.provider.ProviderModelCatalogView
import dev.aigw.core.provider.StreamingChatCall
import dev.aigw.core.provider.UpstreamError
import java.net.HttpURLConnection
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ResponsesEndpointTest {
    private val fake = object : Provider {
        override val id = "fixture"
        override val displayName = id
        override val authKind = AuthKind.NONE
        override fun listModels(account: ProviderAccount?) = ProviderModelCatalogView(emptyList(), false, "")
        override fun resolveModel(requested: String) = requested
        override fun classify(status: Int, body: String) = UpstreamError(ErrorKind.CLIENT, body)
        override fun openChat(account: ProviderAccount, openAiBody: String): ChatCall {
            val body = JsonParser.parseString(openAiBody).asJsonObject
            val reply = """{"choices":[{"message":{"content":"hello"},"finish_reason":"stop"}],"usage":{"prompt_tokens":3,"completion_tokens":1}}"""
            if (body.get("model").asString == "sse") {
                val sse = "data: " + """{"choices":[{"delta":{"content":"he"}}]}""" + "\n\ndata: " +
                    """{"choices":[{"delta":{"content":"llo"},"finish_reason":"stop"}]}""" + "\n\ndata: [DONE]\n\n"
                return StreamingChatCall(200, sse.byteInputStream())
            }
            return AggregatedChatCall(200, reply)
        }
    }

    @Test
    fun `responses over real HTTP accepts JSON and both stream paths and enforces auth`() {
        val engine = GatewayEngine(InMemoryKeyValueStore())
        engine.registry.register(fake)
        engine.pool.upsert(ProviderAccount(fake.id, "u", "fixture", "{}"))
        engine.updateSettings(engine.settings().copy(apiKey = "fixture-local-only", allowNoKey = false))
        val server = GatewayHttpServer(engine, "127.0.0.1", 0)
        server.start(0, true)
        fun post(body: String, expected: Int = 200, auth: Boolean = true): String {
            val conn = URL("http://127.0.0.1:${server.listeningPort}/v1/responses").openConnection() as HttpURLConnection
            conn.readTimeout = 8_000
            conn.doOutput = true
            conn.requestMethod = "POST"
            conn.setRequestProperty("Content-Type", "application/json")
            if (auth) conn.setRequestProperty("Authorization", "Bearer fixture-local-only")
            try {
                conn.outputStream.use { it.write(body.toByteArray()) }
                val code = conn.responseCode
                val response = (if (code >= 400) conn.errorStream else conn.inputStream).bufferedReader().use { it.readText() }
                assertEquals(expected, code, response)
                return response
            } finally { conn.disconnect() }
        }
        try {
            val body = """{"input":"hi","model":"fixture/plain"}"""
            post(body, 401, false)
            post("""{"model":"fixture/plain","previous_response_id":"resp_x","input":"ok"}""", 400)
            val result = JsonParser.parseString(post(body)).asJsonObject
            assertEquals("response", result.get("object").asString)
            assertEquals("completed", result.get("status").asString)
            assertEquals(4, result.getAsJsonObject("usage").get("total_tokens").asInt)
            for (model in listOf("plain", "sse")) {
                val stream = post("""{"stream":true,"input":[{"role":"user","content":[{"type":"input_text","text":"hello"}]}],"model":"fixture/$model"}""")
                assertTrue(stream.contains("event: response.output_text.delta"), stream)
                assertEquals(1, stream.lines().count { it == "event: response.completed" })
                assertTrue(stream.contains("hello"))
                assertFalse(stream.contains("[DONE]"))
            }
        } finally { server.stop() }
    }

    @Test
    fun `function call output and streaming tool arguments retain call ids`() {
        val request = ResponsesInput.convert("""{"model":"fixture/plain","instructions":"system text","input":[{"type":"function_call","name":"lookup","call_id":"c1","arguments":"{}"},{"type":"function_call_output","call_id":"c1","output":"yes"}],"tools":[{"type":"function","name":"lookup","parameters":{"type":"object"}}]}""")
        val messages = JsonParser.parseString(request).asJsonObject.getAsJsonArray("messages")
        assertEquals("system", messages[0].asJsonObject.get("role").asString)
        assertEquals("c1", messages[2].asJsonObject.get("tool_call_id").asString)
        val events = ResponsesOutput("fixture/plain")
        events.translate("""data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"c1","function":{"name":"lookup","arguments":"{"}}]}}]}""")
        events.translate("""data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"}"}}]}}]}""")
        val end = events.finish()
        assertTrue(end.contains("\"call_id\":\"c1\""))
        assertTrue(end.contains("\"arguments\":\"{}\""))
        assertEquals("", events.finish())
    }
}
