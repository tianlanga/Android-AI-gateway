package dev.aigw.core.provider

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CredentialBatchTest {
    @Test
    fun txtPreservesLiteralLinesAndSkipsDuplicates() {
        val text = "\uFEFF[opaque-token]\r\n  key-b  \n\nkey-b\rkey-c"
        val parsed = CredentialBatch.parse("cline", text, onePerLine = true)
        assertEquals(CredentialBatch.Parsed(listOf("[opaque-token]", "key-b", "key-c"), 1), parsed)
    }

    @Test
    fun csvOnlyReadsTokenColumn() {
        val csv = "\uFEFF序号,密码,备注,Access Token\r\n1,unused,\"note, quoted\",sample-a\r\n2,unused,,\r\n3,unused,,sample-a\r\n4,unused,,sample-b"
        assertEquals(CredentialBatch.Parsed(listOf("sample-a", "sample-b"), 2), CredentialBatch.parse("raccoon", csv))
    }

    @Test
    fun jsonListsAndCallbackLines() {
        assertEquals(listOf("""{"apiKey":"test"}""", "key"), CredentialBatch.parse("cline", """[{"apiKey":"test"},"key"]""").entries)
        val callback = "http://127.0.0.1/callback?authorization_code=example"
        assertEquals(listOf(callback), CredentialBatch.parse("raccoon", "$callback\n$callback").entries)
        assertFailsWith<IllegalArgumentException> { CredentialBatch.parse("cline", (1..101).joinToString("\n")) }
    }
}
