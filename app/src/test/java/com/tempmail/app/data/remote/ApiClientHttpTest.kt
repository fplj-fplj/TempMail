package com.tempmail.app.data.remote

import com.tempmail.app.data.model.Account
import com.tempmail.app.data.model.Message
import com.tempmail.app.mail.MailSyncEngine
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.BufferedInputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Exercises [ApiClient] against a real HTTP server on localhost.
 *
 * This test should have existed from the start: reading the code was not enough
 * to know how a wrong response body surfaces, and the user-visible symptom
 * ("entering the address shows an unknown error") came from exactly that path.
 *
 * `com.sun.net.httpserver` is not usable here — Android unit-test compilation
 * shadows the JDK platform classes — so the stub server is written on a raw
 * [ServerSocket]. It speaks just enough HTTP/1.1 to send a status, headers and a
 * body with `Content-Length`, which is all OkHttp needs.
 */
class ApiClientHttpTest {

    private lateinit var server: ServerSocket
    private var port: Int = 0
    private var running = true

    /** Path -> response. Unregistered paths return an HTML shell, like a SPA. */
    private val routes = mutableMapOf<String, StubResponse>()

    /** Headers of the most recent request, for assertion. */
    @Volatile
    private var lastRequestHeaders: Map<String, String> = emptyMap()

    private val requestSeen = CountDownLatch(1)

    private data class StubResponse(
        val status: Int,
        val body: String,
        val contentType: String = "application/json",
    )

    @Before
    fun startServer() {
        server = ServerSocket(0, 0, java.net.InetAddress.getByName("127.0.0.1"))
        port = server.localPort
        thread(isDaemon = true, name = "stub-http") {
            while (running) {
                val socket = try {
                    server.accept()
                } catch (e: Exception) {
                    return@thread
                }
                try {
                    handle(socket)
                } catch (e: Exception) {
                    // A failed stub interaction surfaces as an assertion failure
                    // in the test body rather than as a thread crash.
                } finally {
                    runCatching { socket.close() }
                }
            }
        }
    }

    @After
    fun stopServer() {
        running = false
        runCatching { server.close() }
    }

