package com.tempmail.app.mail

import com.tempmail.app.data.model.Account
import com.tempmail.app.data.model.MailRow
import com.tempmail.app.data.model.Message
import com.tempmail.app.data.remote.ApiException
import com.tempmail.app.data.remote.TempMailApi

/**
 * Incremental mailbox synchronisation.
 *
 * The cursor is the **highest numeric mail id already seen**. The backend orders
 * mail by `id desc` and ids increase monotonically, so walking pages until a row
 * with `id <= anchor` appears yields exactly the new mail and nothing else.
 * Timestamps are never used as the cursor: D1 stores them at one-second
 * resolution, so they are neither unique nor reliable as an ordering key.
 *
 * Three details of this backend drive the implementation:
 *
 *  - `limit` must be sent explicitly and be within 1..100.
 *  - `count` is only computed for `offset == 0`; later pages report 0. The total
 *    is therefore captured from the first page only.
 *  - `/api/parsed_mails` may not exist on older self-hosted deployments (404),
 *    in which case `/api/mails` plus local MIME parsing is used instead.
 */
class MailSyncEngine(private val api: TempMailApi) {

    data class SyncResult(
        // New messages only (id > anchor), newest first.
        val newMessages: List<Message>,
        // Highest id observed in this pass; feed back as the next anchor.
        val maxId: Long,
        // Total mail count, only known when the first page was fetched.
        val totalCount: Int?,
        // True when the deployment lacked the parsed endpoint and MIME parsing was used.
        val usedRawFallback: Boolean,
        val completeSnapshot: Boolean,
    ) {
        fun merge(existing: List<Message>): List<Message> {
            if (!completeSnapshot && newMessages.isEmpty()) return existing
            val previous = existing.associateBy { it.id }
            val merged = if (completeSnapshot) mutableMapOf() else previous.toMutableMap()
            for (message in newMessages) {
                merged[message.id] = if (previous[message.id]?.read == true) {
                    message.copy(read = true)
                } else {
                    message
                }
            }
            return merged.values.sortedByDescending { it.id }
        }
    }

    /** One page of mail plus whether more pages exist. */
    data class Page(
        val rows: List<MailRow>,
        val totalCount: Int?,
        val usedRawFallback: Boolean,
    ) {
        val isEmpty: Boolean get() = rows.isEmpty()
    }

    /**
     * Fetches mail newer than [sinceId].
     *
     * Stops early as soon as a row at or below the anchor is encountered, which
     * is the whole point of an id-ordered listing: with a warm anchor a poll
     * costs exactly one request.
     */
    suspend fun fetchNewMessages(
        account: Account,
        sitePassword: String,
        sinceId: Long,
        pageSize: Int = PAGE_SIZE,
        maxPages: Int = MAX_PAGES,
    ): SyncResult {
        val collected = LinkedHashMap<Long, Message>()
        var maxId = sinceId
        var totalCount: Int? = null
        var usedRawFallback = false
        var offset = 0
        var reachedEnd = false

        for (pageIndex in 0 until maxPages) {
            val page = fetchPage(account, sitePassword, pageSize, offset)
            usedRawFallback = usedRawFallback || page.usedRawFallback
            // Only the first page reports a real count.
            if (pageIndex == 0) totalCount = page.totalCount

            if (page.isEmpty) {
                // A server-side inbox clear invalidates the old cursor, even on a poll.
                if (pageIndex == 0 && totalCount == 0) {
                    return SyncResult(emptyList(), 0L, 0, usedRawFallback, completeSnapshot = true)
                }
                reachedEnd = true
                break
            }

            var reachedKnownMail = false
            for (row in page.rows) {
                require(row.id > 0) { "服务器返回的邮件 ID 无效" }
                if (row.id > maxId) maxId = row.id
                if (row.id <= sinceId) {
                    reachedKnownMail = true
                } else if (!collected.containsKey(row.id)) {
                    collected[row.id] = MimeParser.parse(row)
                }
            }

            // Anything older than the anchor is already known; stop paging.
            if (reachedKnownMail) break
            if (page.rows.size < pageSize || collected.size == totalCount) {
                reachedEnd = true
                break
            }
            offset += page.rows.size
        }

        return SyncResult(
            newMessages = collected.values.sortedByDescending { it.id },
            maxId = maxId,
            totalCount = totalCount,
            usedRawFallback = usedRawFallback,
            completeSnapshot = sinceId == 0L && reachedEnd && (totalCount ?: 0) <= collected.size,
        )
    }

    /**
     * Fetches a single page, transparently falling back to raw MIME when the
     * server-side parsed endpoints are unavailable.
     */
    suspend fun fetchPage(
        account: Account,
        sitePassword: String,
        pageSize: Int = PAGE_SIZE,
        offset: Int = 0,
    ): Page {
        val parsed = api.listParsedMails(
            baseUrl = account.baseUrl,
            jwt = account.jwt,
            sitePassword = sitePassword,
            limit = pageSize,
            offset = offset,
        )
        if (parsed != null) {
            return Page(
                rows = parsed.rows,
                totalCount = parsed.countForPage(offset),
                usedRawFallback = false,
            )
        }

        val raw = api.listRawMails(
            baseUrl = account.baseUrl,
            jwt = account.jwt,
            sitePassword = sitePassword,
            limit = pageSize,
            offset = offset,
        )
        return Page(
            rows = raw.rows,
            totalCount = raw.countForPage(offset),
            usedRawFallback = true,
        )
    }

    /**
     * Loads one message in full.
     *
     * List responses from `/admin/mails` already carry `raw`, but the user-facing
     * list may have been served by the parsed endpoint, so the detail view
     * re-fetches by id to guarantee HTML/text are present. A `null` result means
     * the mail was deleted server-side; callers treat that as "remove from list".
     */
    suspend fun fetchMessage(account: Account, sitePassword: String, mailId: Long): Message? {
        val row = api.getRawMail(
            baseUrl = account.baseUrl,
            jwt = account.jwt,
            sitePassword = sitePassword,
            mailId = mailId,
        ) ?: return null
        return MimeParser.parse(row)
    }

    /**
     * Fetches every page of mail, newest first, up to [maxPages]. Used for the
     * initial load when no anchor exists yet.
     */
    suspend fun fetchAll(
        account: Account,
        sitePassword: String,
        pageSize: Int = PAGE_SIZE,
        maxPages: Int = MAX_PAGES,
    ): SyncResult = fetchNewMessages(account, sitePassword, 0L, pageSize, maxPages)

    /**
     * Retry delay for the next poll after a failure.
     *
     * Backs off from 3s to 10s. A 429 is treated the same way but never retried
     * more aggressively than the cap, and an auth failure is *not* retried —
     * the credential is wrong and polling again cannot fix it.
     */
    fun nextRetryDelayMillis(failureCount: Int, lastError: Throwable?): Long {
        if (lastError is ApiException && lastError.isAuthFailure) return NO_RETRY
        val step = failureCount.coerceIn(1, 4)
        return (BASE_RETRY_MILLIS * step).coerceAtMost(MAX_RETRY_MILLIS)
    }

    companion object {
        /** Within the backend's mandatory 1..100 range. */
        const val PAGE_SIZE = 50
        const val MAX_PAGES = 40
        const val BASE_RETRY_MILLIS = 3_000L
        const val MAX_RETRY_MILLIS = 10_000L

        /** Sentinel meaning "do not schedule another attempt". */
        const val NO_RETRY = -1L
    }
}
