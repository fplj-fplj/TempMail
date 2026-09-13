package com.tempmail.app.data.model

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deserialization tests for the wire models.
 *
 * The backend has drifted across revisions (snake_case vs camelCase, `unknow`
 * vs `unknown`, fields added later), and a self-hosted deployment may be any
 * revision. Each test therefore pins behaviour for a shape actually seen in the
 * wild, so that a missing field degrades to a readable UI instead of a crash.
 */
class ModelParsingTest {

    private val gson = Gson()

    // ---- OpenSettings ------------------------------------------------------

    @Test
    fun `parses the public settings payload`() {
        val json = """
            {
              "title": "Temp Mail",
              "prefix": "",
              "minAddressLen": 1,
              "maxAddressLen": 30,
              "defaultDomains": ["a.com"],
              "domains": ["a.com", "b.com"],
              "randomSubdomainDomains": ["b.com"],
              "domainLabels": ["主域名", "备用"],
              "needAuth": true,
              "enableUserCreateEmail": true,
              "disableCustomAddressName": false,
              "enableAddressPassword": true,
              "cfTurnstileSiteKey": "0xABCDEF",
              "disableAdminPasswordCheck": true,
              "version": "v1.12.0"
            }
        """.trimIndent()

        val settings = gson.fromJson(json, OpenSettings::class.java)

        assertEquals("Temp Mail", settings.title)
        assertEquals(listOf("a.com", "b.com"), settings.usableDomains)
        assertTrue(settings.turnstileEnabled)
        assertTrue(settings.creationAllowed)
        assertFalse(settings.customNameDisabled)
        assertEquals(true, settings.enableAddressPassword)
        assertEquals(true, settings.disableAdminPasswordCheck)
        assertEquals("v1.12.0", settings.version)
    }

    @Test
    fun `falls back to default domains when domains is absent`() {
        val json = """{"defaultDomains":["only.com"]}"""
        val settings = gson.fromJson(json, OpenSettings::class.java)
        assertEquals(listOf("only.com"), settings.usableDomains)
    }

    @Test
    fun `prefers domains over default domains`() {
        val json = """{"domains":["main.com"],"defaultDomains":["fallback.com"]}"""
        val settings = gson.fromJson(json, OpenSettings::class.java)
        assertEquals(listOf("main.com"), settings.usableDomains)
    }

    @Test
    fun `treats a missing creation flag as allowed`() {
        // The server returns a real 403 if creation is disabled; assuming it is
        // allowed avoids hiding a feature because a flag was not reported.
        val settings = gson.fromJson("{}", OpenSettings::class.java)
        assertTrue(settings.creationAllowed)
        assertFalse(settings.turnstileEnabled)
        assertTrue(settings.usableDomains.isEmpty())
    }

    @Test
    fun `treats an explicit false creation flag as disabled`() {
        val settings = gson.fromJson(
            """{"enableUserCreateEmail":false}""",
            OpenSettings::class.java,
        )
        assertFalse(settings.creationAllowed)
    }

    @Test
    fun `ignores unknown fields`() {
        val settings = gson.fromJson(
            """{"somethingNew":{"nested":true},"domains":["x.com"]}""",
            OpenSettings::class.java,
        )
        assertEquals(listOf("x.com"), settings.usableDomains)
    }

    // ---- CreatedAddress ----------------------------------------------------

    @Test
    fun `parses all four fields of a created address`() {
        val json = """
            {"jwt":"eyJhbGciOiJIUzI1NiJ9.x.y","address":"abc@a.com","password":"k9m2p4x7","address_id":42}
        """.trimIndent()
        val created = gson.fromJson(json, CreatedAddress::class.java)

        assertEquals("abc@a.com", created.address)
        assertEquals(42L, created.addressId)
        assertEquals("k9m2p4x7", created.password)
    }

    @Test
    fun `accepts a null password when address passwords are disabled`() {
        val created = gson.fromJson(
            """{"jwt":"j","address":"abc@a.com","password":null,"address_id":1}""",
            CreatedAddress::class.java,
        )
        assertNull(created.password)
    }

    // ---- MailPage ----------------------------------------------------------

    @Test
    fun `parses the standard results and count envelope`() {
        val json = """
            {"results":[{"id":9,"source":"a@b.c","created_at":"2026-01-01 00:00:00"}],"count":17}
        """.trimIndent()
        val page = gson.fromJson(json, MailPage::class.java)

        assertEquals(1, page.rows.size)
        assertEquals(9L, page.rows.first().id)
        assertEquals(17, page.countForPage(0))
    }

    @Test
    fun `count is only trusted for the first page`() {
        // The backend computes `count` only when offset == 0, so every later page
        // reports 0. Treating that zero as a real total would make the UI claim
        // the mailbox is empty, so countForPage() discards it.
        val firstPage = gson.fromJson("""{"results":[],"count":17}""", MailPage::class.java)
        assertEquals(17, firstPage.countForPage(0))

        val laterPage = gson.fromJson("""{"results":[],"count":0}""", MailPage::class.java)
        assertNull(laterPage.countForPage(50))
        assertEquals(0, laterPage.countForPage(0))
    }

    @Test
    fun `parses attachments on a parsed mail row`() {
        val json = """
            {"id":3,"subject":"Hi","html":"<p>x</p>","attachments":[
              {"filename":"a.pdf","mimeType":"application/pdf","disposition":"attachment","size":12345}
            ]}
        """.trimIndent()
        val row = gson.fromJson(json, MailRow::class.java)

        assertEquals(1, row.attachmentsOrEmpty.size)
        assertEquals("a.pdf", row.attachmentsOrEmpty.first().filename)
        assertEquals(12345L, row.attachmentsOrEmpty.first().size)
    }

    @Test
    fun `parses a raw mime row`() {
        val json = """{"id":5,"source":"x@y.z","raw":"From: a@b.c\r\n\r\nhello","created_at":"2026-01-01 00:00:00"}"""
        val row = gson.fromJson(json, MailRow::class.java)

        assertEquals(5L, row.id)
        assertNotNull(row.raw)
        assertTrue(row.raw!!.contains("hello"))
        assertTrue(row.attachmentsOrEmpty.isEmpty())
    }

    @Test
    fun `tolerates an unread flag of either type or absence`() {
        assertEquals(0, gson.fromJson("""{"id":1,"is_unread":0}""", MailRow::class.java).isUnread)
        assertNull(gson.fromJson("""{"id":1}""", MailRow::class.java).isUnread)
    }

    // ---- AddressLoginResponse ---------------------------------------------

    @Test
    fun `parses an address login response that has no address id`() {
        val response = gson.fromJson(
            """{"jwt":"token","address":"abc@a.com"}""",
            AddressLoginResponse::class.java,
        )
        assertEquals("token", response.jwt)
        assertEquals("abc@a.com", response.address)
    }
}
