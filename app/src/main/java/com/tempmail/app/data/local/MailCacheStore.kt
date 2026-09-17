package com.tempmail.app.data.local

import android.content.Context
import androidx.core.content.edit
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.tempmail.app.data.PasswordHash
import com.tempmail.app.data.model.Account
import com.tempmail.app.data.model.Message

/**
 * Per-mailbox offline cache and incremental-sync bookkeeping.
 *
 * The server is always the source of truth; this cache exists so that switching
 * mailboxes shows content immediately and so that a flaky network does not
 * empty the screen. Entries are trimmed to [MAX_CACHED] per mailbox.
 *
 * Keys are scoped by a hash of `baseUrl + address` so that the same address on
 * two different deployments never shares a cache.
 */
class MailCacheStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    private val gson = Gson()
    private val messageListType = object : TypeToken<List<Message>>() {}.type

    /**
     * Incremental-sync anchor: the highest numeric mail id already synced.
     *
     * The backend orders mail by `id desc`, and ids are monotonically
     * increasing, so "everything above this id is new" is exact. Timestamps are
     * deliberately never used as the cursor because D1 stores them with
     * one-second resolution and they are not unique.
     */
    fun readAnchor(account: Account): Long =
        prefs.getLong(anchorKey(account), 0L)

    fun writeAnchor(account: Account, maxId: Long) {
        if (maxId <= 0L) return
        prefs.edit { putLong(anchorKey(account), maxId) }
    }

    fun readMessages(account: Account): List<Message> {
        val json = prefs.getString(cacheKey(account), null) ?: return emptyList()
        return runCatching { gson.fromJson<List<Message>>(json, messageListType) }
            .getOrNull()
            .orEmpty()
            .sortedByDescending { it.id }
    }

    fun writeMessages(account: Account, messages: List<Message>) {
        val trimmed = messages.sortedByDescending { it.id }.take(MAX_CACHED)
        prefs.edit { putString(cacheKey(account), gson.toJson(trimmed)) }
    }

    /**
     * Atomically writes both the message list and the sync anchor.
     *
     * Without this, a crash between two separate edits would leave the anchor
     * advanced but the message list stale, causing new mail above the old
     * anchor to be silently skipped on the next launch. SharedPreferences
     * guarantees atomicity only within a single apply/commit call.
     */
    fun writeMessagesAndAnchor(account: Account, messages: List<Message>, maxId: Long) {
        val trimmed = messages.sortedByDescending { it.id }.take(MAX_CACHED)
        prefs.edit {
            putString(cacheKey(account), gson.toJson(trimmed))
            if (maxId > 0L) putLong(anchorKey(account), maxId)
        }
    }

    /**
     * Marks a message read. Read state is local only: the backend does expose an
     * `is_unread` column but no routed endpoint to update it, and the column is
     * missing on older revisions.
     */
    fun markRead(account: Account, messageId: Long) {
        val current = readMessages(account)
        val index = current.indexOfFirst { it.id == messageId }
        if (index < 0 || current[index].read) return
        val updated = current.toMutableList()
        updated[index] = updated[index].copy(read = true)
        writeMessages(account, updated)
    }

    fun markAllRead(account: Account) {
        val current = readMessages(account)
        if (current.none { !it.read }) return
        writeMessages(account, current.map { it.copy(read = true) })
    }

    fun clearAccount(account: Account) {
        prefs.edit {
            remove(cacheKey(account))
            remove(anchorKey(account))
        }
    }

    fun clearAll() = prefs.edit { clear() }

    private fun scope(account: Account): String =
        PasswordHash.sha256Hex(account.identityKey).take(24)

    private fun cacheKey(account: Account) = "cache_${scope(account)}"

    private fun anchorKey(account: Account) = "anchor_${scope(account)}"

    companion object {
        const val FILE_NAME = "tempmail_mail_cache"
        const val MAX_CACHED = 120
    }
}
