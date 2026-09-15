package com.tempmail.app.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Verification-code extraction tests.
 *
 * The expectations here mirror behaviour already proven in production by the
 * reference client for this backend, so a regression in the regexes is caught
 * rather than silently shipping wrong codes to the user.
 */
class CodeExtractorTest {

    @Test
    fun `extracts a code following the chinese label with a colon`() {
        assertEquals(
            "123456",
            CodeExtractor.extract("登录验证", "您的验证码是：123456，5分钟内有效。"),
        )
    }

    @Test
    fun `extracts a code following the chinese label without a separator`() {
        assertEquals("4567", CodeExtractor.extract(null, "验证码4567"))
    }

    @Test
    fun `extracts a code from the subject when the body lacks one`() {
        assertEquals("AB12CD", CodeExtractor.extract("验证码 AB12CD", "请查收"))
    }

    @Test
    fun `extracts an english verification code`() {
        assertEquals(
            "918273",
            CodeExtractor.extract("Sign in", "Your verification code is 918273"),
        )
    }

    @Test
    fun `extracts an otp with a colon`() {
        assertEquals("554433", CodeExtractor.extract("OTP", "OTP: 554433"))
    }

    @Test
    fun `extracts a passcode in mixed case and uppercases it`() {
        assertEquals("A1B2C3", CodeExtractor.extract(null, "passcode is a1b2c3"))
    }

    @Test
    fun `prefers a candidate containing a digit in the loose fallback`() {
        // The loose path runs because "verification" is present; "CODE" alone is
        // not a plausible code, so the digit-bearing token must win.
        val result = CodeExtractor.extract(
            "Verification",
            "VERIFICATION MESSAGE CODE 778899",
        )
        assertEquals("778899", result)
    }

    @Test
    fun `returns null when no code keyword is present`() {
        assertNull(
            CodeExtractor.extract(
                "Newsletter",
                "Here is our monthly newsletter with no codes in it at all.",
            ),
        )
    }

    @Test
    fun `returns null for a code-looking token without a keyword`() {
        // A bare 6-digit number must not be treated as a code, or every invoice
        // and order id would be surfaced as one.
        assertNull(CodeExtractor.extract("Order shipped", "Order 123456 has shipped."))
    }

    @Test
    fun `prefers the server side ai extraction when present`() {
        val metadata = """{"ai_extract":{"type":"auth_code","result":"246810"}}"""
        assertEquals(
            "246810",
            CodeExtractor.extract("Some subject", "no obvious code here", metadata),
        )
    }

    @Test
    fun `handles ai_extract encoded as a nested json string`() {
        val metadata = """{"ai_extract":"{\"type\":\"auth_code\",\"result\":\"135790\"}"}"""
        assertEquals("135790", CodeExtractor.extract(null, "body", metadata))
    }

    @Test
    fun `ignores an ai extraction of a different type`() {
        val metadata = """{"ai_extract":{"type":"link","result":"https://example.com"}}"""
        // Falls through to the regexes; no code keyword in the text means no code,
        // and the hostname in the AI result must not be mistaken for one.
        assertNull(CodeExtractor.extract("Hello", "nothing here", metadata))
    }

    @Test
    fun `tolerates malformed metadata json`() {
        assertEquals(
            "112233",
            CodeExtractor.extract(null, "验证码: 112233", "{not json"),
        )
    }

    @Test
    fun `handles empty inputs`() {
        assertNull(CodeExtractor.extract(null, null, null))
        assertNull(CodeExtractor.extract("", ""))
    }
}
