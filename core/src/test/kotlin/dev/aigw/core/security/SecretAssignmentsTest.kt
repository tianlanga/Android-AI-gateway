package dev.aigw.core.security

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SecretAssignmentsTest {
    @Test
    fun `environment assignments bearer headers and structured fields mask opaque credentials`() {
        val body = """{"messages":[{"role":"tool","content":"export OTHER_API_KEY='sample with spaces'\nAuthorization: Bearer opaque.example"}],"metadata":{"password":"arbitrary-value"},"extra":["BUILD_PAT=opaque-pat"]}"""
        val redactor = PrivacyRedactor()
        val (safe, session) = redactor.redactOpenAiBody(body, true)
        for (value in listOf("sample with spaces", "opaque.example", "arbitrary-value", "opaque-pat")) {
            assertFalse(safe.contains(value))
            assertFalse(session.restore(safe).contains(value))
        }
        assertTrue(safe.contains("OTHER_API_KEY"))
        assertEquals(body, redactor.redactOpenAiBody(body, false).first)
        assertEquals("PORT=8080", redactor.redactPlainText("PORT=8080"))
    }
}
