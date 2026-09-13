package com.tempmail.app.data.model

import com.google.gson.annotations.SerializedName

/**
 * Admin API models (tiers A/B/C).
 *
 * All of these are reached with the `x-admin-auth` header carrying the **raw**
 * admin password. Note the asymmetry with `POST /open_api/admin_login`, which
 * takes `SHA-256(plaintext)` instead — see [com.tempmail.app.data.PasswordHash].
 */

/**
 * `GET /admin/statistics` -> exactly six fields, camelCase.
 *
 * There is no `unknow_mail_count` here (that count is exposed only through the
 * `/admin/mails_unknow` list). Older revisions of the backend used a different
 * shape, so alternates are declared and the UI renders "-" when absent rather
 * than inventing a zero.
 */
data class AdminStatistics(
    @SerializedName(value = "mailCount", alternate = ["mail_count", "mailsCount"])
    val mailCount: Long? = null,
    @SerializedName(value = "addressCount", alternate = ["address_count"])
    val addressCount: Long? = null,
    @SerializedName(value = "activeAddressCount7days", alternate = ["active_address_count_7days"])
    val activeAddressCount7Days: Long? = null,
    @SerializedName(value = "activeAddressCount30days", alternate = ["active_address_count_30days"])
    val activeAddressCount30Days: Long? = null,
    @SerializedName(value = "userCount", alternate = ["user_count"])
    val userCount: Long? = null,
    @SerializedName(value = "sendMailCount", alternate = ["send_mail_count", "sendCount"])
    val sendMailCount: Long? = null,
)

/**
 * One row of `GET /admin/address`.
 *
 * The backend deliberately strips the `password` column from this projection,
 * so it is never returned here; use `/admin/show_password/:id` to obtain a JWT
 * for the address instead.
 */
data class AdminAddress(
    @SerializedName("id") val id: Long = 0L,
    @SerializedName("name") val name: String? = null,
    @SerializedName("created_at") val createdAt: String? = null,
    @SerializedName("updated_at") val updatedAt: String? = null,
    @SerializedName("source_meta") val sourceMeta: String? = null,
    /** Seconds-based count returned by a correlated subquery. */
    @SerializedName("mail_count", alternate = ["mailCount"]) val mailCount: Long? = null,
    @SerializedName("send_count", alternate = ["sendCount"]) val sendCount: Long? = null,
) {
    val displayName: String get() = name.orEmpty()
}

/** `GET /admin/address` envelope. */
data class AdminAddressPage(
    @SerializedName("results") val results: List<AdminAddress>? = null,
    @SerializedName("count") val count: Int? = null,
) {
    val rows: List<AdminAddress> get() = results.orEmpty()
}

/** `GET /admin/users` row. */
data class AdminUser(
    @SerializedName("id") val id: Long = 0L,
    @SerializedName(value = "user_email", alternate = ["email", "userEmail"])
    val userEmail: String? = null,
    @SerializedName("created_at") val createdAt: String? = null,
    @SerializedName("updated_at") val updatedAt: String? = null,
    @SerializedName(value = "role_text", alternate = ["roleText", "role"])
    val roleText: String? = null,
    @SerializedName(value = "address_count", alternate = ["addressCount"])
    val addressCount: Long? = null,
) {
    val displayEmail: String get() = userEmail.orEmpty()
}

/** `GET /admin/users` envelope. */
data class AdminUserPage(
    @SerializedName("results") val results: List<AdminUser>? = null,
    @SerializedName("count") val count: Int? = null,
) {
    val rows: List<AdminUser> get() = results.orEmpty()
}

/**
 * `GET /admin/users/bind_address/:user_id`.
 *
 * This endpoint returns `{ results: [...] }` and **no `count`**, unlike every
 * other list endpoint in the API.
 */
data class BindAddressResponse(
    @SerializedName("results") val results: List<AdminAddress>? = null,
) {
    val rows: List<AdminAddress> get() = results.orEmpty()
}

/**
 * `GET /admin/user_roles` -> a JSON array of role definitions.
 * Field names vary across revisions, so all of them are optional.
 */
data class UserRole(
    @SerializedName(value = "role", alternate = ["role_text"])
    val role: String? = null,
    @SerializedName(value = "name", alternate = ["label"])
    val name: String? = null,
    @SerializedName(value = "prefix", alternate = ["addressPrefix"])
    val prefix: String? = null,
) {
    /** Value sent back in `POST /admin/user_roles { role_text }`. */
    val roleId: String get() = role.orEmpty()

    val displayName: String get() = name?.takeIf { it.isNotBlank() } ?: role.orEmpty()
}

/** `GET /admin/show_password/:id` -> a freshly signed address JWT. */
data class AdminShowPasswordResponse(
    @SerializedName("jwt") val jwt: String? = null,
    @SerializedName("address") val address: String? = null,
    @SerializedName("password") val password: String? = null,
)
