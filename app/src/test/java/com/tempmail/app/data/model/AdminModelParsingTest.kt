package com.tempmail.app.data.model

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Admin payload tests.
 *
 * Field naming on the admin surface is less consistent than on the public API,
 * so alternates are declared and exercised here. The two structural quirks of
 * this API are also pinned:
 *
 *  1. `GET /admin/address` deliberately omits the `password` column.
 *  2. `GET /admin/users/bind_address/:id` returns `{ results }` with no `count`.
 */
class AdminModelParsingTest {

    private val gson = Gson()

    @Test
    fun `parses the six statistics fields`() {
        val json = """
            {"mailCount":1234,"addressCount":56,"activeAddressCount7days":7,
             "activeAddressCount30days":22,"userCount":4,"sendMailCount":99}
        """.trimIndent()
        val stats = gson.fromJson(json, AdminStatistics::class.java)

        assertEquals(1234L, stats.mailCount)
        assertEquals(56L, stats.addressCount)
        assertEquals(7L, stats.activeAddressCount7Days)
        assertEquals(22L, stats.activeAddressCount30Days)
        assertEquals(4L, stats.userCount)
        assertEquals(99L, stats.sendMailCount)
    }

    @Test
    fun `leaves absent statistics null rather than inventing zero`() {
        // The dashboard renders "-" for null so a missing metric is visibly
        // missing instead of silently reported as zero.
        val stats = gson.fromJson("{}", AdminStatistics::class.java)
        assertNull(stats.mailCount)
        assertNull(stats.addressCount)
        assertNull(stats.userCount)
    }

    @Test
    fun `accepts snake_case statistic alternates from older revisions`() {
        val stats = gson.fromJson(
            """{"mail_count":10,"address_count":3,"user_count":1,"send_mail_count":2}""",
            AdminStatistics::class.java,
        )
        assertEquals(10L, stats.mailCount)
        assertEquals(3L, stats.addressCount)
        assertEquals(1L, stats.userCount)
        assertEquals(2L, stats.sendMailCount)
    }

    // ---- AdminAddress ------------------------------------------------------

    @Test
    fun `parses an admin address row with its counters`() {
        val json = """
            {"id":42,"name":"abc@a.com","created_at":"2026-01-01 00:00:00",
             "updated_at":"2026-01-02 00:00:00","source_meta":"web:1.2.3.4",
             "mail_count":12,"send_count":3}
        """.trimIndent()
        val address = gson.fromJson(json, AdminAddress::class.java)

        assertEquals(42L, address.id)
        assertEquals("abc@a.com", address.displayName)
        assertEquals(12L, address.mailCount)
        assertEquals(3L, address.sendCount)
        assertEquals("web:1.2.3.4", address.sourceMeta)
    }

    @Test
    fun `parses an admin address page envelope`() {
        val json = """{"results":[{"id":1,"name":"a@b.c"}],"count":250}"""
        val page = gson.fromJson(json, AdminAddressPage::class.java)
        assertEquals(1, page.rows.size)
        assertEquals(250, page.count)
    }

    @Test
    fun `parses an empty admin address page`() {
        val page = gson.fromJson("""{"results":[],"count":0}""", AdminAddressPage::class.java)
        assertTrue(page.rows.isEmpty())
    }

    // ---- AdminUser ---------------------------------------------------------

    @Test
    fun `parses an admin user row`() {
        val json = """
            {"id":7,"user_email":"u@example.com","created_at":"2026-01-01 00:00:00",
             "updated_at":"2026-01-05 00:00:00","role_text":"vip","address_count":3}
        """.trimIndent()
        val user = gson.fromJson(json, AdminUser::class.java)

        assertEquals(7L, user.id)
        assertEquals("u@example.com", user.displayEmail)
        assertEquals("vip", user.roleText)
        assertEquals(3L, user.addressCount)
    }

    @Test
    fun `accepts user field alternates`() {
        val user = gson.fromJson(
            """{"id":1,"email":"alt@example.com","addressCount":9,"role":"admin"}""",
            AdminUser::class.java,
        )
        assertEquals("alt@example.com", user.displayEmail)
        assertEquals(9L, user.addressCount)
        assertEquals("admin", user.roleText)
    }

    @Test
    fun `a user with no role reports a blank role rather than a default`() {
        val user = gson.fromJson("""{"id":1,"user_email":"a@b.c"}""", AdminUser::class.java)
        assertTrue(user.roleText.isNullOrBlank())
    }

    // ---- BindAddressResponse ----------------------------------------------

    @Test
    fun `parses a bind address response that has no count`() {
        // This is the only list endpoint without a count, so callers must not
        // rely on one; paging is driven by the number of rows returned.
        val json = """{"results":[{"id":1,"name":"a@b.c"},{"id":2,"name":"d@e.f"}]}"""
        val response = gson.fromJson(json, BindAddressResponse::class.java)
        assertEquals(2, response.rows.size)
    }

    @Test
    fun `tolerates a missing results array`() {
        val response = gson.fromJson("{}", BindAddressResponse::class.java)
        assertTrue(response.rows.isEmpty())
    }

    // ---- show_password -----------------------------------------------------

    @Test
    fun `parses a show password response containing only a jwt`() {
        val json = """{"jwt":"eyJhbGciOiJIUzI1NiJ9.abc.def"}"""
        val response = gson.fromJson(json, AdminShowPasswordResponse::class.java)
        assertEquals("eyJhbGciOiJIUzI1NiJ9.abc.def", response.jwt)
        assertNull(response.address)
    }
}
