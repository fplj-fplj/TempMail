package com.tempmail.app.data.remote

import com.tempmail.app.data.PasswordHash
import com.tempmail.app.data.model.AdminAddress
import com.tempmail.app.data.model.AdminAddressPage
import com.tempmail.app.data.model.AdminShowPasswordResponse
import com.tempmail.app.data.model.AdminStatistics
import com.tempmail.app.data.model.AdminUserPage
import com.tempmail.app.data.model.BindAddressResponse
import com.tempmail.app.data.model.CreatedAddress
import com.tempmail.app.data.model.MailPage
import com.tempmail.app.data.model.MailRow
import com.tempmail.app.data.model.SuccessResponse
import com.tempmail.app.data.model.UserRole

/**
 * The admin API (`/admin/\*`), tiers A, B and C.
 *
 * Authentication is the `x-admin-auth` header carrying the **raw** admin
 * password (from `ADMIN_PASSWORDS`). This is deliberately different from
 * `POST /open_api/admin_login`, which compares `SHA-256(plaintext)`; mixing the
 * two up yields a 401 that looks like a wrong password.
 *
 * Two behaviours of the backend are worth calling out because they are
 * destructive or surprising:
 *
 *  - `DELETE /admin/delete_address/:id` removes the address **and all of its
 *    mail and sent items in one transaction**. There is no undo.
 *  - `GET /admin/show_password/:id` returns a freshly signed JWT for any
 *    address, which is the supported way to "take over" a mailbox.
 *
 * As with the user API, list endpoints only report a real `count` on the first
 * page (`offset == 0`); later pages report 0.
 */
class AdminApi(private val client: ApiClient) {

    private fun auth(sitePassword: String, adminPassword: String) =
        ApiClient.Auth(sitePassword = sitePassword, adminPassword = adminPassword)

    // ---- Tier A: dashboard -------------------------------------------------

    suspend fun fetchStatistics(
        baseUrl: String,
        sitePassword: String,
        adminPassword: String,
    ): AdminStatistics = client.get(
        baseUrl = baseUrl,
        path = "/admin/statistics",
        type = AdminStatistics::class.java,
        stage = ApiStage.ADMIN,
        auth = auth(sitePassword, adminPassword),
        adminRequest = true,
    ) ?: AdminStatistics()

    // ---- Tier A/B: addresses ----------------------------------------------

    suspend fun listAddresses(
        baseUrl: String,
        sitePassword: String,
        adminPassword: String,
        limit: Int = DEFAULT_PAGE_SIZE,
        offset: Int = 0,
        query: String? = null,
        sortBy: AdminAddressSort = AdminAddressSort.ID,
        direction: SortDirection = SortDirection.DESC,
    ): AdminAddressPage {
        val params = buildString {
            append("?limit=").append(limit.coerceIn(1, MAX_PAGE_SIZE))
            append("&offset=").append(offset.coerceAtLeast(0))
            append("&sort_by=").append(sortBy.apiValue)
            append("&sort_order=").append(direction.apiValue)
            if (!query.isNullOrBlank()) {
                append("&query=").append(urlEncode(query.trim()))
            }
        }
        return client.get(
            baseUrl = baseUrl,
            path = "/admin/address$params",
            type = AdminAddressPage::class.java,
            stage = ApiStage.ADMIN,
            auth = auth(sitePassword, adminPassword),
            adminRequest = true,
        ) ?: AdminAddressPage()
    }

    /**
     * Admin-side address creation.
     *
     * `name` is **required** here (unlike the user endpoint, which can generate
     * a random one): a blank name is rejected with
     * `400 Required field is missing`. Length, domain and name-regex checks are
     * all skipped server-side, and `source_meta` is recorded as `admin`.
     */
    suspend fun createAddress(
        baseUrl: String,
        sitePassword: String,
        adminPassword: String,
        name: String,
        domain: String? = null,
        enableRandomSubdomain: Boolean = false,
    ): CreatedAddress {
        require(name.isNotBlank()) { "admin new_address requires a name" }
        val body = LinkedHashMap<String, Any?>()
        body["name"] = name.trim()
        if (!domain.isNullOrBlank()) body["domain"] = domain.trim()
        body["enablePrefix"] = false
        body["enableRandomSubdomain"] = enableRandomSubdomain

        return client.post(
            baseUrl = baseUrl,
            path = "/admin/new_address",
            body = body,
            type = CreatedAddress::class.java,
            stage = ApiStage.ADMIN,
            auth = auth(sitePassword, adminPassword),
            adminRequest = true,
        ) ?: throw ApiException(502, "empty response body", ApiStage.ADMIN, "/admin/new_address")
    }

    /**
     * Signs a JWT for any address, enabling "take over this mailbox".
     * The response contains only `jwt`.
     */
    suspend fun showPassword(
        baseUrl: String,
        sitePassword: String,
        adminPassword: String,
        addressId: Long,
    ): AdminShowPasswordResponse? = client.get(
        baseUrl = baseUrl,
        path = "/admin/show_password/$addressId",
        type = AdminShowPasswordResponse::class.java,
        stage = ApiStage.ADMIN,
        auth = auth(sitePassword, adminPassword),
        adminRequest = true,
    )

