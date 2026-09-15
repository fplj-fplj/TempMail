package com.tempmail.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests for the preview/plain-text reduction. */
class HtmlTextTest {

    @Test
    fun `strips tags and separates blocks with newlines`() {
        // Closing block tags become newlines, so two paragraphs are separated
        // rather than run together on one line. The message reports the actual
        // text so a mismatch is diagnosable from CI logs alone.
        val text = HtmlText.toPlainText("<p>Hello</p>\n\n<p>   world  </p>")
        assertEquals(
            "plain text mismatch: actual=<" + text.replace("\n", "\\n") + ">",
            "Hello\nworld",
            text,
        )
    }

    @Test
    fun `turns block boundaries into line breaks`() {
        val text = HtmlText.toPlainText("<div>line1</div><div>line2</div>")
        assertTrue(text.contains("line1"))
        assertTrue(text.contains("line2"))
        assertTrue(text.contains("\n"))
    }

    @Test
    fun `removes script and style content entirely`() {
        val text = HtmlText.toPlainText(
            "<style>body{color:red}</style><script>alert(1)</script><p>visible</p>",
        )
        assertEquals("visible", text)
    }

    @Test
    fun `decodes named entities`() {
        assertEquals("a & b < c > d", HtmlText.toPlainText("a &amp; b &lt; c &gt; d"))
        assertEquals("“quoted”", HtmlText.toPlainText("&ldquo;quoted&rdquo;"))
    }

    @Test
    fun `decodes numeric and hex entities`() {
        assertEquals("A", HtmlText.toPlainText("&#65;"))
        assertEquals("A", HtmlText.toPlainText("&#x41;"))
        assertEquals("验", HtmlText.toPlainText("&#x9A8C;"))
    }

    @Test
    fun `leaves unknown entities as-is`() {
        assertEquals("&notarealentity;", HtmlText.toPlainText("&notarealentity;"))
    }

    @Test
    fun `handles null and blank input`() {
        assertEquals("", HtmlText.toPlainText(null))
        assertEquals("", HtmlText.toPlainText(""))
        assertEquals("", HtmlText.toPlainText("   "))
    }

    @Test
    fun `does not crash on malformed markup`() {
        assertFalse(HtmlText.toPlainText("<p unclosed <b>text").isEmpty())
    }
}
