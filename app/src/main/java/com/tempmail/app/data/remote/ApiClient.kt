package com.tempmail.app.data.remote

import com.google.gson.Gson
import com.google.gson.JsonIOException
import com.google.gson.JsonParseException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * The single HTTP entry point.
 *
 * Design notes tied to this specific backend:
 *
 *  - Error bodies are plain text, so failures throw [ApiException] carrying the
 *    raw body instead of a parsed message.
 *  - `GET /api/parsed_mail/:id` returns `HTTP 200` with a literal `null` body
 *    when the mail is gone, so a null deserialization result is meaningful and
 *    must not be treated as an error.
 *  - `Content-Type: application/json` is sent even on GET requests. The backend
 *    does not require it, but sending it uniformly matches the reference client
 *    and avoids surprises with intermediaries.
 *  - `x-custom-auth` must accompany **every** path except `/open_api/\*` and
 *    `/telegram/\*` when the deployment sets `PASSWORDS`.
 */
class ApiClient(
    private val gson: Gson = Gson(),
    timeoutSeconds: Long = DEFAULT_TIMEOUT_SECONDS,
) {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .writeTimeout(timeoutSeconds, TimeUnit.SECONDS)
        .callTimeout(timeoutSeconds + 5, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /**
     * Credentials attached to every request.
     *
     * `adminPassword` is the RAW admin password (sent as `x-admin-auth`), while
     * `mailboxJwt` is the per-address JWT (sent as `Authorization: Bearer`).
     */
    data class Auth(
        val sitePassword: String = "",
        val adminPassword: String = "",
        val mailboxJwt: String = "",
    )

    // ---- public request helpers -------------------------------------------

    fun <T> get(
        baseUrl: String,
        path: String,
        type: Class<T>,
        stage: ApiStage,
        auth: Auth = Auth(),
        adminRequest: Boolean = false,
    ): T? = parse(
        execute(baseUrl, path, "GET", null, stage, auth, adminRequest),
        type,
        path,
        stage,
    )

    fun <T> post(
        baseUrl: String,
        path: String,
        body: Any?,
        type: Class<T>,
        stage: ApiStage,
        auth: Auth = Auth(),
        adminRequest: Boolean = false,
    ): T? = parse(
        execute(baseUrl, path, "POST", body, stage, auth, adminRequest),
        type,
        path,
        stage,
    )

    fun <T> delete(
        baseUrl: String,
        path: String,
        type: Class<T>,
        stage: ApiStage,
        auth: Auth = Auth(),
        adminRequest: Boolean = false,
    ): T? = parse(
        execute(baseUrl, path, "DELETE", null, stage, auth, adminRequest),
        type,
        path,
        stage,
    )

    // ---- core -------------------------------------------------------------

    /**
     * Deserialises a response body, turning each failure mode into a distinct
     * [ApiException] instead of letting Gson throw something whose `message` may
     * be null (which previously surfaced to the user as "未知错误").
     *
     * A `null` return means the body was literally `null` or empty, which several
     * endpoints on this backend use deliberately (`/api/parsed_mail/:id` returns
     * HTTP 200 with a `null` body for a mail that no longer exists).
     */
    private fun <T> parse(bodyText: String?, type: Class<T>, path: String, stage: ApiStage): T? {
        if (bodyText == null || bodyText.isBlank()) return null
        val trimmed = bodyText.trim()

        // A frontend page served by a catch-all route looks exactly like this.
        if (trimmed.startsWith("<")) {
            throw ApiException(
                status = ApiException.STATUS_BAD_BODY,
                rawBody = trimmed.take(200),
                stage = stage,
                path = path,
            )
        }
        // A bare JSON literal `null` is a valid "nothing here" answer.
        if (trimmed == "null") return null

        val parsed = try {
            gson.fromJson(trimmed, type)
        } catch (e: JsonParseException) {
            throw ApiException(
                status = ApiException.STATUS_BAD_JSON,
                rawBody = trimmed.take(200),
                stage = stage,
                path = path,
                cause = e,
            )
        } catch (e: JsonIOException) {
            throw ApiException(
                status = ApiException.STATUS_BAD_JSON,
                rawBody = trimmed.take(200),
                stage = stage,
                path = path,
                cause = e,
            )
        }

        // Gson silently yields null when the JSON has the wrong shape entirely
        // (e.g. `[]` or `"text"` where an object was expected). Reporting that is
        // far more useful than returning null and letting the caller blame the
        // network.
        if (parsed == null && trimmed != "null") {
            throw ApiException(
                status = ApiException.STATUS_BAD_SHAPE,
                rawBody = trimmed.take(200),
                stage = stage,
                path = path,
            )
        }
        return parsed
    }

    /**
     * Runs one request and returns the response body, or `null` for an empty
     * body. Throws [ApiException] for a non-2xx status or a transport failure.
     */
    private fun execute(
        baseUrl: String,
        path: String,
        method: String,
        body: Any?,
        stage: ApiStage,
        auth: Auth,
        adminRequest: Boolean,
    ): String? {
        val normalized = normalizeBaseUrl(baseUrl)

        // Validate before handing the URL to OkHttp. Building a Request with a
        // malformed URL throws IllegalArgumentException from inside OkHttp, which
        // carries no useful message and previously reached the user as a generic
        // failure. Checking here turns it into something actionable.
        if (normalized.isEmpty() || normalized.toHttpUrlOrNull() == null) {
            throw ApiException(
                status = ApiException.STATUS_BAD_BASE_URL,
                rawBody = baseUrl,
                stage = stage,
                path = path,
            )
        }

        val url = normalized + path
        val builder = Request.Builder().url(url)

        // x-lang selects the language of the backend's plain-text errors.
        builder.header("x-lang", LANGUAGE)
        builder.header("Accept", "application/json, text/plain, */*")

        if (auth.sitePassword.isNotBlank()) {
            builder.header("x-custom-auth", auth.sitePassword)
        }
        if (adminRequest && auth.adminPassword.isNotBlank()) {
            builder.header("x-admin-auth", auth.adminPassword)
        }
        if (auth.mailboxJwt.isNotBlank()) {
            builder.header("Authorization", "Bearer ${auth.mailboxJwt}")
        }

        val requestBody = when (method) {
            "POST" -> {
                val json = if (body == null) "{}" else gson.toJson(body)
                json.toRequestBody(JSON_MEDIA_TYPE)
            }
            else -> null
        }
        builder.method(method, requestBody)

        val response: Response = try {
            client.newCall(builder.build()).execute()
        } catch (e: SocketTimeoutException) {
            throw ApiException.timeout(path, stage, e)
        } catch (e: UnknownHostException) {
            throw ApiException.network(path, stage, e)
        } catch (e: ConnectException) {
            throw ApiException.network(path, stage, e)
        } catch (e: SSLException) {
            throw ApiException.network(path, stage, e)
        } catch (e: IOException) {
            throw ApiException.network(path, stage, e)
        }

        response.use { res ->
            val text = try {
                res.body?.string().orEmpty()
            } catch (e: IOException) {
                throw ApiException.network(path, stage, e)
            }

            if (!res.isSuccessful) {
                throw ApiException(res.code, text, stage, path)
            }

            if (text.isBlank()) return null

            // HTML detection lives in parse(), which can label the failure
            // precisely ("this looks like a frontend page URL"). Doing it here as
            // well would overwrite that status with a generic 502.
            return text
        }
    }

    companion object {
        const val DEFAULT_TIMEOUT_SECONDS = 20L
        const val LANGUAGE = "zh"

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        /**
         * Normalises a user-typed server address:
         *  - trims whitespace
         *  - assumes `https://` when no scheme is given
         *  - drops trailing slashes so paths can be concatenated directly
         *  - returns "" for input that cannot become a usable base URL
         *
         * Two subtle traps are handled here, both of which produced a confusing
         * "network failure" for what is really bad input:
         *
         *  1. `https://` must not be stripped to `https:`, which is not a URL.
         *  2. A scheme-only value such as `https:` must be recognised as ALREADY
         *     having a scheme. Matching only on `https://` treated `https:` as a
         *     bare host and prefixed it, yielding `https://https:` — structurally
         *     valid (host "https"), so it was actually sent and then failed DNS
         *     resolution instead of being reported as malformed input.
         */
        fun normalizeBaseUrl(input: String): String {
            var value = input.trim()
            if (value.isEmpty()) return ""

            // Detect any `scheme:` form, with or without slashes.
            val hadScheme = SCHEME_REGEX.containsMatchIn(value)
            if (!hadScheme) value = "https://$value"

            value = value.trimEnd('/')

            // After stripping, a scheme with no host is unusable.
            if (value.matches(NOTHING_BUT_SCHEME)) return ""
            return value
        }

        /** `http:`, `https:`, or `scheme://` with no host. */
        private val NOTHING_BUT_SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.\\-]*:(//)?$")

        private val SCHEME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9+.\\-]*:")

        /** Cheap sanity check so obviously bad input is rejected locally. */
        fun looksLikeValidBaseUrl(input: String): Boolean {
            val normalized = normalizeBaseUrl(input)
            if (normalized.isEmpty()) return false
            val parsed = normalized.toHttpUrlOrNull() ?: return false
            return parsed.host.isNotBlank()
        }
    }
}
