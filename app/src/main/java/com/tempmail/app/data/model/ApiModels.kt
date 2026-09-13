package com.tempmail.app.data.model

import com.google.gson.annotations.SerializedName

/**
 * User-facing API models.
 *
 * Gson is configured so that unknown fields are ignored and field names may be
 * absent, because the backend has evolved across versions and self-hosted
 * deployments run different revisions. Every optional field is nullable and
 * every collection defaults to empty so that a missing field degrades into a
 * readable UI rather than a crash.
 *
 * `alternate` names are declared where upstream history shows naming drift
 * (e.g. `unknow` vs `unknown`, snake_case vs camelCase).
 */

/** `GET /open_api/settings` — public site capabilities, no JWT required. */
data class OpenSettings(
    @SerializedName("title") val title: String? = null,
    @SerializedName("announcement") val announcement: String? = null,
    @SerializedName("alwaysShowAnnouncement") val alwaysShowAnnouncement: Boolean? = null,
    @SerializedName("prefix") val prefix: String? = null,
    @SerializedName("addressRegex") val addressRegex: String? = null,
    @SerializedName("minAddressLen") val minAddressLen: Int? = null,
    @SerializedName("maxAddressLen") val maxAddressLen: Int? = null,
    @SerializedName("defaultDomains") val defaultDomains: List<String>? = null,
    @SerializedName("domains") val domains: List<String>? = null,
    @SerializedName("randomSubdomainDomains") val randomSubdomainDomains: List<String>? = null,
    @SerializedName("domainLabels") val domainLabels: List<String>? = null,
    @SerializedName("needAuth") val needAuth: Boolean? = null,
    @SerializedName("adminContact") val adminContact: String? = null,
    @SerializedName("enableUserCreateEmail") val enableUserCreateEmail: Boolean? = null,
    @SerializedName("disableAnonymousUserCreateEmail") val disableAnonymousUserCreateEmail: Boolean? = null,
    @SerializedName("disableCustomAddressName") val disableCustomAddressName: Boolean? = null,
    @SerializedName("enableUserDeleteEmail") val enableUserDeleteEmail: Boolean? = null,
    @SerializedName("enableAddressPassword") val enableAddressPassword: Boolean? = null,
    @SerializedName("enableSendMail") val enableSendMail: Boolean? = null,
    @SerializedName("isS3Enabled") val isS3Enabled: Boolean? = null,
    @SerializedName("enableWebhook") val enableWebhook: Boolean? = null,
    @SerializedName("disableAdminPasswordCheck") val disableAdminPasswordCheck: Boolean? = null,
    @SerializedName("enableAgentEmailInfo") val enableAgentEmailInfo: Boolean? = null,
    @SerializedName("cfTurnstileSiteKey") val cfTurnstileSiteKey: String? = null,
    @SerializedName("enableGlobalTurnstileCheck") val enableGlobalTurnstileCheck: Boolean? = null,
    @SerializedName("statusUrl") val statusUrl: String? = null,
    @SerializedName("version") val version: String? = null,
    @SerializedName("copyright") val copyright: String? = null,
) {
    /**
     * Domains the user may pick from. Falls back to `defaultDomains` when
     * `domains` is absent or empty, mirroring the web frontend.
     */
    val usableDomains: List<String>
        get() = (domains?.takeIf { it.isNotEmpty() } ?: defaultDomains.orEmpty())
            .filter { it.isNotBlank() }

    val turnstileEnabled: Boolean
        get() = !cfTurnstileSiteKey.isNullOrBlank()

    /**
     * Address creation is refused (403) when this is explicitly false.
     * `null` means the deployment did not report the flag; assume allowed and
     * let the server produce the real error.
     */
    val creationAllowed: Boolean
        get() = enableUserCreateEmail != false

    val customNameDisabled: Boolean
        get() = disableCustomAddressName == true
}

/**
 * `POST /api/new_address` response.
 *
 * `password` is a **one-time plaintext** value present only when the deployment
 * enables address passwords; the database stores its SHA-256, so it must be
 * hashed before being used against `/api/address_login`.
 */
data class CreatedAddress(
    @SerializedName("jwt") val jwt: String? = null,
    @SerializedName("address") val address: String? = null,
    @SerializedName("password") val password: String? = null,
    @SerializedName("address_id") val addressId: Long? = null,
)

/** `GET /api/settings` — used to verify that a JWT still resolves to an address. */
data class UserAddressSettings(
    @SerializedName("address") val address: String? = null,
    @SerializedName("send_balance") val sendBalance: Int? = null,
)

data class ParsedAttachment(
    @SerializedName("filename") val filename: String? = null,
    @SerializedName("mimeType") val mimeType: String? = null,
    @SerializedName("disposition") val disposition: String? = null,
    @SerializedName("size") val size: Long? = null,
)

/**
 * A mail row.
 *
 * This single type covers three sources:
 *  - `GET /api/parsed_mails`  -> subject/text/html/sender/attachments populated, `raw` absent
 *  - `GET /api/mails`         -> `raw` (already gunzipped MIME text) populated, no parsed fields
 *  - `GET /admin/mails`       -> same as `/api/mails`
 *
 * When only `raw` is available the client parses MIME locally.
 */
data class MailRow(
    @SerializedName("id") val id: Long = 0L,
    @SerializedName("message_id") val messageId: String? = null,
    @SerializedName("source") val source: String? = null,
    @SerializedName("address") val address: String? = null,
    @SerializedName("created_at") val createdAt: String? = null,
    @SerializedName("metadata") val metadata: String? = null,
    @SerializedName("is_unread") val isUnread: Int? = null,
    // server-parsed fields (present on /api/parsed_mails and /admin/parsed_mail)
    @SerializedName("sender") val sender: String? = null,
    @SerializedName("to") val to: String? = null,
    @SerializedName("subject") val subject: String? = null,
    @SerializedName("text") val text: String? = null,
    @SerializedName("html") val html: String? = null,
    @SerializedName("attachments") val attachments: List<ParsedAttachment>? = null,
    // raw MIME (present on /api/mails and /admin/mails)
    @SerializedName("raw") val raw: String? = null,
) {
    val attachmentsOrEmpty: List<ParsedAttachment> get() = attachments.orEmpty()
}

/** Paginated list envelope. `count` is only meaningful on the first page. */
data class MailPage(
    @SerializedName("results") val results: List<MailRow>? = null,
    @SerializedName("count") val count: Int? = null,
) {
    val rows: List<MailRow> get() = results.orEmpty()

    /**
     * The backend only computes `count` when `offset == 0`; every later page
     * reports 0. Callers must therefore cache the total from the first page
     * instead of trusting a later zero.
     */
    fun countForPage(offset: Int): Int? = if (offset == 0) count else null
}

/** Simple `{ "success": true }` acknowledgement. */
data class SuccessResponse(
    @SerializedName("success") val success: Boolean? = null,
    @SerializedName("status") val status: String? = null,
)

/** `POST /api/address_login` response. Note: no `address_id` field. */
data class AddressLoginResponse(
    @SerializedName("jwt") val jwt: String? = null,
    @SerializedName("address") val address: String? = null,
)
