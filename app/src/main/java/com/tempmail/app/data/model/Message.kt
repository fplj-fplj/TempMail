package com.tempmail.app.data.model

import com.tempmail.app.util.HtmlText

/**
 * A mail after parsing/normalisation, i.e. what the UI actually renders.
 *
 * Built either from the server's `parsed_mails` projection or from local MIME
 * parsing of `/api/mails`, so the UI never needs to know which path was used.
 */
data class Message(    val id: Long,
    val fromName: String = "",
    val fromAddress: String = "",
    val toAddress: String = "",
    val subject: String = "",
    val text: String = "",
    val html: String = "",
    /** Backend `created_at`, normalised for display by AppTime. */
    val createdAtRaw: String = "",
    val attachments: List<AttachmentInfo> = emptyList(),
    /** Extracted verification code, computed once when the message is stored. */
    val code: String? = null,
    /** True when any field came from local MIME parsing rather than the server. */
    val parsedLocally: Boolean = false,
    /** Local-only read flag; the backend has no reliable per-address read state. */
    val read: Boolean = false,
    /**
     * True when this message was reached through the admin mail browser rather
     * than a mailbox the app follows. Such a message has no mailbox JWT, so
     * deletion must go through `/admin/mails/:id`.
     */
    val adminOnly: Boolean = false,
) {
    val senderDisplay: String
        get() = fromName.takeIf { it.isNotBlank() }
            ?: fromAddress.takeIf { it.isNotBlank() }
            ?: "未知发件人"

    val preview: String
        get() {
            val source = text.takeIf { it.isNotBlank() }
                ?: HtmlText.toPlainText(html)
            val clean = source.replace(Regex("\\s+"), " ").trim()
            return if (clean.length <= PREVIEW_MAX) clean else clean.take(PREVIEW_MAX) + "…"
        }

    val hasHtml: Boolean get() = html.isNotBlank()

    private companion object {
        const val PREVIEW_MAX = 140
    }
}

data class AttachmentInfo(
    val filename: String = "",
    val mimeType: String = "",
    val sizeBytes: Long = 0L,
) {
    val displayName: String get() = filename.takeIf { it.isNotBlank() } ?: "未命名附件"

    val displaySize: String
        get() = when {
            sizeBytes <= 0L -> "未知大小"
            sizeBytes < 1024L -> "$sizeBytes B"
            sizeBytes < 1024L * 1024L -> "${sizeBytes / 1024} KB"
            else -> String.format("%.1f MB", sizeBytes / (1024.0 * 1024.0))
        }
}