    /**
     * Sets a new address password.
     *
     * The backend stores the supplied value verbatim, so it must be the SHA-256
     * hex of the intended password. Returns 403 when the deployment has
     * `ENABLE_ADDRESS_PASSWORD` disabled.
     */
    suspend fun resetAddressPassword(
        baseUrl: String,
        sitePassword: String,
        adminPassword: String,
        addressId: Long,
        plainPassword: String,
    ): Boolean = client.post(
        baseUrl = baseUrl,
        path = "/admin/address/$addressId/reset_password",
        body = mapOf("password" to PasswordHash.sha256Hex(plainPassword)),
        type = SuccessResponse::class.java,
        stage = ApiStage.ADMIN,
        auth = auth(sitePassword, adminPassword),
        adminRequest = true,
    )?.success == true

    /** Empties one address's inbox. Takes the numeric address id, not the name. */
    suspend fun clearInbox(
        baseUrl: String,
        sitePassword: String,
        adminPassword: String,
        addressId: Long,
    ): Boolean = client.delete(
        baseUrl = baseUrl,
        path = "/admin/clear_inbox/$addressId",
        type = SuccessResponse::class.java,
        stage = ApiStage.ADMIN,
        auth = auth(sitePassword, adminPassword),
        adminRequest = true,
    )?.success == true

    suspend fun clearSentItems(
        baseUrl: String,
        sitePassword: String,
        adminPassword: String,
        addressId: Long,
    ): Boolean = client.delete(
        baseUrl = baseUrl,
        path = "/admin/clear_sent_items/$addressId",
        type = SuccessResponse::class.java,
        stage = ApiStage.ADMIN,
        auth = auth(sitePassword, adminPassword),
        adminRequest = true,
    )?.success == true

    /**
     * Deletes an address and everything belonging to it (mail, sent items,
     * sender rules, auto-replies, user bindings) in a single transaction.
     * Irreversible.
     */
    suspend fun deleteAddress(
        baseUrl: String,
        sitePassword: String,
        adminPassword: String,
        addressId: Long,
    ): Boolean = client.delete(
        baseUrl = baseUrl,
        path = "/admin/delete_address/$addressId",
        type = SuccessResponse::class.java,
        stage = ApiStage.ADMIN,
        auth = auth(sitePassword, adminPassword),
        adminRequest = true,
    )?.success == true

    // ---- Tier B: mail browser ---------------------------------------------

    /**
     * All mail across the deployment, optionally filtered to one address.
     * Rows carry `raw` MIME (already gunzipped by the worker) and are parsed
     * locally by [com.tempmail.app.mail.MimeParser].
     */
    suspend fun listMails(
        baseUrl: String,
        sitePassword: String,
        adminPassword: String,
        limit: Int = DEFAULT_PAGE_SIZE,
        offset: Int = 0,
        address: String? = null,
    ): MailPage {
        val params = buildString {
            append("?limit=").append(limit.coerceIn(1, MAX_PAGE_SIZE))
            append("&offset=").append(offset.coerceAtLeast(0))
            if (!address.isNullOrBlank()) {
                append("&address=").append(urlEncode(address.trim()))
            }
        }
        return client.get(
            baseUrl = baseUrl,
            path = "/admin/mails$params",
            type = MailPage::class.java,
            stage = ApiStage.ADMIN,
            auth = auth(sitePassword, adminPassword),
            adminRequest = true,
        ) ?: MailPage()
    }

    /** Mail addressed to addresses that no longer exist. */
    suspend fun listUnknownMails(
        baseUrl: String,
        sitePassword: String,
        adminPassword: String,
        limit: Int = DEFAULT_PAGE_SIZE,
        offset: Int = 0,
    ): MailPage = client.get(
        baseUrl = baseUrl,
        path = "/admin/mails_unknow?limit=${limit.coerceIn(1, MAX_PAGE_SIZE)}" +
            "&offset=${offset.coerceAtLeast(0)}",
        type = MailPage::class.java,
        stage = ApiStage.ADMIN,
        auth = auth(sitePassword, adminPassword),
        adminRequest = true,
    ) ?: MailPage()

    /** Single mail by id; null when it no longer exists (HTTP 200 + `null`). */
    suspend fun getMail(
        baseUrl: String,
        sitePassword: String,
        adminPassword: String,
        mailId: Long,
    ): MailRow? = client.get(
        baseUrl = baseUrl,
        path = "/admin/mails/$mailId",
        type = MailRow::class.java,
        stage = ApiStage.ADMIN,
        auth = auth(sitePassword, adminPassword),
        adminRequest = true,
    )

