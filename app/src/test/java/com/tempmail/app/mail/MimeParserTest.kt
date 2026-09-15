package com.tempmail.app.mail

import com.tempmail.app.data.model.MailRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MIME parsing tests.
 *
 * These run on a plain JVM, which is why [MimeParser] deliberately avoids
 * `android.util.Base64` in favour of `java.util.Base64` — otherwise every
 * assertion here would throw "not mocked" instead of testing anything.
 */
class MimeParserTest {

    @Test
    fun `decodes base64 encoded word`() {
        // "测试邮件" as UTF-8 base64.
        val decoded = MimeParser.decodeMimeWords("=?UTF-8?B?5rWL6K+V6YKu5Lu2?=")
        assertEquals("测试邮件", decoded)
    }

    @Test
    fun `decodes quoted-printable encoded word with underscore as space`() {
        val decoded = MimeParser.decodeMimeWords("=?UTF-8?Q?Hello_World?=")
        assertEquals("Hello World", decoded)
    }

    @Test
    fun `decodes adjacent encoded words separated by whitespace`() {
        val decoded = MimeParser.decodeMimeWords(
            "=?UTF-8?B?5rWL6K+V?= =?UTF-8?B?6YKu5Lu2?=",
        )
        assertEquals("测试邮件", decoded)
    }

    @Test
    fun `leaves plain header text untouched`() {
        assertEquals("Your verification code", MimeParser.decodeMimeWords("Your verification code"))
    }

    @Test
    fun `splits a display name and address`() {
        val (name, address) = MimeParser.splitAddress("Alice <alice@example.org>")
        assertEquals("Alice", name)
        assertEquals("alice@example.org", address)
    }

    @Test
    fun `splits a quoted display name and decodes it`() {
        val (name, address) = MimeParser.splitAddress("\"=?UTF-8?B?5rWL6K+V?=\" <t@example.org>")
        assertEquals("测试", name)
        assertEquals("t@example.org", address)
    }

    @Test
    fun `handles a bare address with no display name`() {
        val (name, address) = MimeParser.splitAddress("bob@example.com")
        assertEquals("", name)
        assertEquals("bob@example.com", address)
    }

    @Test
    fun `decodes base64 body text`() {
        // "验证码是 123456"
        val bytes = MimeParser.decodeBase64("6aqM6K+B56CB5pivIDEyMzQ1Ng==")
        assertNotNull(bytes)
        assertEquals("验证码是 123456", String(bytes!!, Charsets.UTF_8))
    }

    @Test
    fun `decodes quoted-printable body text`() {
        val bytes = MimeParser.decodeQuotedPrintable("=E9=AA=8C=E8=AF=81=E7=A0=81")
        assertEquals("验证码", String(bytes, Charsets.UTF_8))
    }

    @Test
    fun `quoted-printable soft line breaks are removed`() {
        // "=" + CRLF is a continuation, so ABC remains one token.
        val bytes = MimeParser.decodeQuotedPrintable("AB=\r\nC")
        assertEquals("ABC", String(bytes, Charsets.UTF_8))
    }

    @Test
    fun `decodes gbk bytes`() {
        // Encode with the platform's GBK charset rather than hard-coded bytes, so
        // the test checks the decoder instead of a hand-written hex table.
        val gbk = "验证码".toByteArray(charset("GBK"))
        // Sanity: GBK must differ from UTF-8, otherwise this proves nothing.
        assertTrue(!gbk.contentEquals("验证码".toByteArray(Charsets.UTF_8)))
        assertEquals("验证码", MimeParser.decodeBytes(gbk, "gb2312"))
    }

