package com.tempmail.app.data.remote

import com.google.gson.Gson
import com.tempmail.app.data.PasswordHash
import com.tempmail.app.data.model.AddressLoginResponse
import com.tempmail.app.data.model.CreatedAddress
import com.tempmail.app.data.model.MailPage
import com.tempmail.app.data.model.MailRow
import com.tempmail.app.data.model.OpenSettings
import com.tempmail.app.data.model.SuccessResponse
import com.tempmail.app.data.model.UserAddressSettings

/**
 * The mailbox-facing API (`/open_api/\*` and `/api/\*`).
 *
 * Endpoint facts that shape this class:
 *
 *  - `GET /open_api/settings` needs no authentication beyond the optional
 *    `x-custom-auth` site password, which makes it the connection probe.
 *  - `POST /api/new_address` also needs **no JWT**; only the site password.
 *  - Every other `/api/\*` call needs `Authorization: Bearer <jwt>`.
 *  - `limit` is mandatory for list endpoints and must be within 1..100.
 *  - A missing mail returns `HTTP 200` with a literal `null` body.
 */
class TempMailApi(private val client: ApiClient) {

    private val gson = Gson()

    // ---- public settings --------------------------------------------------

    /** The Worker can reject x-custom-auth with HTTP 200 and needAuth=true. */
    suspend fun fetchOpenSettings(baseUrl: String, sitePassword: String): OpenSettings {
        val path = "/open_api/settings"
        val settings = client.get(
            baseUrl = baseUrl,
            path = path,
            type = OpenSettings::class.java,
            stage = ApiStage.SETTINGS,
            auth = ApiClient.Auth(sitePassword = sitePassword),
        ) ?: throw ApiException(ApiException.STATUS_BAD_SHAPE, "", ApiStage.SETTINGS, path)
        if (settings.needAuth == true) {
            throw ApiException(401, "", ApiStage.SETTINGS, path)
        }
        return settings
    }

    /**
     * Verifies the site password using the dedicated endpoint, which is a
     * cleaner signal than inferring it from a 401 on the settings probe.
     * Returns false when the endpoint does not exist on older deployments.
     */
    suspend fun verifySitePassword(baseUrl: String, plainPassword: String): Boolean {
        val response = client.post(
            baseUrl = baseUrl,
            path = "/open_api/site_login",
            body = mapOf("password" to PasswordHash.sha256Hex(plainPassword)),
            type = SuccessResponse::class.java,
            stage = ApiStage.SETTINGS,
            auth = ApiClient.Auth(),
        )
        return response?.success == true
    }

    suspend fun verifyAdminPassword(baseUrl: String, plainPassword: String): Boolean {
        val response = client.post(
            baseUrl = baseUrl,
            path = "/open_api/admin_login",
            body = mapOf("password" to PasswordHash.sha256Hex(plainPassword)),
            type = SuccessResponse::class.java,
            stage = ApiStage.ADMIN_AUTH,
            auth = ApiClient.Auth(),
        )
        return response?.success == true
    }

    /**
     * Validates an address JWT without needing the mailbox in local storage.
     * The response is discarded on purpose: a success means the credential is
     * cryptographically valid for this deployment.
     */
    suspend fun verifyCredential(baseUrl: String, jwt: String, sitePassword: String): Boolean {
        val response = client.post(
            baseUrl = baseUrl,
            path = "/open_api/credential_login",
            body = mapOf("credential" to jwt),
            type = SuccessResponse::class.java,
            stage = ApiStage.ADDRESS_LOGIN,
            auth = ApiClient.Auth(sitePassword = sitePassword),
        )
        return response?.success == true
    }

    // ---- mailbox creation -------------------------------------------------

    /**
     * Creates a mailbox.
     *
     * [name] may be null/blank, in which case the **server** generates a random
     * name (`[0-9a-z]`, length governed by `MIN_ADDRESS_LEN`/`MAX_ADDRESS_LEN`).
     * That is the path used by the "random mailbox" button. Note the server also
     * ignores any supplied name when `DISABLE_CUSTOM_ADDRESS_NAME` is set, so
     * the returned `address` is always the authority — never assume the name
     * that was requested.
     */
    suspend fun createAddress(
        baseUrl: String,
        sitePassword: String,
        name: String? = null,
        domain: String? = null,
        enableRandomSubdomain: Boolean = false,
        cfToken: String? = null,
    ): CreatedAddress {
        val body = LinkedHashMap<String, Any?>()
        // Omitting `name` entirely is what triggers server-side random naming.
        if (!name.isNullOrBlank()) body["name"] = name.trim()
        if (!domain.isNullOrBlank()) body["domain"] = domain.trim()
        // The reference client always sends false and bakes any desired prefix
        // into `name` itself; the backend would otherwise prepend PREFIX again.
        body["enablePrefix"] = false
        body["enableRandomSubdomain"] = enableRandomSubdomain
        if (!cfToken.isNullOrBlank()) body["cf_token"] = cfToken

        return client.post(
            baseUrl = baseUrl,
            path = "/api/new_address",
            body = body,
            type = CreatedAddress::class.java,
            stage = ApiStage.CREATE_ADDRESS,
            auth = ApiClient.Auth(sitePassword = sitePassword),
        ) ?: throw ApiException(
            status = 502,
            rawBody = "empty response body",
            stage = ApiStage.CREATE_ADDRESS,
            path = "/api/new_address",
        )
    }

    // ---- per-address settings --------------------------------------------

