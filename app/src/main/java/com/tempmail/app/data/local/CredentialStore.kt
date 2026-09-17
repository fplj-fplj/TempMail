package com.tempmail.app.data.local

import android.content.Context
import androidx.core.content.edit
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.tempmail.app.data.model.Account

// Secrets and mailbox records.
//
// This file holds the site password, the admin password and one JWT per saved
// mailbox, so it is listed as an excluded path in both
// `res/xml/backup_rules.xml` and `res/xml/data_extraction_rules.xml` and the
// application is marked `android:allowBackup="false"`.
//
// `androidx.security:security-crypto` (EncryptedSharedPreferences) is
// deliberately NOT used: it depends on the hardware keystore, which throws on
// some devices/ROMs, and a failure there would make saved mailboxes
// unrecoverable. The trade-off is documented in the README.
//
// NOTE: comments here use `//` rather than block comment syntax on purpose.
// Kotlin block comments NEST, and the text above contains `/*` inside paths such
// as devices/ROMs. In a block comment that opens a nested comment, so the
// comment's own terminator closes the nested level instead and the comment never
// ends - which makes the compiler reject the whole file. Line comments cannot
// nest, so they are safe with this kind of prose.
class CredentialStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    private val gson = Gson()
    private val accountListType = object : TypeToken<List<Account>>() {}.type

    // Guards every read-modify-write sequence on the accounts list. Without this,
    // concurrent upserts from the polling coroutine and the UI (or two polls
    // overlapping) can interleave as: A reads stale list -> B reads stale list
    // -> A writes [old + a] -> B writes [old + b], silently dropping 'a'.
    // SharedPreferences only guarantees atomicity of a single apply/commit, not
    // of a get-then-put pair.
    private val lock = Any()

    // ---- site / admin passwords -------------------------------------------

    // Sent as `x-custom-auth` on every request except `/open_api/*`.
    var sitePassword: String
        get() = prefs.getString(KEY_SITE_PASSWORD, "").orEmpty()
        set(value) = prefs.edit { putString(KEY_SITE_PASSWORD, value) }

    // Sent as `x-admin-auth` (raw, not hashed) on every `/admin/*` request.
    var adminPassword: String
        get() = prefs.getString(KEY_ADMIN_PASSWORD, "").orEmpty()
        set(value) = prefs.edit { putString(KEY_ADMIN_PASSWORD, value) }

    val hasAdminPassword: Boolean get() = adminPassword.isNotBlank()

    // ---- saved mailboxes --------------------------------------------------

    // All saved mailboxes.
    //
    // The admin password is a single value rather than per-account because the
    // admin console is a property of the deployment, not of a mailbox.
    var accounts: List<Account>
        get() = synchronized(lock) {
            val json = prefs.getString(KEY_ACCOUNTS, null) ?: return emptyList()
            runCatching { gson.fromJson<List<Account>>(json, accountListType) }
                .getOrNull()
                .orEmpty()
                .filter { it.address.isNotBlank() && it.jwt.isNotBlank() }
        }
        set(value) = synchronized(lock) {
            prefs.edit { putString(KEY_ACCOUNTS, gson.toJson(value)) }
        }

    // Identity key of the mailbox currently selected, or "" when none.
    var activeAccountKey: String
        get() = synchronized(lock) { prefs.getString(KEY_ACTIVE_ACCOUNT, "").orEmpty() }
        set(value) = synchronized(lock) { prefs.edit { putString(KEY_ACTIVE_ACCOUNT, value) } }

    // Inserts or replaces a mailbox, keyed by Account.identityKey, so
    // re-importing the same address on the same deployment updates the existing
    // record instead of creating a duplicate.
    fun upsertAccount(account: Account) = synchronized(lock) {
        val current = accounts.toMutableList()
        val index = current.indexOfFirst { it.identityKey == account.identityKey }
        if (index >= 0) current[index] = account else current.add(account)
        accounts = current
    }

    fun removeAccount(identityKey: String) = synchronized(lock) {
        accounts = accounts.filterNot { it.identityKey == identityKey }
        if (activeAccountKey == identityKey) {
            activeAccountKey = accounts.firstOrNull()?.identityKey.orEmpty()
        }
    }

    fun findAccount(identityKey: String): Account? = synchronized(lock) {
        accounts.firstOrNull { it.identityKey == identityKey }
    }

    fun activeAccount(): Account? = synchronized(lock) {
        val key = activeAccountKey
        if (key.isBlank()) return accounts.firstOrNull()
        accounts.firstOrNull { it.identityKey == key } ?: accounts.firstOrNull()
    }

    fun clearCredentials() = synchronized(lock) {
        prefs.edit {
            remove(KEY_SITE_PASSWORD)
            remove(KEY_ADMIN_PASSWORD)
        }
    }

    companion object {
        const val FILE_NAME = "tempmail_credentials"
        private const val KEY_SITE_PASSWORD = "site_password"
        private const val KEY_ADMIN_PASSWORD = "admin_password"
        private const val KEY_ACCOUNTS = "accounts"
        private const val KEY_ACTIVE_ACCOUNT = "active_account_key"
    }
}
