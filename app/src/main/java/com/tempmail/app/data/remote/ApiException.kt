package com.tempmail.app.data.remote

// Where a request failed. The backend returns the *same* HTTP status for
// different credentials depending on the endpoint, so a status alone is not
// enough to tell the user which field to fix:
//
//  - 401 on `/open_api/settings` means the **site password** was rejected
//  - 401 on `/admin/\*`          means the **admin password** was rejected
//  - 401 on `/api/\*`            means the **mailbox JWT** is invalid
//
// NOTE: `//` is used rather than block comment syntax on purpose — the text above
// contains a slash-star, which would open a nested comment inside a block
// comment and leave it unterminated. See .tools/check-structure.js.
enum class ApiStage {
    SETTINGS,
    CREATE_ADDRESS,
    ADDRESS_LOGIN,
    USER_MAIL,
    ADMIN_AUTH,
    ADMIN,
    UNKNOWN,
}

/**
 * A failed request.
 *
 * Error bodies from this backend are **plain text**, not JSON (e.g.
 * `Invalid address credential`, `Invalid limit`, `Name is not match regex`),
 * so the raw body is preserved verbatim and shown to the user rather than being
 * parsed and lost.
 *
 * The negative `status` values below are *client-side* diagnoses: they mark a
 * response that was received but could not be used. They exist so the UI can say
 * something specific ("you probably entered the frontend page URL") instead of
 * collapsing into an unhelpful generic failure.
 */
class ApiException(
    val status: Int,
    val rawBody: String,
    val stage: ApiStage,
    val path: String,
    cause: Throwable? = null,
) : Exception(buildMessage(status, rawBody, path), cause) {

    /** True when the request never reached the server (DNS/TLS/timeout). */
    val isNetworkFailure: Boolean get() = status == STATUS_NETWORK

    val isTimeout: Boolean get() = status == STATUS_TIMEOUT

    val isRateLimited: Boolean get() = status == 429

    val isAuthFailure: Boolean get() = status == 401 || status == 403

    /**
     * True when the deployment does not implement the endpoint at all, which is
     * how an older self-hosted revision shows up (the parsed-mail endpoints were
     * added well after the original release).
     */
    val isNotImplemented: Boolean get() = status == 404 || status == 405 || status == 501

    val isServerError: Boolean get() = status >= 500

    /** A short, user-facing Chinese explanation with the server text appended. */
    fun userMessage(): String {
        val detail = rawBody.trim().take(300)
        val base = when {
            isNetworkFailure -> "无法连接服务器，请检查 API 地址与网络"
            isTimeout -> "请求超时，请检查网络或服务器状态"
            isRateLimited -> "请求过于频繁，已被服务器限流，请稍后再试"
            isNotImplemented -> "该部署版本不支持此接口（HTTP $status）"
            status == STATUS_BAD_BASE_URL -> "API 地址格式不正确"
            status == STATUS_BAD_BODY ->
                "服务器返回的不是接口数据。请确认填的是 Worker/API 地址，" +
                    "而不是网页版前端页面地址。"
            status == STATUS_BAD_JSON -> "服务器响应无法解析为 JSON"
            status == STATUS_BAD_SHAPE -> "服务器响应缺少必要字段，可能与客户端版本不匹配"
            isServerError -> "服务器错误（HTTP $status）"
            status == 400 -> "请求被拒绝（HTTP 400）"
            else -> "请求失败（HTTP $status）"
        }
        val hint = when (stage) {
            ApiStage.SETTINGS -> if (isAuthFailure) "：站点密码可能不正确" else ""
            ApiStage.ADMIN, ApiStage.ADMIN_AUTH ->
                if (isAuthFailure) "：管理员密码可能不正确" else ""
            ApiStage.USER_MAIL, ApiStage.ADDRESS_LOGIN ->
                if (isAuthFailure) "：邮箱凭证可能已失效，请重新导入" else ""
            else -> ""
        }
        return if (detail.isEmpty()) base + hint else "$base$hint\n$detail"
    }

    companion object {
        /** The request never reached the server. */
        const val STATUS_NETWORK = -1

        /** The request timed out. */
        const val STATUS_TIMEOUT = -2

        /** A response arrived, but its body was not JSON at all (e.g. an HTML page). */
        const val STATUS_BAD_BODY = -3

        /** The body looked like JSON but could not be parsed. */
        const val STATUS_BAD_JSON = -4

        /** The JSON parsed but did not have the expected shape. */
        const val STATUS_BAD_SHAPE = -5

        /** The configured base URL is unusable. */
        const val STATUS_BAD_BASE_URL = -6

        private fun buildMessage(status: Int, rawBody: String, path: String): String {
            val body = rawBody.trim().take(300)
            return "HTTP $status @ $path" + if (body.isEmpty()) "" else ": $body"
        }

        /**
         * Renders any throwable so the exception KIND survives.
         *
         * `Throwable.message` is null for several common failures (a bare
         * NullPointerException, NoSuchMethodError, some StackOverflowError), and
         * unrelated problems can share a class with a null message. Without the
         * class name the UI can only show "未知错误", which is undiagnosable —
         * and that is exactly what happened before this helper existed.
         */
        fun describeForUser(e: Throwable): String {
            if (e is ApiException) return e.userMessage()
            val kind = e::class.java.simpleName.ifBlank { e.javaClass.name }
            val detail = e.message?.trim().orEmpty()
            val causeKind = e.cause?.let { it::class.java.simpleName }
            return buildString {
                append(kind)
                when {
                    detail.isNotEmpty() -> append(": ").append(detail)
                    causeKind != null -> append("（由 ").append(causeKind).append(" 引起，无消息）")
                    else -> append("（无消息）")
                }
            }
        }

        fun network(path: String, stage: ApiStage, cause: Throwable) =
            ApiException(STATUS_NETWORK, cause.message.orEmpty(), stage, path, cause)

        fun timeout(path: String, stage: ApiStage, cause: Throwable) =
            ApiException(STATUS_TIMEOUT, "timeout", stage, path, cause)
    }
}
