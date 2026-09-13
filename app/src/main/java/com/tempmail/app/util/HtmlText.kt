package com.tempmail.app.util

/**
 * Minimal HTML -> text reduction used for list previews.
 *
 * This is intentionally *not* the sanitizer: previews only need readable text,
 * whereas rendering goes through [com.tempmail.app.mail.HtmlSanitizer] plus a
 * locked-down WebView. Kept in `util` so both the data layer and the mail layer
 * can use it without a package cycle.
 */
object HtmlText {

    private val SCRIPT_STYLE = Regex(
        "<(script|style)\\b[^>]*>[\\s\\S]*?</\\1>",
        RegexOption.IGNORE_CASE,
    )
    private val BLOCK_BREAK = Regex(
        "</?(p|div|br|tr|li|h[1-6]|table|blockquote)\\b[^>]*>",
        RegexOption.IGNORE_CASE,
    )
    private val TAG = Regex("<[^>]*>")
    private val ENTITY = Regex("&(#x?[0-9a-fA-F]+|[a-zA-Z]+);")

    /** Strips markup and decodes the common named/numeric entities. */
    fun toPlainText(html: String?): String {
        if (html.isNullOrBlank()) return ""
        var s = SCRIPT_STYLE.replace(html, " ")
        s = BLOCK_BREAK.replace(s, "\n")
        s = TAG.replace(s, "")
        s = decodeEntities(s)
        // Collapse runs of blank lines but preserve single line breaks.
        s = s.replace(Regex("[ \t\u00A0]+"), " ")
        s = s.replace(Regex("\n{3,}"), "\n\n")
        return s.trim()
    }

    fun decodeEntities(input: String): String =
        ENTITY.replace(input) { match ->
            decodeEntity(match.groupValues[1]) ?: match.value
        }

    private fun decodeEntity(body: String): String? = when {
        body.startsWith("#x", ignoreCase = true) ->
            body.drop(2).toIntOrNull(16)?.let { safeCodePoint(it) }
        body.startsWith("#") ->
            body.drop(1).toIntOrNull()?.let { safeCodePoint(it) }
        else -> NAMED[body.lowercase()]
    }

    private fun safeCodePoint(value: Int): String? {
        // Guard against invalid/negative code points from malformed entities.
        if (value <= 0 || value > 0x10FFFF) return null
        return runCatching { String(Character.toChars(value)) }.getOrNull()
    }

    private val NAMED: Map<String, String> = mapOf(
        "amp" to "&",
        "lt" to "<",
        "gt" to ">",
        "quot" to "\"",
        "apos" to "'",
        "nbsp" to " ",
        "ensp" to " ",
        "emsp" to " ",
        "thinsp" to " ",
        "zwnj" to "",
        "zwj" to "",
        "copy" to "©",
        "reg" to "®",
        "trade" to "™",
        "hellip" to "…",
        "mdash" to "—",
        "ndash" to "–",
        "lsquo" to "‘",
        "rsquo" to "’",
        "ldquo" to "“",
        "rdquo" to "”",
        "laquo" to "«",
        "raquo" to "»",
        "bull" to "•",
        "middot" to "·",
        "deg" to "°",
        "euro" to "€",
        "pound" to "£",
        "yen" to "¥",
        "cent" to "¢",
        "sect" to "§",
        "para" to "¶",
        "times" to "×",
        "divide" to "÷",
        "plusmn" to "±",
        "frac12" to "½",
        "frac14" to "¼",
        "frac34" to "¾",
        "sup2" to "²",
        "sup3" to "³",
        "micro" to "µ",
        "dagger" to "†",
    )
}
