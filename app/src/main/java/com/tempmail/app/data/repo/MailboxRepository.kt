package com.tempmail.app.data.repo

import com.tempmail.app.data.AppTime
import com.tempmail.app.data.PasswordHash
import com.tempmail.app.data.local.AppPrefs
import com.tempmail.app.data.local.CredentialStore
import com.tempmail.app.data.local.MailCacheStore
import com.tempmail.app.data.model.Account
import com.tempmail.app.data.model.DomainOption
import com.tempmail.app.data.model.Message
import com.tempmail.app.data.model.OpenSettings
import com.tempmail.app.data.model.SiteCapabilities
import com.tempmail.app.data.remote.ApiClient
import com.tempmail.app.data.remote.ApiException
import com.tempmail.app.data.remote.ApiStage
import com.tempmail.app.data.remote.TempMailApi
import com.tempmail.app.mail.MailSyncEngine
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Everything the mailbox side of the app needs.
 *
 * State is exposed as [StateFlow]s so the Compose layer stays declarative, and
 * the server remains the source of truth: the local cache only ever fills gaps
 * (immediate render on switch) and stores read flags, which the backend has no
 * routed endpoint for.
 */
class MailboxRepository(
    private val prefs: AppPrefs,
    private val credentials: CredentialStore,
    private val cache: MailCacheStore,
    private val api: TempMailApi,
) {

    private val gson = Gson()
    private val syncEngine = MailSyncEngine(api)

    // ---- observable state -------------------------------------------------

    private val _capabilities = MutableStateFlow<SiteCapabilities?>(null)
    val capabilities: StateFlow<SiteCapabilities?> = _capabilities.asStateFlow()

    private val _accounts = MutableStateFlow<List<Account>>(emptyList())
    val accounts: StateFlow<List<Account>> = _accounts.asStateFlow()

    private val _activeAccount = MutableStateFlow<Account?>(null)
    val activeAccount: StateFlow<Account?> = _activeAccount.asStateFlow()

    private val _messages = MutableStateFlow<List<Message>>(emptyList())
    val messages: StateFlow<List<Message>> = _messages.asStateFlow()

    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()

    private val _lastSyncAt = MutableStateFlow(0L)
    val lastSyncAt: StateFlow<Long> = _lastSyncAt.asStateFlow()

    private val _totalCount = MutableStateFlow<Int?>(null)
    val totalCount: StateFlow<Int?> = _totalCount.asStateFlow()

    /** Set when the deployment lacks `/api/parsed_mails` and MIME parsing is in use. */
    private val _usingRawFallback = MutableStateFlow(false)
    val usingRawFallback: StateFlow<Boolean> = _usingRawFallback.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    val unreadCount: Int get() = _messages.value.count { !it.read }

    // ---- configuration ----------------------------------------------------

    val baseUrl: String get() = prefs.baseUrl

    var sitePassword: String
        get() = credentials.sitePassword
        set(value) {
            credentials.sitePassword = value.trim()
        }

    var language: String
        get() = prefs.language
        set(value) {
            prefs.language = value
        }

    /**
     * The configured API address, as observable state.
     *
     * This used to be a plain `get()` reading SharedPreferences, which the UI
     * sampled once with `remember`. Saving an address in Settings therefore did
     * not update the inbox, which kept claiming no server was configured until
     * the app was restarted.
     */
    private val _configured = MutableStateFlow(false)
    val configured: StateFlow<Boolean> = _configured.asStateFlow()

    fun updateBaseUrl(raw: String): Boolean {
        val normalized = ApiClient.normalizeBaseUrl(raw)
        if (normalized.isEmpty()) {
            _error.value = "请输入有效的 API 地址，例如 https://mail.example.com"
            return false
        }
        if (normalized != prefs.baseUrl) {
            _capabilities.value = null
            prefs.cachedDomainsJson = ""
            prefs.cachedVersion = ""
            prefs.setAdminCheckDisabled(false)
            prefs.setupComplete = false
        }
        prefs.baseUrl = normalized
        _configured.value = true
        _error.value = null
        return true
    }

    val isConfigured: Boolean get() = _configured.value

    /** Loads persisted state into the flows. Call once at startup. */
    fun loadFromStorage() {
        _accounts.value = credentials.accounts
        _configured.value = prefs.baseUrl.isNotBlank()
        val active = credentials.activeAccount()
        _activeAccount.value = active
        active?.let {
            _messages.value = cache.readMessages(it)
        }
    }

    fun clearError() {
        _error.value = null
    }

    fun clearNotice() {
        _notice.value = null
    }

    // ---- capability probing ----------------------------------------------

    /**
     * Probes the deployment with `GET /open_api/settings`, which is the only
     * endpoint usable before any mailbox exists.
     *
     * A blank site password is tried first; if the server answers 401 and the
     * user has a site password stored, that is reported as "site password
     * needed" rather than a generic failure, because the same 401 means
     * "wrong admin password" on `/admin/\*`.
     */
    suspend fun probeCapabilities(): SiteCapabilities? {
        val url = prefs.baseUrl
        if (url.isBlank()) {
            _error.value = "请先填写 API 地址"
            return null
        }
        // Reject unusable input here rather than letting OkHttp throw later with
        // an IllegalArgumentException that carries no useful message.
        if (!ApiClient.looksLikeValidBaseUrl(url)) {
            _error.value =
                "API 地址格式不正确：$url\n请填写完整地址，例如 https://mail.example.com"
            return null
        }
        return try {
            val settings = api.fetchOpenSettings(url, credentials.sitePassword)
                ?: throw ApiException(
                    status = 502,
                    rawBody = "empty settings response",
                    stage = ApiStage.SETTINGS,
                    path = "/open_api/settings",
                )
            val capabilities = toCapabilities(url, settings)
            _capabilities.value = capabilities
            prefs.cachedDomainsJson = gson.toJson(settings)
            prefs.cachedVersion = capabilities.version.orEmpty()
            if (!capabilities.hasDomains) {
                _error.value = "服务器未返回任何可用域名，请检查 Worker 的 DOMAINS 配置"
                return null
            }
            _error.value = null
            capabilities
        } catch (e: ApiException) {
            currentCoroutineContext().ensureActive()
            if (e.isAuthFailure && credentials.sitePassword.isBlank()) {
                _error.value = "服务器要求站点密码（x-custom-auth），请在设置中填写后重试"
            } else {
                _error.value = e.userMessage()
            }
            null
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            // Keep the exception KIND in the message. `Throwable.message` is null
            // for several common failures, which previously surfaced as the
            // undiagnosable "未知错误".
            _error.value = "检查服务器时出错：${ApiException.describeForUser(e)}"
            null
        }
    }

    /** Reads capabilities from cache so the UI can render offline. */
    fun cachedCapabilities(): SiteCapabilities? {
        val json = prefs.cachedDomainsJson
        if (json.isBlank()) return null
        val settings = api.parseSettings(json) ?: return null
        return toCapabilities(prefs.baseUrl, settings)
    }

    private fun toCapabilities(url: String, settings: OpenSettings): SiteCapabilities {
        val labels = settings.domainLabels.orEmpty()
        val randomDomains = settings.randomSubdomainDomains.orEmpty()
        val domains = settings.usableDomains.mapIndexed { index, domain ->
            DomainOption(
                domain = domain,
                // Labels are paired with domains by index, per the web frontend.
                label = labels.getOrNull(index)?.takeIf { it.isNotBlank() } ?: domain,
                supportsRandomSubdomain = randomDomains.contains(domain),
            )
        }
        return SiteCapabilities(
            baseUrl = url,
            title = settings.title,
            version = settings.version,
            domains = domains,
            randomSubdomainDomains = randomDomains,
            needsSitePassword = settings.needAuth == true,
            turnstileEnabled = settings.turnstileEnabled,
            creationAllowed = settings.creationAllowed,
            customNameDisabled = settings.customNameDisabled,
            adminPasswordCheckDisabled = settings.disableAdminPasswordCheck == true,
            addressPasswordEnabled = settings.enableAddressPassword == true,
            enableUserDeleteEmail = settings.enableUserDeleteEmail == true,
            minAddressLen = settings.minAddressLen ?: 1,
            maxAddressLen = settings.maxAddressLen ?: 30,
            prefix = settings.prefix.orEmpty(),
        )
    }

    // ---- mailbox creation -------------------------------------------------

    /**
     * Creates a mailbox.
     *
     * When [name] is null the **server** generates a random name, which is the
     * "one-tap random mailbox" path and the reason this app does not need to
     * invent a naming scheme of its own. The returned `address` is always stored
     * verbatim; it can differ from what was requested when the deployment
     * disables custom names or randomises a subdomain.
     */
    suspend fun createMailbox(
        name: String? = null,
        domain: String? = null,
        enableRandomSubdomain: Boolean = false,
    ): Account? {
        val url = prefs.baseUrl
        if (url.isBlank()) {
            _error.value = "请先填写 API 地址"
            return null
        }
        return try {
            _syncing.value = true
            val created = api.createAddress(
                baseUrl = url,
                sitePassword = credentials.sitePassword,
                name = name,
                domain = domain,
                enableRandomSubdomain = enableRandomSubdomain,
            )
            val address = created.address?.trim().orEmpty()
            val jwt = created.jwt?.trim().orEmpty()
            if (address.isEmpty() || jwt.isEmpty()) {
                _error.value = "服务器返回的邮箱信息不完整，无法保存"
                return null
            }
            val account = Account(
                address = address,
                jwt = jwt,
                addressId = created.addressId,
                // Only present when ENABLE_ADDRESS_PASSWORD is on. Hashed here
                // because the login endpoint compares SHA-256 hex.
                passwordHash = created.password?.takeIf { it.isNotBlank() }
                    ?.let { PasswordHash.sha256Hex(it) },
                createdAt = AppTime.nowIsoUtc(),
                baseUrl = url,
            )
            persistAccount(account)
            _notice.value = "已创建邮箱 $address"
            account
        } catch (e: ApiException) {
            currentCoroutineContext().ensureActive()
            _error.value = describeCreateFailure(e)
            null
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            _error.value = ApiException.describeForUser(e)
            null
        } finally {
            _syncing.value = false
        }
    }

    /**
     * Turns the create-address failures that actually happen into actionable
     * text. These are the real server strings for this backend.
     */
    private fun describeCreateFailure(e: ApiException): String {
        val body = e.rawBody
        return when {
            body.contains("Human verification", ignoreCase = true) ||
                body.contains("人机验证") ->
                "该部署启用了 Cloudflare Turnstile 人机验证，应用无法自动通过。" +
                    "请先在网页端创建邮箱，再用「凭证登录」导入。"

            body.contains("anonymous", ignoreCase = true) ||
                body.contains("NewAddressAnonymousDisabled", ignoreCase = true) ->
                "该部署禁止匿名创建邮箱，需要先在网页端注册账号后创建。"

            body.contains("disabled", ignoreCase = true) ->
                "该部署已禁用自行创建邮箱（ENABLE_USER_CREATE_EMAIL=false），请用管理员后台创建。"

            body.contains("blocked", ignoreCase = true) ->
                "该名称命中服务器黑名单，请换一个名称。"

            body.contains("Rate limit", ignoreCase = true) -> "创建请求过于频繁，已被限流，请稍后再试。"

            else -> e.userMessage()
        }
    }

    // ---- importing existing mailboxes ------------------------------------

    /**
     * Imports a mailbox from a pasted JWT.
     *
     * The credential is validated with `/open_api/credential_login` and then
     * `/api/settings` (which yields the address), so an expired or foreign
     * token fails here with a clear message instead of silently producing a
     * mailbox that never loads mail.
     */
    suspend fun importAccountByJwt(rawJwt: String): Account? {
        val url = prefs.baseUrl
        val jwt = rawJwt.trim()
        if (url.isBlank()) {
            _error.value = "请先填写 API 地址"
            return null
        }
        if (jwt.isEmpty()) {
            _error.value = "请输入邮箱凭证（JWT）"
            return null
        }
        return try {
            _syncing.value = true
            if (!api.verifyCredential(url, jwt, credentials.sitePassword)) {
                _error.value = "服务器未确认邮箱凭证有效"
                return null
            }
            val settings = api.fetchAddressSettings(url, jwt, credentials.sitePassword)
            val address = settings?.address?.trim().orEmpty()
            if (address.isEmpty()) {
                _error.value = "凭证有效，但无法读取到邮箱地址"
                return null
            }
            val account = Account(
                address = address,
                jwt = jwt,
                createdAt = AppTime.nowIsoUtc(),
                baseUrl = url,
            )
            persistAccount(account)
            _notice.value = "已导入邮箱 $address"
            account
        } catch (e: ApiException) {
            currentCoroutineContext().ensureActive()
            _error.value = e.userMessage()
            null
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            _error.value = ApiException.describeForUser(e)
            null
        } finally {
            _syncing.value = false
        }
    }

    /** Logs in with an address password; the password is SHA-256 hashed client-side. */
    suspend fun loginWithAddressPassword(email: String, plainPassword: String): Account? {
        val url = prefs.baseUrl
        if (url.isBlank()) {
            _error.value = "请先填写 API 地址"
            return null
        }
        return try {
            _syncing.value = true
            val response = api.addressLogin(url, credentials.sitePassword, email, plainPassword)
            val jwt = response.jwt?.trim().orEmpty()
            val address = response.address?.trim().orEmpty().ifBlank { email.trim() }
            if (jwt.isEmpty()) {
                _error.value = "登录失败：服务器未返回凭证"
                return null
            }
            val account = Account(
                address = address,
                jwt = jwt,
                passwordHash = PasswordHash.sha256Hex(plainPassword),
                createdAt = AppTime.nowIsoUtc(),
                baseUrl = url,
            )
            persistAccount(account)
            _notice.value = "已登录 $address"
            account
        } catch (e: ApiException) {
            currentCoroutineContext().ensureActive()
            _error.value = if (e.isAuthFailure) {
                "邮箱或密码不正确（密码错误时会返回 401）"
            } else {
                e.userMessage()
            }
            null
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            _error.value = ApiException.describeForUser(e)
            null
        } finally {
            _syncing.value = false
        }
    }

    private fun persistAccount(account: Account) {
        credentials.upsertAccount(account)
        _accounts.value = credentials.accounts
        switchAccount(account)
    }

    // Invalidate outstanding responses even when switching away and back to the same address.
    private var inboxRevision = 0L

    private fun resetInbox(account: Account?) {
        inboxRevision++
        _syncing.value = false
        _activeAccount.value = account
        _messages.value = account?.let { cache.readMessages(it) }.orEmpty()
        _totalCount.value = null
        _lastSyncAt.value = 0L
        _usingRawFallback.value = false
        _error.value = null
        _notice.value = null
    }

    fun switchAccount(account: Account) {
        credentials.activeAccountKey = account.identityKey
        resetInbox(account)
    }

    private fun sitePasswordFor(account: Account): String =
        if (ApiClient.normalizeBaseUrl(account.baseUrl) == prefs.baseUrl) credentials.sitePassword else ""

    /** Removes the mailbox locally only; nothing is deleted on the server. */
    fun removeAccountLocally(account: Account) {
        cache.clearAccount(account)
        credentials.removeAccount(account.identityKey)
        _accounts.value = credentials.accounts
        if (account.identityKey == _activeAccount.value?.identityKey) resetInbox(credentials.activeAccount())
    }

    /**
     * Deletes the mailbox on the server as well.
     *
     * Requires `ENABLE_USER_DELETE_EMAIL` on the deployment; a 403 is reported
     * verbatim. The local record is only removed after the server confirms.
     */
    suspend fun deleteAccountOnServer(account: Account): Boolean {
        return try {
            val ok = api.deleteAddress(account.baseUrl, account.jwt, sitePasswordFor(account))
            if (ok) {
                removeAccountLocally(account)
                _notice.value = "已删除邮箱 ${account.address}"
            } else {
                _error.value = "服务器未确认删除"
            }
            ok
        } catch (e: ApiException) {
            currentCoroutineContext().ensureActive()
            _error.value = e.userMessage()
            false
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            _error.value = ApiException.describeForUser(e)
            false
        }
    }

    // ---- synchronisation --------------------------------------------------

    /**
     * Polls for new mail.
     *
     * [full] forces a whole-history reload, used on first load (no anchor) and
     * after an explicit user refresh. Otherwise only mail above the stored
     * anchor is fetched, which is a single request in the steady state.
     */
    suspend fun sync(full: Boolean = false): Boolean {
        val account = _activeAccount.value ?: return false
        if (_syncing.value) return false
        val revision = inboxRevision
        return try {
            _syncing.value = true
            val anchor = if (full) 0L else cache.readAnchor(account)
            val password = sitePasswordFor(account)
            val result = withContext(Dispatchers.Default) {
                syncEngine.fetchNewMessages(account, password, anchor)
            }
            if (revision != inboxRevision) return false
            val merged = result.merge(_messages.value)
            if (result.completeSnapshot || result.newMessages.isNotEmpty()) {
                cache.writeMessagesAndAnchor(account, merged, result.maxId)
                _messages.value = merged
            }
            _usingRawFallback.value = result.usedRawFallback
            _totalCount.value = result.totalCount ?: merged.size
            _lastSyncAt.value = System.currentTimeMillis()
            _error.value = null
            true
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (revision == inboxRevision) _error.value = ApiException.describeForUser(e)
            false
        } finally {
            if (revision == inboxRevision) _syncing.value = false
        }
    }

    /** Loads a single mail in full, e.g. when the list only had a preview. */
    suspend fun loadMessageDetail(mailId: Long): Message? {
        val account = _activeAccount.value ?: return null
        return try {
            syncEngine.fetchMessage(account, sitePasswordFor(account), mailId)
        } catch (e: ApiException) {
            currentCoroutineContext().ensureActive()
            _error.value = e.userMessage()
            null
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            _error.value = ApiException.describeForUser(e)
            null
        }
    }

    fun markRead(messageId: Long) {
        val account = _activeAccount.value ?: return
        cache.markRead(account, messageId)
        _messages.value = _messages.value.map {
            if (it.id == messageId) it.copy(read = true) else it
        }
    }

    fun markAllRead() {
        val account = _activeAccount.value ?: return
        cache.markAllRead(account)
        _messages.value = _messages.value.map { it.copy(read = true) }
    }

    suspend fun deleteMessage(messageId: Long): Boolean {
        val account = _activeAccount.value ?: return false
        return try {
            val deleted = api.deleteMail(account.baseUrl, account.jwt, sitePasswordFor(account), messageId)
            if (account != _activeAccount.value) return false
            if (!deleted) {
                _error.value = "服务器未确认删除邮件"
                return false
            }
            inboxRevision++
            _syncing.value = false
            _totalCount.value = _totalCount.value?.let { (it - 1).coerceAtLeast(0) }
            _error.value = null
            val remaining = _messages.value.filterNot { it.id == messageId }
            cache.writeMessages(account, remaining)
            _messages.value = remaining
            true
        } catch (e: ApiException) {
            currentCoroutineContext().ensureActive()
            // 403 here means ENABLE_USER_DELETE_EMAIL is off on this deployment.
            _error.value = if (e.status == 403) {
                "该部署未开启用户删除邮件（ENABLE_USER_DELETE_EMAIL=false）"
            } else {
                e.userMessage()
            }
            false
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            _error.value = ApiException.describeForUser(e)
            false
        }
    }

    /** Verifies the active mailbox's JWT is still valid server-side. */
    suspend fun verifyActiveAccount(): Boolean {
        val account = _activeAccount.value ?: return false
        return try {
            api.fetchAddressSettings(account.baseUrl, account.jwt, sitePasswordFor(account)) != null
        } catch (e: ApiException) {
            currentCoroutineContext().ensureActive()
            _error.value = if (e.isAuthFailure) {
                "邮箱凭证已失效，请重新导入该邮箱"
            } else {
                e.userMessage()
            }
            false
        }
    }

    // ---- reset ------------------------------------------------------------

    fun wipeLocalData() {
        cache.clearAll()
        credentials.sitePassword = ""
        credentials.adminPassword = ""
        credentials.accounts = emptyList()
        credentials.activeAccountKey = ""
        prefs.clear()
        _accounts.value = emptyList()
        _configured.value = false
        _capabilities.value = null
        resetInbox(null)
    }
}
