package com.tempmail.app.mail

import com.tempmail.app.data.model.AttachmentInfo
import com.tempmail.app.data.model.MailRow
import com.tempmail.app.data.model.Message
import com.tempmail.app.util.HtmlText
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.Base64

/**
 * A local MIME parser for `/api/mails` and `/admin/mails`.
 *
 * The backend exposes two mail shapes: a server-parsed projection
 * (`/api/parsed_mails`) and the raw RFC822 source (`/api/mails`). The parsed
 * endpoints were added late, so a self-hosted deployment may not have them; this
 * parser is the fallback and is also what the admin mail browser uses, because
 * `/admin/mails` only ever returns raw source.
 *
 * It is deliberately a focused implementation of the parts that matter for
 * reading mail — headers, MIME word decoding, multipart walking, charset
 * handling, quoted-printable/base64 bodies, and attachment metadata — rather
 * than a complete RFC 5322 implementation. Anything it cannot understand
 * degrades to displaying the raw text.
 */
object MimeParser {

    // ---- public API -------------------------------------------------------

    /** Parses a raw mail row into the UI model. Never throws. */
    fun parse(row: MailRow): Message = runCatching { parseInternal(row) }
        .getOrElse { error ->
            // Last resort: show whatever the server gave us, in text form.
            Message(
                id = row.id,
                fromAddress = row.source.orEmpty(),
                subject = HtmlText.toPlainText(row.subject),
                text = row.text.orEmpty().ifBlank { row.raw.orEmpty().take(MAX_FALLBACK_CHARS) },
                html = row.html.orEmpty(),
                createdAtRaw = row.createdAt.orEmpty(),
                parsedLocally = true,
                code = CodeExtractor.extract(row.subject, row.text, row.metadata),
            )
        }

    // ---- implementation ---------------------------------------------------

    private const val MAX_FALLBACK_CHARS = 20_000

    private fun parseInternal(row: MailRow): Message {
        // If the server already parsed it, only fill in what is missing.
        val serverParsed = !row.subject.isNullOrBlank() ||
            !row.text.isNullOrBlank() ||
            !row.html.isNullOrBlank() ||
            !row.sender.isNullOrBlank()

        if (serverParsed && row.raw.isNullOrBlank()) {
            return fromServerParsed(row)
        }

        // Raw source may live in `raw` or, on some revisions, `source`.
        val raw = row.raw?.takeIf { it.isNotBlank() }
            ?: row.source?.takeIf { looksLikeMime(it) }
        if (raw.isNullOrBlank()) {
            return if (serverParsed) fromServerParsed(row) else fromServerParsed(row)
        }

        val part = MimeReader(raw).parseMessage()
        val bodyPart = part.findBodyPart()

        val htmlRaw = bodyPart?.takeIf { it.isHtml }?.decodedText().orEmpty()
        val textRaw = bodyPart?.takeIf { !it.isHtml }?.decodedText().orEmpty()
            .ifBlank { part.findAllTextParts().joinToString("\n") }

        // A multipart/alternative may keep HTML and text in separate branches.
        val html = htmlRaw.ifBlank {
            part.findAllParts().firstOrNull { it.isHtml }?.decodedText().orEmpty()
        }
        val text = textRaw.ifBlank {
            if (html.isNotBlank()) HtmlText.toPlainText(html) else ""
        }

        val from = part.header("from")
        val (fromName, fromAddress) = splitAddress(from)
        val subject = decodeMimeWords(part.header("subject"))

        val attachments = part.findAllParts()
            .filter { it.isAttachment }
            .map {
                AttachmentInfo(
                    filename = decodeMimeWords(it.filename()) ?: "",
                    mimeType = it.contentType,
                    sizeBytes = it.estimatedSize(),
                )
            }

        return Message(
            id = row.id,
            fromName = fromName,
            fromAddress = fromAddress.ifBlank { row.source.orEmpty() },
            toAddress = splitAddress(part.header("to")).second.ifBlank { row.address.orEmpty() },
            subject = subject.ifBlank { HtmlText.toPlainText(row.subject).ifBlank { "(无主题)" } },
            text = text,
            html = html,
            createdAtRaw = part.header("date")?.takeIf { it.isNotBlank() } ?: row.createdAt.orEmpty(),
            attachments = attachments,
            code = CodeExtractor.extract(subject, text.ifBlank { HtmlText.toPlainText(html) }, row.metadata),
            parsedLocally = true,
        )
    }