    private fun handle(socket: Socket) {
        val input = BufferedInputStream(socket.inputStream)
        val requestLine = readLine(input) ?: return
        val parts = requestLine.split(' ')
        val path = parts.getOrNull(1)?.substringBefore('?') ?: "/"

        // Drain headers, recording them.
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val idx = line.indexOf(':')
            if (idx > 0) {
                headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
        }
        lastRequestHeaders = headers
        requestSeen.countDown()

        val response = routes[path] ?: StubResponse(
            status = 200,
            body = "<!DOCTYPE html><html><head><title>Temp Mail</title></head><body></body></html>",
            contentType = "text/html",
        )

        val bytes = response.body.toByteArray(StandardCharsets.UTF_8)
        val head = buildString {
            append("HTTP/1.1 ").append(response.status).append(' ')
            append(statusText(response.status)).append("\r\n")
            append("Content-Type: ").append(response.contentType).append("\r\n")
            append("Content-Length: ").append(bytes.size).append("\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(StandardCharsets.US_ASCII)

        socket.getOutputStream().apply {
            write(head)
            write(bytes)
            flush()
        }
    }

    private fun readLine(input: BufferedInputStream): String? {
        val buffer = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (buffer.isEmpty()) null else buffer.toString()
            if (b == '\n'.code) return buffer.toString().removeSuffix("\r")
            buffer.append(b.toChar())
        }
    }

    private fun statusText(status: Int): String = when (status) {
        200 -> "OK"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        429 -> "Too Many Requests"
        500 -> "Internal Server Error"
        else -> "Status"
    }

    private fun baseUrl() = "http://127.0.0.1:$port"

    private fun client() = ApiClient(timeoutSeconds = 5)

    /** Minimal stand-in for the settings payload; only the fields under test. */
    private data class SettingsStub(
        val domains: List<String>? = null,
        val version: String? = null,
        val title: String? = null,
    )

    private fun getSettings(
        baseUrl: String = baseUrl(),
        path: String = "/open_api/settings",
        stage: ApiStage = ApiStage.SETTINGS,
        auth: ApiClient.Auth = ApiClient.Auth(),
    ): SettingsStub? = runBlocking {
        client().get(
            baseUrl = baseUrl,
            path = path,
            type = SettingsStub::class.java,
            stage = stage,
            auth = auth,
        )
    }

    private fun syncEngine() = MailSyncEngine(TempMailApi(client()))

    private fun account() = Account("test@example.com", "test-token", baseUrl = baseUrl())

    @Test
    fun rejectedSitePasswordFailsEvenWhenSettingsReturnHttp200() = runBlocking {
        routes["/open_api/settings"] = StubResponse(200, """{"needAuth":true,"domains":["example.com"]}""")
        for (password in listOf("", "incorrect")) {
            try {
                TempMailApi(client()).fetchOpenSettings(baseUrl(), password)
                fail("a protected site must not be reported as connected")
            } catch (e: ApiException) {
                assertTrue(e.isAuthFailure)
                assertEquals(ApiStage.SETTINGS, e.stage)
            }
        }
    }

    @Test
    fun settingsAcceptValidPasswordAndOlderWorkersWithoutAuthFlag() = runBlocking {
        val api = TempMailApi(client())
        routes["/open_api/settings"] = StubResponse(200, """{"needAuth":false,"domains":["example.com"]}""")
        assertEquals("example.com", api.fetchOpenSettings(baseUrl(), "test").usableDomains.single())
        assertEquals("test", lastRequestHeaders["x-custom-auth"])
        routes["/open_api/settings"] = StubResponse(200, """{"domains":["example.com"]}""")
        assertEquals("example.com", api.fetchOpenSettings(baseUrl(), "").usableDomains.single())
    }

    @Test
    fun languageChangesApplyToTheNextRequest() = runBlocking {
        var selected = "zh"
        val api = TempMailApi(ApiClient(language = { selected }))
        routes["/open_api/settings"] = StubResponse(200, """{"domains":["example.com"]}""")
        for (language in listOf("zh", "en", "zh")) {
            selected = language
            api.fetchOpenSettings(baseUrl(), "")
            assertEquals(language, lastRequestHeaders["x-lang"])
        }
    }

    @Test
    fun pollingReconcilesAnExplicitlyClearedInbox() = runBlocking {
        routes["/api/parsed_mails"] = StubResponse(200, """{"results":[],"count":0}""")
        val result = syncEngine().fetchNewMessages(account(), "", 101L)
        assertTrue(result.merge(listOf(Message(101))).isEmpty())
        assertEquals(0L, result.maxId)
    }

    @Test
    fun fullSyncDropsDeletedMailAndRetainsReadFlags() = runBlocking {
        routes["/api/parsed_mails"] = StubResponse(200, """{"results":[{"id":2,"subject":"updated"}],"count":1}""")
        val result = syncEngine().fetchAll(account(), "")
        val messages = result.merge(listOf(Message(1), Message(2, read = true)))
        assertEquals("updated", messages.single().subject)
        assertTrue(messages.single().read)
        assertEquals(2L, result.maxId)
    }

    @Test
    fun emptyMailboxResetsAnchorAfterRawFallback() = runBlocking {
        routes["/api/parsed_mails"] = StubResponse(404, "not implemented")
        routes["/api/mails"] = StubResponse(200, """{"results":[],"count":0}""")
        val result = syncEngine().fetchAll(account(), "")
        assertTrue(result.usedRawFallback)
        assertTrue(result.merge(listOf(Message(42))).isEmpty())
        assertEquals(0L, result.maxId)
    }

    @Test
    fun incrementalAndCappedSyncPreserveOlderHistory() = runBlocking {
        routes["/api/parsed_mails"] = StubResponse(200, """{"results":[{"id":151}],"count":151}""")
        val previous = (150L downTo 1L).map { Message(it) }
        val engine = syncEngine()
        val delta = engine.fetchNewMessages(account(), "", 150L)
        assertEquals(151, delta.merge(previous).size)
        val capped = engine.fetchAll(account(), "", pageSize = 1, maxPages = 1)
        assertEquals(151, capped.merge(previous).size)
    }

    @Test
    fun malformedPageCannotClearInbox() = runBlocking {
        routes["/api/parsed_mails"] = StubResponse(200, "{}")
        routes["/api/mails"] = StubResponse(200, "null")
        try {
            syncEngine().fetchAll(account(), "")
            fail("missing results must fail sync")
        } catch (e: ApiException) {
            assertEquals(502, e.status)
        }
    }

    // ---- the reported scenario -------------------------------------------

    @Test
    fun `an html page is diagnosed as a frontend url, never an unknown error`() {
        // No route registered, so the catch-all answers with the HTML shell --
        // exactly what pointing the field at a web frontend produces.
        try {
            getSettings()
            fail("expected an ApiException")
        } catch (e: ApiException) {
            assertEquals(ApiException.STATUS_BAD_BODY, e.status)
            val message = e.userMessage()
            assertTrue(
                "should point at the frontend-URL mistake, was: $message",
                message.contains("前端页面地址"),
            )
            assertTrue("must not be the old undiagnosable text, was: $message", !message.contains("未知错误"))
        }
    }

    // ---- other response shapes -------------------------------------------

    @Test
    fun `a valid settings body parses`() {
        routes["/open_api/settings"] =
            StubResponse(200, """{"domains":["a.com"],"version":"v1.12.0","title":"Mail"}""")

        val settings = getSettings()
        assertEquals(listOf("a.com"), settings?.domains)
        assertEquals("v1.12.0", settings?.version)
        assertEquals("Mail", settings?.title)
    }

    @Test
    fun `invalid json is reported as unparseable`() {
        routes["/open_api/settings"] = StubResponse(200, "{not json at all")
        try {
            getSettings()
            fail("expected an ApiException")
        } catch (e: ApiException) {
            assertEquals(ApiException.STATUS_BAD_JSON, e.status)
            assertTrue(e.userMessage().contains("JSON"))
        }
    }

    @Test
    fun `a json array where an object belongs is reported specifically`() {
        routes["/open_api/settings"] = StubResponse(200, "[]")
        try {
            getSettings()
            fail("expected an ApiException")
        } catch (e: ApiException) {
            assertTrue(
                "expected a specific diagnosis, got ${e.status}",
                e.status == ApiException.STATUS_BAD_SHAPE ||
                    e.status == ApiException.STATUS_BAD_JSON,
            )
        }
    }

    @Test
    fun `a literal null body is a normal empty result`() {
        // `/api/parsed_mail/:id` answers HTTP 200 with `null` for a gone mail, so
        // this must remain a null result and not an error.
        routes["/api/settings"] = StubResponse(200, "null")
        val result = getSettings(path = "/api/settings", stage = ApiStage.USER_MAIL)
        assertNull(result)
    }

    @Test
    fun `plain text errors keep the server text`() {
        routes["/api/settings"] = StubResponse(401, "Invalid address credential", "text/plain")
        try {
            getSettings(path = "/api/settings", stage = ApiStage.USER_MAIL)
            fail("expected an ApiException")
        } catch (e: ApiException) {
            assertEquals(401, e.status)
            assertTrue(e.isAuthFailure)
            assertTrue(
                "server text must survive",
                e.userMessage().contains("Invalid address credential"),
            )
        }
    }

    @Test
    fun `a rate limit is recognised`() {
        routes["/open_api/settings"] = StubResponse(429, "IP=1.2.3.4 Rate limit exceeded", "text/plain")
        try {
            getSettings()
            fail("expected an ApiException")
        } catch (e: ApiException) {
            assertTrue(e.isRateLimited)
            assertTrue(e.userMessage().contains("限流"))
        }
    }

    // ---- url handling -----------------------------------------------------

    @Test
    fun `an unusable base url is rejected before any request`() {
        for (bad in listOf("https:", "", "   ", "::::", "https:// mail.example.com")) {
            val normalized = ApiClient.normalizeBaseUrl(bad)
            try {
                getSettings(baseUrl = bad)
                fail("expected an ApiException for base url '$bad' (normalized='$normalized')")
            } catch (e: ApiException) {
                assertEquals(
                    "base url '$bad' normalized to '$normalized' should be BAD_BASE_URL",
                    ApiException.STATUS_BAD_BASE_URL,
                    e.status,
                )
                assertTrue(e.userMessage().contains("API 地址格式不正确"))
            }
        }
    }

    @Test
    fun `a trailing slash is stripped so the path is not doubled`() {
        routes["/open_api/settings"] = StubResponse(200, """{"domains":["a.com"]}""")
        // A doubled path would miss the route and return the HTML catch-all.
        val settings = getSettings(baseUrl = "http://127.0.0.1:$port/")
        assertEquals(listOf("a.com"), settings?.domains)
    }

    // ---- headers ----------------------------------------------------------

    @Test
    fun `site password is sent and admin password is not leaked onto api calls`() {
        routes["/open_api/settings"] = StubResponse(200, """{"domains":["a.com"]}""")
        getSettings(auth = ApiClient.Auth(sitePassword = "site-pw", adminPassword = "admin-pw"))
        assertTrue(
            "test never reached the stub server",
            requestSeen.await(5, TimeUnit.SECONDS),
        )
        assertEquals("site-pw", lastRequestHeaders["x-custom-auth"])
        assertNull("admin header must not appear on a non-admin request", lastRequestHeaders["x-admin-auth"])
        assertEquals("zh", lastRequestHeaders["x-lang"])
    }

    @Test
    fun `the mailbox jwt is sent as a bearer token`() {
        routes["/api/settings"] = StubResponse(200, """{"domains":[]}""")
        getSettings(
            path = "/api/settings",
            stage = ApiStage.USER_MAIL,
            auth = ApiClient.Auth(mailboxJwt = "jwt-value"),
        )
        assertTrue(requestSeen.await(5, TimeUnit.SECONDS))
        assertEquals("Bearer jwt-value", lastRequestHeaders["authorization"])
    }

    // ---- error description helper ----------------------------------------

    @Test
    fun `describeForUser keeps the exception kind when there is no message`() {
        val described = ApiException.describeForUser(NullPointerException())
        assertTrue("should name the class, was: $described", described.contains("NullPointerException"))
        assertTrue("should admit the missing message, was: $described", described.contains("无消息"))
    }

    @Test
    fun `describeForUser includes the message when present`() {
        val described = ApiException.describeForUser(IllegalStateException("boom"))
        assertTrue(described.contains("IllegalStateException"))
        assertTrue(described.contains("boom"))
    }
}
