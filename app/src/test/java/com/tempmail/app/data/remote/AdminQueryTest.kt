package com.tempmail.app.data.remote

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Query-parameter and URL tests.
 *
 * Two backend quirks are encoded here because getting either wrong produces a
 * silent behaviour change rather than an error:
 *
 *  - `sort_order` only understands the literal `ascend`; **any** other value,
 *    including `asc`/`ascending`, is treated as descending.
 *  - a base URL without a scheme is assumed to be HTTPS, and a trailing slash
 *    must be stripped so paths can be concatenated.
 */
class AdminQueryTest {

    @Test
    fun `descending is sent as descend`() {
        assertEquals("descend", SortDirection.DESC.apiValue)
    }

    @Test
    fun `ascending is sent as ascend not asc`() {
        // The backend compares against "ascend" exactly; "asc" would silently
        // yield descending order.
        assertEquals("ascend", SortDirection.ASC.apiValue)
    }

    @Test
    fun `direction toggles between the two values`() {
        assertEquals(SortDirection.ASC, SortDirection.DESC.toggled())
        assertEquals(SortDirection.DESC, SortDirection.ASC.toggled())
    }

    @Test
    fun `only whitelisted sort columns are offered`() {
        // Anything outside this set falls back to a.id server-side, so exposing
        // other columns would produce a sort control that does nothing.
        val expected = listOf(
            "id", "name", "created_at", "updated_at", "mail_count", "send_count",
        )
        assertEquals(expected, enumValues<AdminAddressSort>().map { it.apiValue })
    }
}

/** Base URL normalisation tests. */
class BaseUrlNormalizationTest {

    @Test
    fun hostWithPortAndPath() {
        assertEquals("https://mail.example.com:8443/api", ApiClient.normalizeBaseUrl("mail.example.com:8443/api/"))
        assertEquals("https://localhost:8787", ApiClient.normalizeBaseUrl("localhost:8787"))
    }

    @Test
    fun rejectsAmbiguousBaseUrls() {
        for (input in listOf("https:", "https://", "ftp://host", "host?a=b", "https://a@host", "host#section")) {
            assertEquals(input, "", ApiClient.normalizeBaseUrl(input))
        }
    }

    @Test
    fun `adds https when the scheme is missing`() {
        assertEquals("https://mail.example.com", ApiClient.normalizeBaseUrl("mail.example.com"))
    }

    @Test
    fun `keeps an explicit https scheme`() {
        assertEquals(
            "https://mail.example.com",
            ApiClient.normalizeBaseUrl("https://mail.example.com"),
        )
    }

    @Test
    fun `keeps an explicit http scheme for local development`() {
        // A local wrangler dev server is plain HTTP; silently upgrading it to
        // https would break it.
        assertEquals(
            "http://127.0.0.1:8787",
            ApiClient.normalizeBaseUrl("http://127.0.0.1:8787"),
        )
    }

    @Test
    fun `strips trailing slashes so paths concatenate cleanly`() {
        assertEquals(
            "https://mail.example.com",
            ApiClient.normalizeBaseUrl("https://mail.example.com/"),
        )
        assertEquals(
            "https://mail.example.com",
            ApiClient.normalizeBaseUrl("https://mail.example.com///"),
        )
    }

    @Test
    fun `trims surrounding whitespace`() {
        assertEquals(
            "https://mail.example.com",
            ApiClient.normalizeBaseUrl("  https://mail.example.com  "),
        )
    }

    @Test
    fun `preserves a path prefix for reverse-proxied deployments`() {
        assertEquals(
            "https://example.com/tempmail",
            ApiClient.normalizeBaseUrl("https://example.com/tempmail/"),
        )
    }

    @Test
    fun `returns empty for blank input`() {
        assertEquals("", ApiClient.normalizeBaseUrl(""))
        assertEquals("", ApiClient.normalizeBaseUrl("   "))
    }

    @Test
    fun `validates plausible urls`() {
        assertEquals(true, ApiClient.looksLikeValidBaseUrl("mail.example.com"))
        assertEquals(true, ApiClient.looksLikeValidBaseUrl("https://mail.example.com"))
        assertEquals(true, ApiClient.looksLikeValidBaseUrl("http://127.0.0.1:8787"))
    }

    @Test
    fun `rejects input with no host`() {
        assertEquals(false, ApiClient.looksLikeValidBaseUrl(""))
        assertEquals(false, ApiClient.looksLikeValidBaseUrl("   "))
    }
}