    @Test
    fun `parses a multipart alternative mail and prefers html`() {
        val raw = buildString {
            append("From: Alice <alice@example.org>\r\n")
            append("To: bob@example.com\r\n")
            append("Subject: =?UTF-8?B?5rWL6K+V?=\r\n")
            append("Date: Wed, 01 Jan 2026 10:00:00 +0000\r\n")
            append("MIME-Version: 1.0\r\n")
            append("Content-Type: multipart/alternative; boundary=\"BOUND\"\r\n")
            append("\r\n")
            append("--BOUND\r\n")
            append("Content-Type: text/plain; charset=utf-8\r\n")
            append("\r\n")
            append("plain body 123456\r\n")
            append("--BOUND\r\n")
            append("Content-Type: text/html; charset=utf-8\r\n")
            append("\r\n")
            append("<html><body><b>html body</b></body></html>\r\n")
            append("--BOUND--\r\n")
        }

        val message = MimeParser.parse(
            MailRow(id = 7, raw = raw, createdAt = "2026-01-01 10:00:00"),
        )

        assertEquals(7L, message.id)
        assertEquals("测试", message.subject)
        assertEquals("Alice", message.fromName)
        assertEquals("alice@example.org", message.fromAddress)
        assertTrue("expected HTML body, got: ${message.html}", message.html.contains("html body"))
        assertTrue(message.parsedLocally)
    }

    @Test
    fun `falls back to the plain text part when no html exists`() {
        val raw = buildString {
            append("From: a@b.c\r\n")
            append("Subject: Code\r\n")
            append("Content-Type: text/plain; charset=utf-8\r\n")
            append("Content-Transfer-Encoding: quoted-printable\r\n")
            append("\r\n")
            append("Your code is 654321\r\n")
        }

        val message = MimeParser.parse(MailRow(id = 1, raw = raw))
        assertTrue(message.text.contains("654321"))
        assertEquals("654321", message.code)
    }

    @Test
    fun `lists attachments from a multipart mixed mail`() {
        val raw = buildString {
            append("From: a@b.c\r\n")
            append("Subject: With attachment\r\n")
            append("Content-Type: multipart/mixed; boundary=\"MIX\"\r\n")
            append("\r\n")
            append("--MIX\r\n")
            append("Content-Type: text/plain; charset=utf-8\r\n")
            append("\r\n")
            append("see attached\r\n")
            append("--MIX\r\n")
            append("Content-Type: application/pdf; name=\"report.pdf\"\r\n")
            append("Content-Disposition: attachment; filename=\"report.pdf\"\r\n")
            append("Content-Transfer-Encoding: base64\r\n")
            append("\r\n")
            append("JVBERi0xLjQK\r\n")
            append("--MIX--\r\n")
        }

        val message = MimeParser.parse(MailRow(id = 3, raw = raw))
        assertEquals(1, message.attachments.size)
        assertEquals("report.pdf", message.attachments.first().filename)
        assertEquals("application/pdf", message.attachments.first().mimeType)
        assertTrue(message.attachments.first().sizeBytes > 0)
    }

    @Test
    fun `uses the server parsed projection when raw is absent`() {
        val row = MailRow(
            id = 11,
            subject = "Your verification code",
            text = "Your verification code is 987654",
            html = "<p>987654</p>",
            sender = "Service <no-reply@example.com>",
            to = "me@example.com",
        )

        val message = MimeParser.parse(row)

        assertEquals(11L, message.id)
        assertEquals("Service", message.fromName)
        assertEquals("no-reply@example.com", message.fromAddress)
        assertEquals("987654", message.code)
        // Server-parsed rows are not flagged as locally parsed.
        assertTrue(!message.parsedLocally)
    }

    @Test
    fun `handles crlf and bare lf header separators identically`() {
        val crlf = "From: a@b.c\r\n\r\nbody text"
        val lf = "From: a@b.c\n\nbody text"

        val messageCrlf = MimeParser.parse(MailRow(id = 1, raw = crlf))
        val messageLf = MimeParser.parse(MailRow(id = 1, raw = lf))

        assertTrue(messageCrlf.text.contains("body text"))
        assertTrue(messageLf.text.contains("body text"))
    }
}
