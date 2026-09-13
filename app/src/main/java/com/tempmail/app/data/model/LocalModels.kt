package com.tempmail.app.data.model

/**
 * Local (never sent to the server) domain types.
 *
 * Note: `enumValues<T>()` is used instead of the `entries` property to stay
 * compatible with Kotlin 1.9 without requiring the 1.9 language-version flag.
 */

/**
 * A saved mailbox.
 *
 * The JWT is stored alongside it for simplicity, but the whole account list is
 * persisted in a credentials-scoped file that is excluded from cloud backup.
 */
data class Account(
    val address: String,
    val jwt: String,
    val addressId: Long? = null,
    /** SHA-256 hex of the one-time password returned at creation time, or null. */
    val passwordHash: String? = null,
    val createdAt: String = "",
    /**
     * The API base URL this account belongs to. A mailbox JWT is only valid on
     * the deployment that issued it, so every request must be scoped by this.
     */
    val baseUrl: String = "",
) {
    /**
     * Identity of a mailbox: the same address on a different deployment is a
     * different account. Used for upsert (rather than blindly appending) so
     * that re-importing does not create duplicates.
     */
    val identityKey: String
        get() = "${baseUrl.trim().lowercase()}::${address.trim().lowercase()}"
}

/** One selectable domain, paired with its display label by index. */
data class DomainOption(
    val domain: String,
    val label: String,
    val supportsRandomSubdomain: Boolean,
)

/** Result of probing a deployment with `GET /open_api/settings`. */
data class SiteCapabilities(
    val baseUrl: String,
    val title: String? = null,
    val version: String? = null,
    val domains: List<DomainOption> = emptyList(),
    val randomSubdomainDomains: List<String> = emptyList(),
    val needsSitePassword: Boolean = false,
    val turnstileEnabled: Boolean = false,
    val creationAllowed: Boolean = true,
    val customNameDisabled: Boolean = false,
    val adminPasswordCheckDisabled: Boolean = false,
    val addressPasswordEnabled: Boolean = false,
    val enableUserDeleteEmail: Boolean = false,
    val minAddressLen: Int = 1,
    val maxAddressLen: Int = 30,
    val prefix: String = "",
) {
    val hasDomains: Boolean get() = domains.isNotEmpty()
}

/** How often the inbox is polled while the app is in the foreground. */
enum class PollInterval(val seconds: Int, val label: String) {
    OFF(0, "关闭"),
    FAST(10, "10 秒"),
    NORMAL(30, "30 秒"),
    SLOW(60, "1 分钟"),
    LAZY(120, "2 分钟"),
    VERY_LAZY(300, "5 分钟");

    companion object {
        fun fromSeconds(seconds: Int): PollInterval =
            enumValues<PollInterval>().firstOrNull { it.seconds == seconds } ?: NORMAL
    }
}
