package com.tempmail.app.data.repo

import com.tempmail.app.data.local.AppPrefs
import com.tempmail.app.data.local.CredentialStore
import com.tempmail.app.data.model.AdminAddress
import com.tempmail.app.data.model.AdminStatistics
import com.tempmail.app.data.model.AdminUser
import com.tempmail.app.data.model.UserRole
import com.tempmail.app.data.remote.AdminAddressSort
import com.tempmail.app.data.remote.AdminApi
import com.tempmail.app.data.remote.ApiException
import com.tempmail.app.data.remote.SortDirection
import com.tempmail.app.data.remote.TempMailApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The admin console state (tiers A, B and C).
 *
 * Auth notes: `/admin/\*` is authenticated by `x-admin-auth` carrying the **raw**
 * admin password, whereas `POST /open_api/admin_login` compares
 * `SHA-256(plaintext)`. [signIn] performs the hash-based check (which gives a
 * clean success/failure) and then stores the raw password for subsequent
 * requests.
 *
 * The admin console keeps its own loading state and does not share the
 * foreground mailbox polling: admin lists are large and would otherwise be
 * re-fetched every few seconds.
 */
class AdminRepository(
    private val prefs: AppPrefs,
    private val credentials: CredentialStore,
    private val adminApi: AdminApi,
    private val userApi: TempMailApi,
) {

    /** How many rows are appended per page in the admin lists. */
    private val pageSize: Int get() = 50

    // ---- state ------------------------------------------------------------

    private val _signedIn = MutableStateFlow(credentials.hasAdminPassword || prefs.getAdminCheckDisabled())
    val signedIn: StateFlow<Boolean> = _signedIn.asStateFlow()

    private val _statistics = MutableStateFlow<AdminStatistics?>(null)
    val statistics: StateFlow<AdminStatistics?> = _statistics.asStateFlow()

    private val _addresses = MutableStateFlow<List<AdminAddress>>(emptyList())
    val addresses: StateFlow<List<AdminAddress>> = _addresses.asStateFlow()

    private val _addressTotal = MutableStateFlow<Int?>(null)
    val addressTotal: StateFlow<Int?> = _addressTotal.asStateFlow()

    private val _users = MutableStateFlow<List<AdminUser>>(emptyList())
    val users: StateFlow<List<AdminUser>> = _users.asStateFlow()

    private val _userTotal = MutableStateFlow<Int?>(null)
    val userTotal: StateFlow<Int?> = _userTotal.asStateFlow()

    private val _roles = MutableStateFlow<List<UserRole>>(emptyList())
    val roles: StateFlow<List<UserRole>> = _roles.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _loadingMore = MutableStateFlow(false)
    val loadingMore: StateFlow<Boolean> = _loadingMore.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    /** True when the worker bypasses admin auth entirely (no password needed). */
    val adminCheckDisabled: Boolean get() = prefs.getAdminCheckDisabled()

    fun clearError() {
        _error.value = null
    }

    fun clearNotice() {
        _notice.value = null
    }

    // ---- auth -------------------------------------------------------------

    /**
     * Verifies then stores the admin password.
     *
     * When the deployment sets `DISABLE_ADMIN_PASSWORD_CHECK=true`, `/admin/\*`
     * is open to anyone and `/open_api/admin_login` would reject any password.
     * Rather than declaring a correct password wrong, that case is detected by
     * probing `/admin/statistics` with the header directly.
     */
    suspend fun signIn(plainPassword: String): Boolean {
        val password = plainPassword.trim()
        if (password.isEmpty() && !adminCheckDisabled) {
            _error.value = "请输入管理员密码"
            return false
        }
        return try {
            _loading.value = true
            try {
                if (adminCheckDisabled) {
                    adminApi.fetchStatistics(prefs.baseUrl, credentials.sitePassword, password)
                } else if (!userApi.verifyAdminPassword(prefs.baseUrl, password)) {
                    _error.value = "服务器未确认管理员身份"
                    return false
                }
            } catch (e: ApiException) {
                if (e.isNotImplemented) {
                    // Older deployment without /open_api/admin_login: fall back
                    // to proving the password against a real admin endpoint.
                    adminApi.fetchStatistics(prefs.baseUrl, credentials.sitePassword, password)
                } else {
                    throw e
                }
            }
            credentials.adminPassword = password
            _signedIn.value = true
            _error.value = null
            true
        } catch (e: ApiException) {
            currentCoroutineContext().ensureActive()
            _error.value = if (e.isAuthFailure) {
                "管理员密码不正确（若服务器设置了 DISABLE_ADMIN_PASSWORD_CHECK=true，则任意密码都应可进入）"
            } else {
                e.userMessage()
            }
            false
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            _error.value = ApiException.describeForUser(e)
            false
        } finally {
            _loading.value = false
        }
    }

    fun setPassword(password: String) {
        if (password != credentials.adminPassword) signOut()
        credentials.adminPassword = password
        _signedIn.value = password.isNotEmpty() || adminCheckDisabled
    }

    fun signOut() {
        credentials.adminPassword = ""
        _signedIn.value = false
        _statistics.value = null
        _addresses.value = emptyList()
        _addressTotal.value = null
        _users.value = emptyList()
        _userTotal.value = null
        _roles.value = emptyList()
        _error.value = null
        _notice.value = null
        _loading.value = false
        _loadingMore.value = false
    }

    /** Called after a successful capability probe to record the flag. */
    fun rememberAdminCheckDisabled(disabled: Boolean) {
        prefs.setAdminCheckDisabled(disabled)
        _signedIn.value = disabled || credentials.hasAdminPassword
    }

    private fun adminPassword(): String = credentials.adminPassword

    // ---- mail browser (Tier B) -------------------------------------------

    /** One page of the global mail list. */
    suspend fun listMails(offset: Int, address: String?): com.tempmail.app.data.model.MailPage =
        adminApi.listMails(
            baseUrl = prefs.baseUrl,
            sitePassword = credentials.sitePassword,
            adminPassword = adminPassword(),
            limit = pageSize,
            offset = offset,
            address = address,
        )

    suspend fun listUnknownMails(offset: Int): com.tempmail.app.data.model.MailPage =
        adminApi.listUnknownMails(
            baseUrl = prefs.baseUrl,
            sitePassword = credentials.sitePassword,
            adminPassword = adminPassword(),
            limit = pageSize,
            offset = offset,
        )

    /**
     * Loads one message in full from the admin endpoint.
     * `GET /admin/mails/:id` returns raw MIME, so it is parsed locally.
     */
    suspend fun fullMessage(mailId: Long): com.tempmail.app.data.model.Message? {
        return try {
            val row = adminApi.getMail(
                prefs.baseUrl,
                credentials.sitePassword,
                adminPassword(),
                mailId,
            ) ?: return null
            com.tempmail.app.mail.MimeParser.parse(row)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            _error.value = handle(e)
            null
        }
    }

    suspend fun deleteMail(mailId: Long): Boolean {
        return try {
            adminApi.deleteMail(
                prefs.baseUrl,
                credentials.sitePassword,
                adminPassword(),
                mailId,
            )
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            _error.value = handle(e)
            false
        }
    }

    /** Convenience for the admin list: keeps the list in sync after a deletion. */
    suspend fun deleteMailAndRefreshList(mailId: Long): Boolean {
        val ok = deleteMail(mailId)
        if (ok) _notice.value = "已删除邮件"
        return ok
    }

    private fun handle(e: Throwable): String = when (e) {
        is ApiException -> e.userMessage()
        // Keep the exception KIND: `Throwable.message` is null for several common
        // failures, and collapsing them all into "未知错误" made the cause
        // impossible to identify from the UI.
        else -> ApiException.describeForUser(e)
    }

    // ---- Tier A: dashboard ------------------------------------------------

    suspend fun loadStatistics(): Boolean {
        return try {
            _loading.value = true
            _statistics.value = adminApi.fetchStatistics(
                baseUrl = prefs.baseUrl,
                sitePassword = credentials.sitePassword,
                adminPassword = adminPassword(),
            )
            _error.value = null
            true
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            _error.value = handle(e)
            false
        } finally {
            _loading.value = false
        }
    }

    // ---- Tier A/B: addresses ---------------------------------------------

    /**
     * Loads the first page, or appends the next page when [append] is true.
     *
     * `count` is only trustworthy on the first page (`offset == 0` reports the
     * real total; later pages report 0), so the total is captured then and kept.
     */
    suspend fun loadAddresses(
        query: String = "",
        sortBy: AdminAddressSort = AdminAddressSort.ID,
        direction: SortDirection = SortDirection.DESC,
        append: Boolean = false,
    ): Boolean {
        return try {
            if (append) _loadingMore.value = true else _loading.value = true
            val offset = if (append) _addresses.value.size else 0
            val page = adminApi.listAddresses(
                baseUrl = prefs.baseUrl,
                sitePassword = credentials.sitePassword,
                adminPassword = adminPassword(),
                limit = pageSize,
                offset = offset,
                query = query,
                sortBy = sortBy,
                direction = direction,
            )
            val rows = page.rows
            _addresses.value = if (append) {
                val seen = _addresses.value.mapTo(HashSet()) { it.id }
                _addresses.value + rows.filterNot { seen.contains(it.id) }
            } else {
                rows
            }
            // The backend only reports a real `count` on the first page; later
            // pages return 0. Treating that 0 as the total would make
            // hasMoreAddresses() flip to false immediately and the user could
            // never load page two. On append we therefore keep the previously
            // captured total; on refresh we only trust a positive count and
            // otherwise infer "at least this many" from the current page so
            // the next load-more can still fire.
            val reportedCount = page.count ?: 0
            if (!append) {
                _addressTotal.value = if (reportedCount > 0) reportedCount else rows.size
            } else if (_addressTotal.value == null && reportedCount > 0) {
                // First page was loaded before this code path existed or the
                // total got lost; recover it opportunistically.
                _addressTotal.value = reportedCount
            }
            _error.value = null
            true
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            _error.value = handle(e)
            false
        } finally {
            _loading.value = false
            _loadingMore.value = false
        }
    }

    fun hasMoreAddresses(): Boolean {
        val total = _addressTotal.value ?: return false
        return _addresses.value.size < total
    }

    suspend fun createAddress(
        name: String,
        domain: String?,
        enableRandomSubdomain: Boolean = false,
    ): AdminAddress? {
        return try {
            _loading.value = true
            val created = adminApi.createAddress(
                baseUrl = prefs.baseUrl,
                sitePassword = credentials.sitePassword,
                adminPassword = adminPassword(),
                name = name,
                domain = domain,
                enableRandomSubdomain = enableRandomSubdomain,
            )
            _notice.value = "已创建 ${created.address.orEmpty()}"
            loadAddresses()
            _addresses.value.firstOrNull { it.name == created.address }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            _error.value = handle(e)
            null
        } finally {
            _loading.value = false
        }
    }

    /**
     * Signs a JWT for an address so it can be followed like a local mailbox.
     * This is the supported way to take over an existing address.
     */
    suspend fun showCredential(addressId: Long): String? {
        return try {
            val response = adminApi.showPassword(
                baseUrl = prefs.baseUrl,
                sitePassword = credentials.sitePassword,
                adminPassword = adminPassword(),
                addressId = addressId,
            )
            val jwt = response?.jwt?.trim().orEmpty()
            if (jwt.isEmpty()) {
                _error.value = "服务器未返回凭证"
                null
            } else {
                jwt
            }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            _error.value = handle(e)
            null
        }
    }

    suspend fun clearInbox(address: AdminAddress): Boolean = runAdminAction("已清空 ${address.displayName} 的收件箱") {
        adminApi.clearInbox(
            prefs.baseUrl,
            credentials.sitePassword,
            adminPassword(),
            address.id,
        )
    }

    suspend fun clearSentItems(address: AdminAddress): Boolean = runAdminAction("已清空 ${address.displayName} 的发件箱") {
        adminApi.clearSentItems(
            prefs.baseUrl,
            credentials.sitePassword,
            adminPassword(),
            address.id,
        )
    }

    /** Deletes the address and all of its mail. Irreversible. */
    suspend fun deleteAddress(address: AdminAddress): Boolean {
        val ok = runAdminAction("已删除 ${address.displayName}") {
            adminApi.deleteAddress(
                prefs.baseUrl,
                credentials.sitePassword,
                adminPassword(),
                address.id,
            )
        }
        if (ok) {
            _addresses.value = _addresses.value.filterNot { it.id == address.id }
            _addressTotal.value = _addressTotal.value?.let { (it - 1).coerceAtLeast(0) }
        }
        return ok
    }

    suspend fun resetAddressPassword(addressId: Long, plainPassword: String): Boolean =
        runAdminAction("已重置该邮箱的密码") {
            adminApi.resetAddressPassword(
                prefs.baseUrl,
                credentials.sitePassword,
                adminPassword(),
                addressId,
                plainPassword,
            )
        }

    private suspend fun runAdminAction(successNotice: String, block: suspend () -> Boolean): Boolean {
        return try {
            _loading.value = true
            val ok = block()
            if (ok) {
                _notice.value = successNotice
                _error.value = null
            } else {
                _error.value = "服务器未确认操作成功"
            }
            ok
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            _error.value = handle(e)
            false
        } finally {
            _loading.value = false
        }
    }

    // ---- Tier C: users ----------------------------------------------------

    suspend fun loadUsers(query: String = "", append: Boolean = false): Boolean {
        return try {
            if (append) _loadingMore.value = true else _loading.value = true
            val offset = if (append) _users.value.size else 0
            val page = adminApi.listUsers(
                baseUrl = prefs.baseUrl,
                sitePassword = credentials.sitePassword,
                adminPassword = adminPassword(),
                limit = pageSize,
                offset = offset,
                query = query,
            )
            val rows = page.rows
            _users.value = if (append) {
                val seen = _users.value.mapTo(HashSet()) { it.id }
                _users.value + rows.filterNot { seen.contains(it.id) }
            } else {
                rows
            }
            // Same backend quirk as addresses: only the first page carries a
            // real total. Treating a later-page 0 as the total would make
            // hasMoreUsers() return false and trap the user on page one.
            val reportedCount = page.count ?: 0
            if (!append) {
                _userTotal.value = if (reportedCount > 0) reportedCount else rows.size
            } else if (_userTotal.value == null && reportedCount > 0) {
                _userTotal.value = reportedCount
            }
            _error.value = null
            true
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            _error.value = handle(e)
            false
        } finally {
            _loading.value = false
            _loadingMore.value = false
        }
    }

    fun hasMoreUsers(): Boolean {
        val total = _userTotal.value ?: return false
        return _users.value.size < total
    }

    suspend fun loadRoles(): Boolean {
        return try {
            _roles.value = adminApi.listUserRoles(
                prefs.baseUrl,
                credentials.sitePassword,
                adminPassword(),
            )
            true
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            _error.value = handle(e)
            false
        }
    }

    /**
     * Creates a user. The password is sent as typed: this endpoint stores it
     * verbatim (unlike address passwords, which are hashed client-side).
     */
    suspend fun createUser(email: String, password: String): Boolean = runAdminAction("已创建用户 $email") {
        adminApi.createUser(
            prefs.baseUrl,
            credentials.sitePassword,
            adminPassword(),
            email,
            password,
        )
    }

    suspend fun deleteUser(user: AdminUser): Boolean {
        val ok = runAdminAction("已删除用户 ${user.displayEmail}") {
            adminApi.deleteUser(
                prefs.baseUrl,
                credentials.sitePassword,
                adminPassword(),
                user.id,
            )
        }
        if (ok) {
            _users.value = _users.value.filterNot { it.id == user.id }
            _userTotal.value = _userTotal.value?.let { (it - 1).coerceAtLeast(0) }
        }
        return ok
    }

    suspend fun resetUserPassword(userId: Long, newPassword: String): Boolean =
        runAdminAction("已重置用户密码") {
            adminApi.resetUserPassword(
                prefs.baseUrl,
                credentials.sitePassword,
                adminPassword(),
                userId,
                newPassword,
            )
        }

    /** Passing a blank [roleText] clears the user's role on the server. */
    suspend fun setUserRole(user: AdminUser, roleText: String): Boolean =
        runAdminAction(if (roleText.isBlank()) "已清除该用户的角色" else "已设置角色为 $roleText") {
            adminApi.setUserRole(
                prefs.baseUrl,
                credentials.sitePassword,
                adminPassword(),
                user.id,
                roleText,
            )
        }

    /**
     * Addresses bound to a user. This endpoint returns no total, so the result is
     * a plain list rather than a paged one.
     */
    suspend fun loadBoundAddresses(userId: Long): List<AdminAddress> {
        return try {
            _loading.value = true
            val rows = adminApi.listBoundAddresses(
                prefs.baseUrl,
                credentials.sitePassword,
                adminPassword(),
                userId,
            )
            _error.value = null
            rows
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            _error.value = handle(e)
            emptyList()
        } finally {
            _loading.value = false
        }
    }
}