    suspend fun deleteMail(
        baseUrl: String,
        sitePassword: String,
        adminPassword: String,
        mailId: Long,
    ): Boolean = client.delete(
        baseUrl = baseUrl,
        path = "/admin/mails/$mailId",
        type = SuccessResponse::class.java,
        stage = ApiStage.ADMIN,
        auth = auth(sitePassword, adminPassword),
        adminRequest = true,
    )?.success == true

    // ---- Tier C: users ----------------------------------------------------

    suspend fun listUsers(
        baseUrl: String,
        sitePassword: String,
        adminPassword: String,
        limit: Int = DEFAULT_PAGE_SIZE,
        offset: Int = 0,
        query: String? = null,
    ): AdminUserPage {
        val params = buildString {
            append("?limit=").append(limit.coerceIn(1, MAX_PAGE_SIZE))
            append("&offset=").append(offset.coerceAtLeast(0))
            if (!query.isNullOrBlank()) {
                append("&query=").append(urlEncode(query.trim()))
            }
        }
        return client.get(
            baseUrl = baseUrl,
            path = "/admin/users$params",
            type = AdminUserPage::class.java,
            stage = ApiStage.ADMIN,
            auth = auth(sitePassword, adminPassword),
            adminRequest = true,
        ) ?: AdminUserPage()
    }

    /**
     * Creates a user. The password is stored **as supplied** by this endpoint
     * (no client-side hashing here, unlike address passwords), and must be
     * between 1 and 100 characters.
     */
    suspend fun createUser(
        baseUrl: String,
        sitePassword: String,
        adminPassword: String,
        email: String,
        password: String,
    ): Boolean = client.post(
        baseUrl = baseUrl,
        path = "/admin/users",
        body = mapOf("email" to email.trim(), "password" to password),
        type = SuccessResponse::class.java,
        stage = ApiStage.ADMIN,
        auth = auth(sitePassword, adminPassword),
        adminRequest = true,
    )?.success == true

    suspend fun deleteUser(
        baseUrl: String,
        sitePassword: String,
        adminPassword: String,
        userId: Long,
    ): Boolean = client.delete(
        baseUrl = baseUrl,
        path = "/admin/users/$userId",
        type = SuccessResponse::class.java,
        stage = ApiStage.ADMIN,
        auth = auth(sitePassword, adminPassword),
        adminRequest = true,
    )?.success == true

    /** Also stored verbatim, i.e. plaintext, by this endpoint. */
    suspend fun resetUserPassword(
        baseUrl: String,
        sitePassword: String,
        adminPassword: String,
        userId: Long,
        password: String,
    ): Boolean = client.post(
        baseUrl = baseUrl,
        path = "/admin/users/$userId/reset_password",
        body = mapOf("password" to password),
        type = SuccessResponse::class.java,
        stage = ApiStage.ADMIN,
        auth = auth(sitePassword, adminPassword),
        adminRequest = true,
    )?.success == true

    /**
     * `GET /admin/user_roles` returns a bare JSON array of role definitions.
     *
     * Deserialised via `Array<UserRole>` rather than through a `TypeToken`,
     * because a generic overload taking a `java.lang.reflect.Type` cannot have
     * its type argument inferred from a return type alone.
     */
    suspend fun listUserRoles(
        baseUrl: String,
        sitePassword: String,
        adminPassword: String,
    ): List<UserRole> = client.get(
        baseUrl = baseUrl,
        path = "/admin/user_roles",
        type = Array<UserRole>::class.java,
        stage = ApiStage.ADMIN,
        auth = auth(sitePassword, adminPassword),
        adminRequest = true,
    )?.toList().orEmpty()

    /** Assigns a role. An empty [roleText] clears the user's role instead. */
    suspend fun setUserRole(
        baseUrl: String,
        sitePassword: String,
        adminPassword: String,
        userId: Long,
        roleText: String,
    ): Boolean = client.post(
        baseUrl = baseUrl,
        path = "/admin/user_roles",
        body = mapOf("user_id" to userId, "role_text" to roleText),
        type = SuccessResponse::class.java,
        stage = ApiStage.ADMIN,
        auth = auth(sitePassword, adminPassword),
        adminRequest = true,
    )?.success == true

    /**
     * Addresses bound to a user.
     *
     * This is the one list endpoint that returns `{ results }` with **no count**,
     * so paging must be driven by "fewer rows than requested" rather than by a
     * total.
     */
    suspend fun listBoundAddresses(
        baseUrl: String,
        sitePassword: String,
        adminPassword: String,
        userId: Long,
    ): List<AdminAddress> = client.get(
        baseUrl = baseUrl,
        path = "/admin/users/bind_address/$userId",
        type = BindAddressResponse::class.java,
        stage = ApiStage.ADMIN,
        auth = auth(sitePassword, adminPassword),
        adminRequest = true,
    )?.rows.orEmpty()

    companion object {
        const val MAX_PAGE_SIZE = 100
        const val DEFAULT_PAGE_SIZE = 50

        /** Percent-encodes a query value; used for search terms and addresses. */
        private fun urlEncode(value: String): String =
            java.net.URLEncoder.encode(value, "UTF-8")
    }
}
