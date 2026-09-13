package com.tempmail.app.mail

import com.tempmail.app.util.HtmlText

/**
 * Prepares untrusted mail HTML for display.
 *
 * Two independent layers of defence are used, because mail HTML is attacker
 * controlled:
 *
 *  1. this sanitizer, which removes active content and blocks remote loads;
 *  2. the WebView configuration in the detail screen (`javaScriptEnabled=false`,
 *     `blockNetworkLoads=true`, `allowFileAccess=false`, navigation blocked).
 *
 * Blocking remote resources (`http:`/`https:` images, stylesheets, fonts) is
 * deliberate: a tracking pixel leaks "this mail was opened" and the reader's IP
 * address to the sender. Inline `data:` URIs still render, and `cid:` references
 * are rewritten to data URIs by the MIME parser when the parts are available.
 */
object HtmlSanitizer {

    private val SCRIPT_LIKE = Regex(
        "<(script|iframe|object|embed|applet|frame|frameset|form|meta|link|base|style)\\b[^>]*>" +
            "[\\s\\S]*?</\\1\\s*>",
        RegexOption.IGNORE_CASE,
    )

    private val VOID_SCRIPT_LIKE = Regex(
        "<(script|iframe|object|embed|applet|frame|frameset|form|meta|link|base)\\b[^>]*/?>",
        RegexOption.IGNORE_CASE,
    )

    /** Inline event handlers: `onclick="..."`, `onerror='...'`, `onload=foo()`. */
    private val EVENT_HANDLER = Regex(
        "\\son[a-z]+\\s*=\\s*(\"[^\"]*\"|'[^']*'|[^\\s>]+)",
        RegexOption.IGNORE_CASE,
    )

    /** `javascript:` / `vbscript:` / `data:` in href (data: URLs can execute). */
    private val DANGEROUS_HREF = Regex(
        "(href|action)\\s*=\\s*(\"|')?\\s*(javascript|vbscript|data)\\s*:[^\"'>\\s]*(\"|')?",
        RegexOption.IGNORE_CASE,
    )

    /** Remote images and media are replaced by a neutral placeholder. */
    private val REMOTE_SRC = Regex(
        "\\ssrc\\s*=\\s*(\"|')?\\s*(https?:)?//[^\"'>\\s]*(\"|')?",
        RegexOption.IGNORE_CASE,
    )

    private val REMOTE_CSS_URL = Regex(
        "url\\(\\s*(\"|')?\\s*(https?:)?//[^)\"']*(\"|')?\\s*\\)",
        RegexOption.IGNORE_CASE,
    )

    /** Removes the whole `<style>` element including its content. */
    private val STYLE_ELEMENT = Regex(
        "<style\\b[^>]*>[\\s\\S]*?</style\\s*>",
        RegexOption.IGNORE_CASE,
    )

    /** Strips the `cid:` scheme from any src left behind. */
    private val CID_SRC = Regex(
        "\\ssrc\\s*=\\s*(\"|')?cid:[^\"'>\\s]*(\"|')?",
        RegexOption.IGNORE_CASE,
    )

    /**
     * Sanitizes [rawHtml]. Safe to call on plain text; it will simply be wrapped
     * in a `<pre>` block by [buildDocument] if no markup is detected.
     */
    fun sanitize(rawHtml: String?): String {
        if (rawHtml.isNullOrBlank()) return ""
        var html = rawHtml

        // Order matters: remove <style> before generic script-like handling so
        // that CSS is not left dangling, then strip active elements.
        html = STYLE_ELEMENT.replace(html, "")
        html = SCRIPT_LIKE.replace(html, "")
        html = VOID_SCRIPT_LIKE.replace(html, "")
        html = EVENT_HANDLER.replace(html, "")
        html = DANGEROUS_HREF.replace(html) { match ->
            val attribute = match.groupValues[1]
            "$attribute=\"#\""
        }
        html = CID_SRC.replace(html, "")
        html = REMOTE_CSS_URL.replace(html, "none")
        // Block remote loads but keep data: URIs (already-embedded content).
        html = REMOTE_SRC.replace(html) { match ->
            val quote = match.groupValues[1].ifBlank { "\"" }
            " src=$quote" + "about:blank" + quote
        }
        return html
    }

    /**
     * Wraps sanitized HTML in a full document with a viewport meta tag and CSS
     * that makes real-world mail readable on a phone: tables are forced to the
     * container width, images never overflow, and long URLs wrap instead of
     * creating horizontal scroll.
     */
    fun buildDocument(sanitizedHtml: String, darkTheme: Boolean): String {
        val body = if (looksLikeMarkup(sanitizedHtml)) {
            sanitizedHtml
        } else {
            "<pre class=\"plain\">${escapeHtml(sanitizedHtml)}</pre>"
        }

        val background = if (darkTheme) "#101418" else "#FFFFFF"
        val foreground = if (darkTheme) "#E3E3E3" else "#1A1A1A"
        val muted = if (darkTheme) "#9AA4AE" else "#667085"
        val link = if (darkTheme) "#7CB7F0" else "#0B5FA5"
        val quoteBg = if (darkTheme) "#1B2026" else "#F5F6F8"

        return """
            <!DOCTYPE html>
            <html><head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=3.0">
            <style>
              :root { color-scheme: ${if (darkTheme) "dark" else "light"}; }
              html, body {
                margin: 0; padding: 12px 14px;
                background: $background; color: $foreground;
                font-family: -apple-system, Roboto, "Noto Sans CJK SC", "Microsoft YaHei", sans-serif;
                font-size: 15px; line-height: 1.6;
                word-break: break-word; overflow-wrap: anywhere;
                -webkit-text-size-adjust: 100%;
              }
              img { max-width: 100%; height: auto; }
              table { display: block; max-width: 100%; overflow-x: auto; border-collapse: collapse; }
              td, th { max-width: 100%; }
              pre, code { white-space: pre-wrap; word-break: break-word;
                          font-family: ui-monospace, "SF Mono", Consolas, monospace; font-size: 13px; }
              pre.plain { margin: 0; }
              a { color: $link; }
              blockquote { margin: 8px 0; padding: 4px 12px; border-left: 3px solid $muted;
                           background: $quoteBg; color: $muted; }
              hr { border: none; border-top: 1px solid $muted; opacity: .4; margin: 16px 0; }
              h1, h2, h3 { line-height: 1.35; }
              /* Placeholder left where a remote image was blocked. */
              img[src="about:blank"] { display: inline-block; min-width: 40px; min-height: 16px;
                                       border: 1px dashed $muted; opacity: .5; }
            </style>
            </head><body>$body</body></html>
        """.trimIndent()
    }

    /** Convenience: sanitize and wrap in one call. */
    fun prepareForDisplay(rawHtml: String?, darkTheme: Boolean): String =
        buildDocument(sanitize(rawHtml), darkTheme)

    fun toPlainText(html: String?): String = HtmlText.toPlainText(html)

    private fun looksLikeMarkup(value: String): Boolean =
        Regex("<[a-zA-Z!/][^>]*>").containsMatchIn(value)

    private fun escapeHtml(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
}
