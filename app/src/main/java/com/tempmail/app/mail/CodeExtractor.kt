package com.tempmail.app.mail

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive

/**
 * Extracts verification codes from a mail, in priority order.
 *
 * This mirrors the strategy already proven in production by the CloudMail
 * client for this same backend, so the regexes are known to work against real
 * Chinese and English transactional mail rather than being guessed:
 *
 *  1. the backend's own AI extraction (`metadata.ai_extract`), when the
 *     deployment has that feature enabled and recognised the type as a code;
 *  2. an explicit Chinese label followed by the code;
 *  3. an explicit English label followed by the code;
 *  4. a looser fallback that only runs when a code-ish keyword is present,
 *     preferring candidates that contain a digit.
 *
 * Returning null is a valid outcome — the UI then offers "copy full text"
 * instead of showing a wrong code.
 */
object CodeExtractor {

    /** Chinese labels. `是/为/:/：` are all optional separators seen in the wild. */
    private val DIRECT_PATTERNS = listOf(
        Regex(
            "(?:验证码|校验码|动态码|动态密码|验证代码|登录码|安全码)" +
                "(?:\\s*(?:是|为|:|：)\\s*|\\s+)?([A-Za-z0-9]{4,12})",
            RegexOption.IGNORE_CASE,
        ),
        Regex(
            "(?:verification\\s+code|security\\s+code|one[-\\s]?time\\s+code|login\\s+code|" +
                "passcode|otp|\\bcode)\\s*(?:is|为|是|[:：-])?\\s*([A-Za-z0-9]{4,12})",
            RegexOption.IGNORE_CASE,
        ),
    )

    /** Gate for the loose fallback: without one of these, do not guess. */
    private val KEYWORD_HINT = Regex(
        "验证码|校验码|动态码|verification|security\\s+code|one[-\\s]?time|passcode|otp|\\bcode\\b",
        RegexOption.IGNORE_CASE,
    )

    private val CANDIDATE = Regex("\\b[A-Za-z0-9]{4,12}\\b")

    /** Matches text that is part of a URL, so hostnames are not read as codes. */
    private val URLISH = Regex("(?:[a-z][a-z0-9+.\\-]*://|www\\.|\\.(?:com|cn|net|org|io|dev)\\b)")

    /**
     * @param subject mail subject
     * @param body plain-text body (HTML already reduced to text)
     * @param metadata the raw `metadata` JSON string returned with the mail, if any
     */
    fun extract(subject: String?, body: String?, metadata: String? = null): String? {
        extractFromMetadata(metadata)?.let { return it }

        val bodyText = body.orEmpty()
        val subjectText = subject.orEmpty()

        // Body first: codes appear in the body far more often than the subject.
        for (source in listOf(bodyText, subjectText)) {
            if (source.isBlank()) continue
            for (pattern in DIRECT_PATTERNS) {
                val value = pattern.find(source)?.groupValues?.getOrNull(1)
                if (!value.isNullOrBlank()) return value.uppercase()
            }
        }

        val corpus = listOf(subjectText, bodyText).filter { it.isNotBlank() }.joinToString("\n")
        if (!KEYWORD_HINT.containsMatchIn(corpus)) return null

        // Skip tokens that belong to a URL: the body may legitimately say
        // "verification link: https://example.com", and "https" or "example"
        // must not be mistaken for a code.
        val candidates = CANDIDATE.findAll(corpus)
            .filterNot { URLISH.containsMatchIn(it.value) }
            .map { it.value }
            .toList()
        // Prefer one that looks like a real code (contains a digit) over a word
        // such as "code" or "OTP" that the loose pattern also matches.
        return (candidates.firstOrNull { it.any { ch -> ch.isDigit() } } ?: candidates.firstOrNull())
            ?.uppercase()
    }

    /**
     * Reads the backend's own AI extraction result.
     *
     * `metadata` is an opaque JSON string on the wire; `ai_extract` inside it may
     * itself be a nested object or a JSON-encoded string, and both shapes have
     * been observed. Everything is defensive because this is server-controlled
     * data of unknown shape.
     */
    private fun extractFromMetadata(metadata: String?): String? {
        if (metadata.isNullOrBlank()) return null
        return runCatching {
            val root = JsonParser.parseString(metadata)
            if (!root.isJsonObject) return null
            val aiExtract = readAiExtract(root.asJsonObject) ?: return null

            val type = aiExtract.stringOrNull("type")
            val result = aiExtract.stringOrNull("result")
            val resultText = aiExtract.stringOrNull("result_text")

            if (type == "auth_code" && !result.isNullOrBlank()) {
                return result.trim().uppercase()
            }

            val merged = listOfNotNull(result, resultText)
                .filter { it.isNotBlank() }
                .joinToString(" ")
            if (merged.isBlank()) return null
            // Not every AI extraction is a code: the deployment may report a
            // "link" whose result is a URL. Running the code pattern over
            // "https://example.com" would yield "example", so anything URL-like
            // is rejected here rather than being surfaced as a code.
            if (URLISH.containsMatchIn(merged)) return null
            CANDIDATE.find(merged)?.value?.uppercase()
        }.getOrNull()
    }

    private fun readAiExtract(root: JsonObject): JsonObject? {
        val element = root.get("ai_extract") ?: return null
        if (element.isJsonObject) return element.asJsonObject
        if (element is JsonPrimitive && element.isString) {
            return runCatching {
                val nested = JsonParser.parseString(element.asString)
                if (nested.isJsonObject) nested.asJsonObject else null
            }.getOrNull()
        }
        return null
    }

    private fun JsonObject.stringOrNull(key: String): String? {
        val element = get(key) ?: return null
        if (element.isJsonNull) return null
        return runCatching { element.asString }.getOrNull()
    }
}
