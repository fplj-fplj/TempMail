package com.tempmail.app.data.local

import android.content.Context
import androidx.core.content.edit
import com.tempmail.app.data.model.PollInterval

/**
 * Non-secret application preferences.
 *
 * Kept in its own SharedPreferences file so that the credential file can be
 * excluded from cloud backup independently (see res/xml/data_extraction_rules.xml).
 */
class AppPrefs(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    /**
     * The API base URL the user typed. Stored already normalised
     * (scheme present, no trailing slash).
     */
    var baseUrl: String
        get() = prefs.getString(KEY_BASE_URL, "").orEmpty()
        set(value) = prefs.edit { putString(KEY_BASE_URL, value) }

    /**
     * Language sent as `x-lang`, which selects the language of the backend's
     * plain-text error messages. "zh" keeps them readable for the primary user.
     */
    var language: String
        get() = prefs.getString(KEY_LANGUAGE, "zh").orEmpty()
        set(value) = prefs.edit { putString(KEY_LANGUAGE, value) }

    var pollIntervalSeconds: Int
        get() = prefs.getInt(KEY_POLL_INTERVAL, PollInterval.NORMAL.seconds)
        set(value) = prefs.edit { putInt(KEY_POLL_INTERVAL, value) }

    val pollInterval: PollInterval
        get() = PollInterval.fromSeconds(pollIntervalSeconds)

    /** Last successfully probed capabilities, serialised by the repository. */
    var cachedDomainsJson: String
        get() = prefs.getString(KEY_CACHE_DOMAINS, "").orEmpty()
        set(value) = prefs.edit { putString(KEY_CACHE_DOMAINS, value) }

    var cachedVersion: String
        get() = prefs.getString(KEY_CACHE_VERSION, "").orEmpty()
        set(value) = prefs.edit { putString(KEY_CACHE_VERSION, value) }

    /** Set once the user has completed first-run setup. */
    var setupComplete: Boolean
        get() = prefs.getBoolean(KEY_SETUP_COMPLETE, false)
        set(value) = prefs.edit { putBoolean(KEY_SETUP_COMPLETE, value) }

    /**
     * Mirrors the backend's `DISABLE_ADMIN_PASSWORD_CHECK` flag, learned from
     * `/open_api/settings`. When true the `/admin/\*` routes accept anyone, which
     * is worth surfacing to the user rather than leaving them believing the
     * console is protected.
     */
    fun getAdminCheckDisabled(): Boolean = prefs.getBoolean(KEY_ADMIN_CHECK_DISABLED, false)

    fun setAdminCheckDisabled(value: Boolean) =
        prefs.edit { putBoolean(KEY_ADMIN_CHECK_DISABLED, value) }

    fun clear() = prefs.edit { clear() }

    companion object {
        const val FILE_NAME = "tempmail_prefs"
        private const val KEY_BASE_URL = "base_url"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_POLL_INTERVAL = "poll_interval_seconds"
        private const val KEY_CACHE_DOMAINS = "cache_domains"
        private const val KEY_CACHE_VERSION = "cache_version"
        private const val KEY_SETUP_COMPLETE = "setup_complete"
        private const val KEY_ADMIN_CHECK_DISABLED = "admin_check_disabled"
    }
}