    /**
     * Confirms a JWT resolves to a real address.
     *
     * Doubles as the cheapest way to detect that a JWT has become invalid (the
     * address was deleted server-side). The JWT itself carries no `exp` claim,
     * so it does not expire on its own.
     */
    suspend fun fetchAddressSettings(baseUrl: String, jwt: String, sitePassword: String): UserAddressSettings? =
        client.get(
            baseUrl = baseUrl,
            path = "/api/settings",
            type = UserAddressSettings::class.java,
            stage = ApiStage.USER_MAIL,
            auth = ApiClient.Auth(sitePassword = sitePassword, mailboxJwt = jwt),
        )

    /** Logs in with an address password. Password is SHA-256 hashed client-side. */
    suspend fun addressLogin(
        baseUrl: String,
        sitePassword: String,
        email: String,
        plainPassword: String,
        cfToken: String? = null,
    ): AddressLoginResponse {
        val body = LinkedHashMap<String, Any?>()
        body["email"] = email.trim()
        body["password"] = PasswordHash.sha256Hex(plainPassword)
        if (!cfToken.isNullOrBlank()) body["cf_token"] = cfToken

        return client.post(
            baseUrl = baseUrl,
            path = "/api/address_login",
            body = body,
            type = AddressLoginResponse::class.java,
            stage = ApiStage.ADDRESS_LOGIN,
            auth = ApiClient.Auth(sitePassword = sitePassword),
        ) ?: throw ApiException(
            status = 502,
            rawBody = "empty response body",
            stage = ApiStage.ADDRESS_LOGIN,
            path = "/api/address_login",
        )
    }

    suspend fun deleteAddress(baseUrl: String, jwt: String, sitePassword: String): Boolean =
        client.delete(
            baseUrl = baseUrl,
            path = "/api/delete_address",
            type = SuccessResponse::class.java,
            stage = ApiStage.USER_MAIL,
            auth = ApiClient.Auth(sitePassword = sitePassword, mailboxJwt = jwt),
        )?.success == true

    // ---- mail retrieval ---------------------------------------------------

    /**
     * Server-parsed mail listing (`/api/parsed_mails`).
     *
     * Returns null when the endpoint is absent (HTTP 404/405/501), which is the
     * signal for the caller to fall back to [listRawMails] plus local parsing.
     * That fallback matters because the parsed endpoints were added long after
     * the original release, and self-hosted deployments lag.
     */
    suspend fun listParsedMails(
        baseUrl: String,
        jwt: String,
        sitePassword: String,
        limit: Int = DEFAULT_PAGE_SIZE,
        offset: Int = 0,
    ): MailPage? {
        val safeLimit = limit.coerceIn(1, MAX_PAGE_SIZE)
        val safeOffset = offset.coerceAtLeast(0)
        return try {
            client.get(
                baseUrl = baseUrl,
                path = "/api/parsed_mails?limit=$safeLimit&offset=$safeOffset",
                type = MailPage::class.java,
                stage = ApiStage.USER_MAIL,
                auth = ApiClient.Auth(sitePassword = sitePassword, mailboxJwt = jwt),
            )?.takeIf { it.results != null }
        } catch (e: ApiException) {
            if (e.isNotImplemented) null else throw e
        }
    }

    /** Raw MIME listing (`/api/mails`) — the universally available path. */
    suspend fun listRawMails(
        baseUrl: String,
        jwt: String,
        sitePassword: String,
        limit: Int = DEFAULT_PAGE_SIZE,
        offset: Int = 0,
    ): MailPage {
        val safeLimit = limit.coerceIn(1, MAX_PAGE_SIZE)
        val safeOffset = offset.coerceAtLeast(0)
        return client.get(
            baseUrl = baseUrl,
            path = "/api/mails?limit=$safeLimit&offset=$safeOffset",
            type = MailPage::class.java,
            stage = ApiStage.USER_MAIL,
            auth = ApiClient.Auth(sitePassword = sitePassword, mailboxJwt = jwt),
        )?.takeIf { it.results != null } ?: throw ApiException(
            502, "服务器未返回邮件列表", ApiStage.USER_MAIL, "/api/mails",
        )
    }

    /** Single raw mail. Returns null when it no longer exists (HTTP 200 + `null`). */
    suspend fun getRawMail(baseUrl: String, jwt: String, sitePassword: String, mailId: Long): MailRow? =
        client.get(
            baseUrl = baseUrl,
            path = "/api/mail/$mailId",
            type = MailRow::class.java,
            stage = ApiStage.USER_MAIL,
            auth = ApiClient.Auth(sitePassword = sitePassword, mailboxJwt = jwt),
        )

    suspend fun deleteMail(baseUrl: String, jwt: String, sitePassword: String, mailId: Long): Boolean =
        client.delete(
            baseUrl = baseUrl,
            path = "/api/mails/$mailId",
            type = SuccessResponse::class.java,
            stage = ApiStage.USER_MAIL,
            auth = ApiClient.Auth(sitePassword = sitePassword, mailboxJwt = jwt),
        )?.success == true

    /** Parses a settings-shaped JSON document, used for cached capabilities. */
    fun parseSettings(json: String): OpenSettings? =
        runCatching { gson.fromJson(json, OpenSettings::class.java) }.getOrNull()

    companion object {
        /** The backend rejects `limit` outside 1..100 and has no default. */
        const val MAX_PAGE_SIZE = 100
        const val DEFAULT_PAGE_SIZE = 50
    }
}