    private fun fromServerParsed(row: MailRow): Message {
        val (fromName, fromAddress) = splitAddress(row.sender)
        val html = row.html.orEmpty()
        val text = row.text.orEmpty().ifBlank {
            if (html.isNotBlank()) HtmlText.toPlainText(html) else ""
        }
        return Message(
            id = row.id,
            fromName = fromName,
            fromAddress = fromAddress.ifBlank { row.source.orEmpty() },
            toAddress = row.to.orEmpty().ifBlank { row.address.orEmpty() },
            subject = row.subject.orEmpty().ifBlank { "(无主题)" },
            text = text,
            html = html,
            createdAtRaw = row.createdAt.orEmpty(),
            attachments = row.attachmentsOrEmpty.map {
                AttachmentInfo(
                    filename = it.filename.orEmpty(),
                    mimeType = it.mimeType.orEmpty(),
                    sizeBytes = it.size ?: 0L,
                )
            },
            code = CodeExtractor.extract(row.subject, text, row.metadata),
            parsedLocally = false,
        )
    }

    private fun looksLikeMime(value: String): Boolean {
        val head = value.take(2000)
        return HEADER_HINT.containsMatchIn(head)
    }

    private val HEADER_HINT = Regex(
        "^(from|subject|to|date|content-type|mime-version|received|return-path)\\s*:",
        setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE),
    )

    // ---- header value decoding -------------------------------------------

    /** Decodes RFC 2047 encoded words: `=?UTF-8?B?...?=` / `=?gb2312?Q?...?=`. */
    fun decodeMimeWords(value: String?): String {
        if (value.isNullOrBlank()) return ""
        val normalized = value.replace(Regex("\\?=\\s+=\\?"), "?==?")
        return MIME_WORD.replace(normalized) { match ->
            val charsetName = match.groupValues[1].ifBlank { "UTF-8" }
            val encoding = match.groupValues[2].uppercase()
            val payload = match.groupValues[3]
            runCatching {
                val bytes = when (encoding) {
                    "B" -> decodeBase64(payload) ?: return@runCatching payload
                    "Q" -> decodeQuotedPrintable(payload.replace('_', ' '))
                    else -> return@runCatching payload
                }
                decodeBytes(bytes, charsetName)
            }.getOrDefault(payload)
        }.trim()
    }

    private val MIME_WORD = Regex("=\\?([^?]+)\\?([BbQq])\\?([^?]*)\\?=")

    /** Splits `Name <a@b.c>` or a bare address into (name, address). */
    fun splitAddress(value: String?): Pair<String, String> {
        if (value.isNullOrBlank()) return "" to ""
        val trimmed = value.trim()
        val angled = ANGLE_ADDRESS.find(trimmed)
        if (angled != null) {
            val address = angled.groupValues[1].trim()
            val name = decodeMimeWords(
                trimmed.substring(0, angled.range.first)
                    .trim()
                    .trimEnd(',')
                    .trim()
                    .trim('"', '\''),
            )
            return name to address
        }
        return "" to decodeMimeWords(trimmed)
    }

    private val ANGLE_ADDRESS = Regex("<([^>]+)>")

    // ---- byte-level helpers ----------------------------------------------

    /**
     * Decodes Base64 tolerantly: mail bodies are frequently wrapped across
     * lines and may carry stray whitespace. `java.util.Base64` (available since
     * API 26) is used rather than `android.util.Base64` so that this parser is
     * also exercisable by plain JVM unit tests.
     */
    fun decodeBase64(value: String): ByteArray? {
        val cleaned = value.filterNot { it.isWhitespace() }
        if (cleaned.isEmpty()) return ByteArray(0)
        val padded = when (cleaned.length % 4) {
            2 -> "$cleaned=="
            3 -> "$cleaned="
            0 -> cleaned
            else -> cleaned.dropLast(cleaned.length % 4)
        }
        return runCatching { Base64.getMimeDecoder().decode(padded) }
            .recoverCatching { Base64.getDecoder().decode(padded) }
            .getOrNull()
    }

    /** Decodes quoted-printable using the platform codec, with a manual fallback. */
    fun decodeQuotedPrintable(value: String): ByteArray {
        // Soft line breaks: "=\r\n" and "=\n" are continuations, not content.
        val softJoined = value
            .replace(Regex("=\\r\\n"), "")
            .replace(Regex("=\\n"), "")
            .replace(Regex("=\\r"), "")

        if (softJoined.isEmpty()) return ByteArray(0)
        // Trailing '=' with nothing after it is just a dangling soft break.
        val text = if (softJoined.endsWith("=")) softJoined.dropLast(1) else softJoined

        return runCatching {
            val source = text.toByteArray(Charsets.ISO_8859_1)
            // android.util.Base64 cannot help here; use the QUOTED_PRINTABLE
            // decoder from android.util is not public, so decode manually.
            decodeQuotedPrintableManual(source)
        }.getOrElse { text.toByteArray(Charsets.ISO_8859_1) }
    }

    private fun decodeQuotedPrintableManual(source: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(source.size)
        var i = 0
        while (i < source.size) {
            val b = source[i]
            if (b == '='.code.toByte() && i + 2 < source.size) {
                val hi = hexValue(source[i + 1])
                val lo = hexValue(source[i + 2])
                if (hi >= 0 && lo >= 0) {
                    out.write((hi shl 4) or lo)
                    i += 3
                    continue
                }
            }
            out.write(b.toInt())
            i++
        }
        return out.toByteArray()
    }

    private fun hexValue(b: Byte): Int {
        val c = b.toInt().toChar()
        return when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> -1
        }
    }

    /**
     * Decodes bytes using a named charset.
     *
     * Mail in this ecosystem is often GBK/GB2312 rather than UTF-8, so the
     * charset from the `Content-Type` header is honoured, with a UTF-8 fallback
     * and a lenient decode to avoid mojibake turning into replacement runs.
     */
    fun decodeBytes(bytes: ByteArray, charsetName: String?): String {
        val name = charsetName
            ?.trim()
            ?.trim('"', '\'')
            ?.takeIf { it.isNotBlank() }
        if (name != null) {
            val normalized = when (name.lowercase()) {
                "gb2312", "gb_2312", "gbk", "csgb2312" -> "GBK"
                "utf8", "utf-8" -> "UTF-8"
                "latin1", "iso-8859-1", "ansi_x3.4-1968", "us-ascii", "ascii" -> "ISO-8859-1"
                "big5" -> "Big5"
                "shift_jis", "sjis" -> "Shift_JIS"
                "euc-kr", "ks_c_5601-1987" -> "EUC-KR"
                else -> name
            }
            val charset = runCatching { Charset.forName(normalized) }.getOrNull()
            if (charset != null) {
                return runCatching { String(bytes, charset) }.getOrElse {
                    String(bytes, Charsets.UTF_8)
                }
            }
        }
        return String(bytes, Charsets.UTF_8)
    }

    // ---- MIME tree --------------------------------------------------------

    private class MimeReader(private val source: String) {

        fun parseMessage(): MimePart = parsePart(source, topLevel = true)

        /**
         * Splits headers from body, then recurses into multipart children.
         * `topLevel` suppresses the leading-blank-line tolerance, which must not
         * apply when splitting a nested part.
         */
        private fun parsePart(text: String, topLevel: Boolean): MimePart {
            val separator = findHeaderSeparator(text)
            if (separator < 0) {
                // No headers at all: treat the whole thing as an opaque body.
                return MimePart(headers = emptyMap(), rawBody = text, contentType = "text/plain")
            }

            val headerBlock = text.substring(0, separator)
            val body = text.substring(separator).let {
                it.removePrefix("\r\n").removePrefix("\n")
            }

            val headers = parseHeaders(headerBlock)
            val contentType = headers["content-type"].orEmpty()
            val mimeType = contentType.substringBefore(';').trim().lowercase().ifBlank { "text/plain" }
            val charset = parameter(contentType, "charset")
            val transferEncoding = headers["content-transfer-encoding"]?.trim()?.lowercase().orEmpty()

            val part = MimePart(
                headers = headers,
                rawBody = body,
                contentType = mimeType,
                charset = charset,
                transferEncoding = transferEncoding,
                boundary = parameter(contentType, "boundary"),
                disposition = headers["content-disposition"].orEmpty(),
                contentId = headers["content-id"].orEmpty(),
                filenameHint = parameter(headers["content-disposition"].orEmpty(), "filename")
                    ?: parameter(contentType, "name"),
            )

            if (mimeType.startsWith("multipart/") && part.boundary != null) {
                part.children = splitByBoundary(body, part.boundary)
                    .map { parsePart(it, topLevel = false) }
            }
            return part
        }

        /**
         * Finds the end of the header block. Accepts CRLF or bare LF endings and
         * returns the index just past the blank line separating headers from body,
         * or -1 when there is no separation at all.
         */
        private fun findHeaderSeparator(text: String): Int {
            val crlf = text.indexOf("\r\n\r\n")
            val lf = text.indexOf("\n\n")
            return when {
                crlf >= 0 && (lf < 0 || crlf <= lf) -> crlf + 2
                lf >= 0 -> lf + 1
                else -> -1
            }
        }

        /** Parses headers, unfolding continuation lines that start with SP/HTAB. */
        private fun parseHeaders(block: String): Map<String, String> {
            val result = LinkedHashMap<String, String>()
            var currentName: String? = null
            val builder = StringBuilder()

            fun flush() {
                val name = currentName ?: return
                if (!result.containsKey(name)) {
                    result[name] = builder.toString().trim()
                }
                builder.setLength(0)
            }

            for (rawLine in block.split(Regex("\r\n|\n|\r"))) {
                if ((rawLine.startsWith(" ") || rawLine.startsWith("\t")) && currentName != null) {
                    builder.append(' ').append(rawLine.trim())
                    continue
                }
                val colon = rawLine.indexOf(':')
                if (colon <= 0) continue
                flush()
                currentName = rawLine.substring(0, colon).trim().lowercase()
                if (currentName.isEmpty()) currentName = null
                builder.append(rawLine.substring(colon + 1).trim())
            }
            flush()
            return result
        }

        /** Extracts one parameter value, honouring quoted strings. */
        private fun parameter(headerValue: String, name: String): String? {
            if (headerValue.isBlank()) return null
            val pattern = Regex(
                "(?:^|;)\\s*" + Regex.escape(name) + "\\s*=\\s*(\"([^\"]*)\"|'([^']*)'|([^;\\s]+))",
                RegexOption.IGNORE_CASE,
            )
            val match = pattern.find(headerValue) ?: return null
            val value = match.groupValues.drop(2).firstOrNull { it.isNotEmpty() } ?: return null
            return value.trim().ifBlank { null }
        }

        /**
         * Splits a multipart body on its boundary. The final `--boundary--`
         * terminator produces no part, and the preamble is discarded.
         */
        private fun splitByBoundary(body: String, boundary: String): List<String> {
            val marker = "--$boundary"
            val parts = mutableListOf<String>()
            var index = body.indexOf(marker)
            if (index < 0) return emptyList()

            while (index >= 0) {
                val afterMarker = index + marker.length
                // "--" immediately after the marker closes the multipart.
                if (body.startsWith("--", afterMarker)) break

                val nextStart = body.indexOf(marker, afterMarker)
                val end = if (nextStart < 0) body.length else nextStart
                if (end > afterMarker) {
                    parts.add(body.substring(afterMarker, end))
                }
                index = nextStart
            }
            return parts
        }
    }

    private class MimePart(
        val headers: Map<String, String>,
        val rawBody: String,
        val contentType: String,
        val charset: String? = null,
        val transferEncoding: String = "",
        val boundary: String? = null,
        val disposition: String = "",
        val contentId: String = "",
        val filenameHint: String? = null,
        var children: List<MimePart> = emptyList(),
    ) {
        val isMultipart: Boolean get() = contentType.startsWith("multipart/")

        val isHtml: Boolean get() = contentType == "text/html" || contentType == "text/xhtml"

        val isText: Boolean get() = contentType.startsWith("text/")

        /** An attachment is anything explicitly marked as one, or non-text with a name. */
        val isAttachment: Boolean
            get() {
                if (isMultipart) return false
                val lowerDisposition = disposition.lowercase()
                if (lowerDisposition.startsWith("attachment")) return true
                // Inline text/plain and text/html are body content, not attachments.
                if (isText || contentType == "message/rfc822") {
                    return lowerDisposition.startsWith("attachment")
                }
                return filenameHint != null || disposition.lowercase().startsWith("inline")
            }

        fun filename(): String? = filenameHint

        fun header(name: String): String? = headers[name]

        fun decodedBytes(): ByteArray = when (transferEncoding) {
            "base64" -> decodeBase64(rawBody) ?: rawBody.toByteArray(Charsets.UTF_8)
            "quoted-printable" -> decodeQuotedPrintable(rawBody)
            else -> rawBody.toByteArray(Charsets.ISO_8859_1)
        }

        fun decodedText(): String = decodeBytes(decodedBytes(), charset)

        /** Size of the decoded payload, used for the attachment list. */
        fun estimatedSize(): Long = when (transferEncoding) {
            // Base64 inflates by 4/3, so the encoded length approximates the size.
            "base64" -> (rawBody.count { !it.isWhitespace() } * 3L) / 4L
            else -> rawBody.toByteArray(Charsets.ISO_8859_1).size.toLong()
        }

        fun findAllParts(): List<MimePart> =
            listOf(this) + children.flatMap { it.findAllParts() }

        fun findAllTextParts(): List<MimePart> =
            findAllParts().filter { it.isText && !it.isMultipart && !it.isAttachment }

        /**
         * Picks the part to display, preferring HTML over plain text, which is
         * the usual intent of `multipart/alternative`.
         */
        fun findBodyPart(): MimePart? {
            if (!isMultipart) return if (isText && !isAttachment) this else null
            val all = findAllParts().filter { !it.isMultipart && it.isText && !it.isAttachment }
            return all.firstOrNull { it.isHtml } ?: all.firstOrNull { it.contentType == "text/plain" }
        }
    }
}
