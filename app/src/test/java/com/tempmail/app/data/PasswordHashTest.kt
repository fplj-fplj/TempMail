package com.tempmail.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Password hashing tests.
 *
 * These matter more than usual here: the backend does **not** hash on
 * `/api/address_login`, `/api/address_change_password` or
 * `/admin/address/:id/reset_password`, it compares/stores exactly what the
 * client sends. A wrong hash format produces an unexplained 401, so the exact
 * output is pinned against known vectors.
 */
class PasswordHashTest {

    @Test
    fun `matches the known vector for abc`() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            PasswordHash.sha256Hex("abc"),
        )
    }

    @Test
    fun `matches the known vector for the empty string`() {
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            PasswordHash.sha256Hex(""),
        )
    }

    @Test
    fun `hashes non-ascii input as utf8 bytes`() {
        // Consistent with the worker's crypto.subtle.digest over
        // new TextEncoder().encode(password), i.e. UTF-8.
        val hash = PasswordHash.sha256Hex("中文密码")
        assertEquals(64, hash.length)
        assertTrue(hash.matches(Regex("[0-9a-f]{64}")))
    }

    @Test
    fun `produces lowercase hex of fixed length`() {
        val hash = PasswordHash.sha256Hex("some-password")
        assertEquals(64, hash.length)
        assertTrue(hash.all { it in "0123456789abcdef" })
    }

    @Test
    fun `is stable across calls`() {
        assertEquals(
            PasswordHash.sha256Hex("repeatable"),
            PasswordHash.sha256Hex("repeatable"),
        )
    }
}

/** Timestamp handling tests, focused on the UTC-assumption trap. */
class AppTimeTest {

    @Test
    fun `parses a bare d1 timestamp as utc`() {
        val millis = AppTime.parseToEpochMillis("2026-01-31 12:34:56")
        assertNotNull(millis)
        // 2026-01-31T12:34:56Z
        assertEquals(1769862896000L, millis!!)
    }

    @Test
    fun `parses an iso timestamp with a trailing z`() {
        assertEquals(
            AppTime.parseToEpochMillis("2026-01-31 12:34:56"),
            AppTime.parseToEpochMillis("2026-01-31T12:34:56Z"),
        )
    }

    @Test
    fun `accepts fractional seconds`() {
        assertNotNull(AppTime.parseToEpochMillis("2026-01-31 12:34:56.789"))
    }

    @Test
    fun `respects an explicit numeric offset`() {
        // +08:00 is eight hours earlier in UTC than the same wall-clock time.
        val withOffset = AppTime.parseToEpochMillis("2026-01-31T12:34:56+08:00")
        val utc = AppTime.parseToEpochMillis("2026-01-31T04:34:56Z")
        assertEquals(utc, withOffset)
    }

    @Test
    fun `returns null for absent or unparseable values`() {
        assertNull(AppTime.parseToEpochMillis(null))
        assertNull(AppTime.parseToEpochMillis(""))
        assertNull(AppTime.parseToEpochMillis("not a date"))
    }

    @Test
    fun `falls back to the raw string when formatting an unparseable value`() {
        assertEquals("weird", AppTime.formatFull("weird"))
    }

    @Test
    fun `formats a full timestamp with a stable pattern`() {
        val formatted = AppTime.formatFull("2026-01-31 12:34:56")
        // Rendered in the device zone, so only the shape is asserted.
        assertTrue(
            "unexpected format: $formatted",
            formatted.matches(Regex("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}")),
        )
    }

    @Test
    fun `produces an iso string for now`() {
        val iso = AppTime.nowIsoUtc()
        assertTrue(iso.endsWith("Z"))
        assertNotNull(AppTime.parseToEpochMillis(iso))
    }
}
