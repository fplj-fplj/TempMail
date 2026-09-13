package com.tempmail.app.data.remote

import com.google.gson.Gson
import com.google.gson.JsonParseException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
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
    ): T? = execute(baseUrl, path, "GET", null, stage, auth, adminRequest)
        ?.let { body -> gson.fromJson(body, type) }

    fun <T> getList(
        baseUrl: String,
        path: String,
        elementType: java.lang.reflect.Type,
        stage: ApiStage,
        auth: Auth = Auth(),
        adminRequest: Boolean = false,
    ): List<T>? = execute(baseUrl, path, "GET", null, stage, auth, adminRequest)
        ?.let { body ->
            @Suppress("UNCHECKED_CAST")
            gson.fromJson<List<T>>(body, elementType) as List<T>
        }

    fun <T> post(
        baseUrl: String,
        path: String,
        body: Any?,
        type: Class<T>,
        stage: ApiStage,
        auth: Auth = Auth(),
        adminRequest: Boolean = false,
    ): T? = execute(baseUrl, path, "POST", body, stage, auth, adminRequest)
        ?.let { responseBody ->
            if (responseBody.isBlank()) null else gson.fromJson(responseBody, type)
        }

    fun <T> delete(
        baseUrl: String,
        path: String,
        type: Class<T>,
        stage: ApiStage,
        auth: Auth = Auth(),
        adminRequest: Boolean = false,
    ): T? = execute(baseUrl, path, "DELETE", null, stage, auth, adminRequest)
        ?.let { body -> if (body.isBlank()) null else gson.fromJson(body, type) }

    // ---- core -------------------------------------------------------------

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
        val url = normalizeBaseUrl(baseUrl) + path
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

            // Some proxies answer with an HTML error page; surface that as a
            // server-side problem rather than a confusing JSON parse crash.
            if (text.trimStart().startsWith("<")) {
                throw ApiException(
                    if (res.code == 200) 502 else res.code,
                    text,
                    stage,
                    path,
                )
            }
            return text
        }
    }

    /** Throws [ApiException] wrapping a JSON parse failure. */
    fun <T> parseOrThrow(body: String, type: Class<T>, path: String, stage: ApiStage): T? =
        try {
            gson.fromJson(body, type)
        } catch (e: JsonParseException) {
            throw ApiException(502, "unexpected response shape: ${body.take(200)}", stage, path, e)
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
         */
        fun normalizeBaseUrl(input: String): String {
            var value = input.trim()
            if (value.isEmpty()) return ""
            if (!value.startsWith("http://", ignoreCase = true) &&
                !value.startsWith("https://", ignoreCase = true)
            ) {
                value = "https://$value"
            }
            return value.trimEnd('/')
        }

        /** Cheap sanity check so obviously bad input is rejected locally. */
        fun looksLikeValidBaseUrl(input: String): Boolean {
            val normalized = normalizeBaseUrl(input)
            if (normalized.isEmpty()) return false
            val parsed = normalized.toHttpUrlOrNull() ?: return false
            return parsed.host.isNotBlank()
        }
    }
}
