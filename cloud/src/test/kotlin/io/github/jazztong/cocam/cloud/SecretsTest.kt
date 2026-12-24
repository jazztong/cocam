package io.github.jazztong.cocam.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SecretsTest {
    @Test
    fun `hides what could sign someone in`() {
        val token = "eyJhbGciOiJSUzI1NiJ9abcdef.eyJzdWIiOiIxMjM0NTY3ODkwIn0.c2lnbmF0dXJl"
        for (text in listOf(
            "failed with $token", "Authorization: Bearer abc123", "authorization=Bearer abc123", """{"access_token":"abc123"}""",
            "https://auth.openai.com/authorize?state=abc123&code=abc123", "account 123e4567-e89b-12d3-a456-abc123abc123",
            "refresh_token=abc123", "signed in as abc123@example.com",
        )) {
            val shown = withoutSecrets(text)
            assertFalse(shown, "abc123" in shown || "eyJ" in shown || "c2ln" in shown)
        }
    }

    @Test
    fun `keeps what helps to find a fault`() {
        for (text in listOf(
            "400 model_not_supported_when_using_codex", "PORTRAIT (chosen) at 0.50, 0.78", "com.hihonor.camera:id/mode_switch_item_2",
            """{"error":{"code":"model_not_found","message":"no gpt-5.5"}}""", "area 0.00,0.13 to 1.00,0.73",
        )) assertEquals(text, withoutSecrets(text))
    }
}
