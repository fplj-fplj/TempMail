package com.tempmail.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.tempmail.app.TempMailApp
import com.tempmail.app.data.local.AppPrefs
import com.tempmail.app.data.model.Account
import com.tempmail.app.data.model.AdminAddress
import com.tempmail.app.data.model.Message
import com.tempmail.app.data.model.PollInterval
import com.tempmail.app.data.remote.AdminAddressSort
import com.tempmail.app.data.remote.SortDirection
import com.tempmail.app.data.repo.AdminRepository
import com.tempmail.app.data.remote.ApiException
import com.tempmail.app.data.repo.MailboxRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The single view model for the whole app.
 *
 * The app is small enough that one view model with clearly separated sections
 * keeps the UI layer thin and avoids passing a graph through composables. It
 * exists mainly to own the polling coroutine, which must be tied to the view
 * model's scope rather than to a composable that recomposes.
 */
class AppViewModel(
    private val app: TempMailApp,
    private val mailbox: MailboxRepository,
    private val admin: AdminRepository,
    private val prefs: AppPrefs,
) : ViewModel() {

    private fun requestScope() = CoroutineScope(
        viewModelScope.coroutineContext + SupervisorJob(viewModelScope.coroutineContext[Job]),
    )

    private val mailboxScope = requestScope()
    private val adminScope = requestScope()

    private fun cancelRequests() {
        mailboxScope.coroutineContext.cancelChildren()
        adminScope.coroutineContext.cancelChildren()
        _probing.value = false
    }

    // ---- mailbox state (proxied from the repository) ----------------------

    val capabilities = mailbox.capabilities
    private val _probing = MutableStateFlow(false)
    val probing = _probing.asStateFlow()
    val accounts = mailbox.accounts
    val activeAccount = mailbox.activeAccount
    val messages = mailbox.messages
    val syncing = mailbox.syncing
    val totalCount = mailbox.totalCount
    val usingRawFallback = mailbox.usingRawFallback
    val mailboxError = mailbox.error
    val mailboxNotice = mailbox.notice

    // ---- admin state ------------------------------------------------------

    val adminSignedIn = admin.signedIn
    val statistics = admin.statistics
    val adminAddresses = admin.addresses
    val adminAddressTotal = admin.addressTotal
    val adminUsers = admin.users
    val adminUserTotal = admin.userTotal
    val adminRoles = admin.roles

    /** User roles for the role picker; alias of [adminRoles]. */
    val roles = admin.roles
    val adminLoading = admin.loading
    val adminLoadingMore = admin.loadingMore
    val adminError = admin.error
    val adminNotice = admin.notice

    // ---- UI-only state ----------------------------------------------------

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()

    private val _detailMessage = MutableStateFlow<Message?>(null)
    val detailMessage: StateFlow<Message?> = _detailMessage.asStateFlow()

    private val _detailLoading = MutableStateFlow(false)
    val detailLoading: StateFlow<Boolean> = _detailLoading.asStateFlow()

    /** Current admin address-list query/sort, kept across navigation. */
    private val _addressQuery = MutableStateFlow("")
    val addressQuery: StateFlow<String> = _addressQuery.asStateFlow()

    private val _addressSort = MutableStateFlow(AdminAddressSort.CREATED_AT)
    val addressSort: StateFlow<AdminAddressSort> = _addressSort.asStateFlow()

    private val _addressDirection = MutableStateFlow(SortDirection.DESC)
    val addressDirection: StateFlow<SortDirection> = _addressDirection.asStateFlow()

    private val _userQuery = MutableStateFlow("")
    val userQuery: StateFlow<String> = _userQuery.asStateFlow()

    private val _adminMailFilter = MutableStateFlow("")
    val adminMailFilter: StateFlow<String> = _adminMailFilter.asStateFlow()

    private val _showUnknownMail = MutableStateFlow(false)
    val showUnknownMail: StateFlow<Boolean> = _showUnknownMail.asStateFlow()

    private val _adminMailRows = MutableStateFlow<List<Message>>(emptyList())
    val adminMailRows: StateFlow<List<Message>> = _adminMailRows.asStateFlow()

    private val _adminMailTotal = MutableStateFlow<Int?>(null)
    val adminMailTotal: StateFlow<Int?> = _adminMailTotal.asStateFlow()

    private val _adminMailLoading = MutableStateFlow(false)
    val adminMailLoading: StateFlow<Boolean> = _adminMailLoading.asStateFlow()

    /** Addresses bound to the user currently open in the user-detail screen. */
    private val _boundAddresses = MutableStateFlow<List<AdminAddress>>(emptyList())
    val boundAddresses: StateFlow<List<AdminAddress>> = _boundAddresses.asStateFlow()

    // ---- polling ----------------------------------------------------------

    private var pollJob: Job? = null

    val pollInterval: PollInterval get() = prefs.pollInterval

    fun setPollInterval(interval: PollInterval) {
        prefs.pollIntervalSeconds = interval.seconds
        restartPolling()
    }

    /**
     * Starts foreground polling. Called on `ON_START` and stopped on `ON_STOP`,
     * so nothing runs in the background — this app deliberately has no service
     * or notification permission.
     */
    fun startPolling() {
        restartPolling()
        if (activeAccount.value != null) {
            mailboxScope.launch { mailbox.sync(full = false) }
        }
    }

    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    private fun restartPolling() {
        pollJob?.cancel()
        pollJob = null
        val seconds = prefs.pollIntervalSeconds
        val account = activeAccount.value
        if (seconds <= 0 || account == null) return

        pollJob = mailboxScope.launch {
            var consecutiveFailures = 0
            while (isActive) {
                // Back off exponentially on repeated failures so a dead server
                // or broken network does not drain the battery at the normal
                // poll rate. A single success resets the counter.
                val backoffMultiplier = when {
                    consecutiveFailures <= 1 -> 1
                    consecutiveFailures <= 3 -> 2
                    consecutiveFailures <= 6 -> 4
                    else -> 8
                }
                delay(seconds * 1000L * backoffMultiplier)

                // sync() is re-entrant-safe: it returns early if one is in flight.
                val ok = mailbox.sync(full = false)
                consecutiveFailures = if (ok) 0 else consecutiveFailures + 1
            }
        }
    }

    // ---- mailbox actions --------------------------------------------------

    fun refresh(full: Boolean = false) {
        mailboxScope.launch { mailbox.sync(full = full) }
    }

    fun probeServer() {
        if (_probing.value) return
        mailboxScope.launch {
            _probing.value = true
            try {
                val caps = mailbox.probeCapabilities() ?: return@launch
                admin.rememberAdminCheckDisabled(caps.adminPasswordCheckDisabled)
                prefs.setupComplete = true
            } finally {
                if (isActive) _probing.value = false
            }
        }
    }

    /**
     * Creates a random mailbox and immediately starts following it.
     * [name] is null for the server-generated random name.
     */
    fun createMailbox(
        name: String?,
        domain: String?,
        enableRandomSubdomain: Boolean = false,
    ) {
        mailboxScope.launch {
            val account = mailbox.createMailbox(name, domain, enableRandomSubdomain)
            if (account != null) {
                mailbox.sync(full = true)
                restartPolling()
            }
        }
    }

    fun switchAccount(account: Account) {
        mailbox.switchAccount(account)
        mailboxScope.launch { mailbox.sync(full = false) }
        restartPolling()
    }

    fun removeAccountLocally(account: Account) {
        mailbox.removeAccountLocally(account)
        restartPolling()
    }

    fun deleteAccountOnServer(account: Account) {
        mailboxScope.launch {
            mailbox.deleteAccountOnServer(account)
            restartPolling()
        }
    }

    fun importAccountByJwt(jwt: String) {
        mailboxScope.launch {
            val account = mailbox.importAccountByJwt(jwt)
            if (account != null) {
                mailbox.sync(full = true)
                restartPolling()
            }
        }
    }

    fun loginWithAddressPassword(email: String, password: String) {
        mailboxScope.launch {
            val account = mailbox.loginWithAddressPassword(email, password)
            if (account != null) {
                mailbox.sync(full = true)
                restartPolling()
            }
        }
    }

    private var detailJob: Job? = null

    fun openMessage(message: Message) {
        closeMessage()
        if (!message.adminOnly) {
            // A local cache failure should never prevent the user from reading the message.
            try {
                mailbox.markRead(message.id)
            } catch (_: Exception) {
                _toast.value = "无法保存已读状态"
            }
        }
        _detailMessage.value = message
        if (message.hasHtml || message.text.isNotBlank()) return

        _detailLoading.value = true
        detailJob = mailboxScope.launch {
            val full = if (message.adminOnly) {
                admin.fullMessage(message.id)?.copy(adminOnly = true)
            } else {
                mailbox.loadMessageDetail(message.id)
            }
            if (full != null) _detailMessage.value = full
            _detailLoading.value = false
        }
    }

    fun closeMessage() {
        detailJob?.cancel()
        _detailLoading.value = false
        _detailMessage.value = null
    }

    fun deleteDetailMessage(message: Message) {
        if (message.adminOnly) adminDeleteMail(message.id) else deleteMessage(message.id)
    }

    fun deleteMessage(messageId: Long) {
        mailboxScope.launch {
            if (mailbox.deleteMessage(messageId)) {
                if (_detailMessage.value?.id == messageId && _detailMessage.value?.adminOnly == false) {
                    closeMessage()
                }
                _toast.value = "已删除邮件"
            } else {
                _toast.value = mailbox.error.value ?: "删除邮件失败"
            }
        }
    }

    fun markAllRead() = mailbox.markAllRead()

    /** Marks one message read. Read state is local; the backend has no route for it. */
    fun markRead(messageId: Long) = mailbox.markRead(messageId)

    fun verifyActiveAccount() {
        mailboxScope.launch {
            if (mailbox.verifyActiveAccount()) _toast.value = "凭证有效"
        }
    }

    // ---- settings ---------------------------------------------------------

    /** Whether an API address has been saved. Reactive, so saving updates the UI. */
    val configured: StateFlow<Boolean> = mailbox.configured

    fun isConfigured(): Boolean = mailbox.isConfigured

    fun saveServerConfig(baseUrl: String, sitePassword: String, adminPassword: String): Boolean {
        val previous = mailbox.baseUrl
        if (!mailbox.updateBaseUrl(baseUrl)) return false
        if (previous != mailbox.baseUrl || app.credentials.adminPassword != adminPassword.trim() ||
            mailbox.sitePassword != sitePassword.trim()
        ) {
            cancelRequests()
            clearAdminSession()
            restartPolling()
        }
        mailbox.sitePassword = sitePassword
        admin.setPassword(adminPassword.trim())
        return true
    }

    fun setLanguage(language: String) {
        mailbox.language = language
    }

    fun wipeEverything() {
        stopPolling()
        cancelRequests()
        closeMessage()
        mailbox.wipeLocalData()
        clearAdminSession()
        _toast.value = null
    }

    // ---- admin actions ----------------------------------------------------

    fun adminSignIn(password: String) {
        adminScope.launch { admin.signIn(password) }
    }

    fun adminSignOut() {
        adminScope.coroutineContext.cancelChildren()
        clearAdminSession()
    }

    private fun clearAdminSession() {
        admin.signOut()
        _adminMailRows.value = emptyList()
        _adminMailTotal.value = null
        _adminMailLoading.value = false
        _adminMailFilter.value = ""
        _showUnknownMail.value = false
        _boundAddresses.value = emptyList()
        _addressQuery.value = ""
        _userQuery.value = ""
    }

    fun loadStatistics() {
        adminScope.launch { admin.loadStatistics() }
    }

    fun loadAddresses(append: Boolean = false) {
        adminScope.launch {
            admin.loadAddresses(
                query = _addressQuery.value,
                sortBy = _addressSort.value,
                direction = _addressDirection.value,
                append = append,
            )
        }
    }

    /**
     * Whether more address rows remain to load.
     *
     * The backend reports a real `count` only on the first page (`offset == 0`);
     * later pages return 0, so the total is cached from page one and compared
     * against how many rows are held.
     */
    fun hasMoreAddresses(): Boolean = admin.hasMoreAddresses()

    fun setAddressQuery(query: String) {
        _addressQuery.value = query
    }

    fun setAddressSort(sort: AdminAddressSort) {
        if (_addressSort.value == sort) {
            _addressDirection.value = _addressDirection.value.toggled()
        } else {
            _addressSort.value = sort
            _addressDirection.value = SortDirection.DESC
        }
        loadAddresses()
    }

    fun adminCreateAddress(name: String, domain: String?, enableRandomSubdomain: Boolean) {
        adminScope.launch { admin.createAddress(name, domain, enableRandomSubdomain) }
    }

    /**
     * Takes over an address by signing a JWT for it and saving it as a followed
     * mailbox, which is the point of the admin console for a deployment owner.
     */
    fun adminTakeOver(address: AdminAddress) {
        adminScope.launch {
            val jwt = admin.showCredential(address.id) ?: return@launch
            val name = address.name.orEmpty()
            val account = mailbox.importAccountByJwt(jwt)
            if (account != null) {
                _toast.value = "已接管 $name，可以在收件箱查看"
                mailbox.sync(full = true)
                restartPolling()
            }
        }
    }

    fun adminClearInbox(address: AdminAddress) {
        adminScope.launch { admin.clearInbox(address) }
    }

    fun adminClearSent(address: AdminAddress) {
        adminScope.launch { admin.clearSentItems(address) }
    }

    fun adminDeleteAddress(address: AdminAddress) {
        adminScope.launch { admin.deleteAddress(address) }
    }

    fun adminResetAddressPassword(addressId: Long, newPassword: String) {
        adminScope.launch { admin.resetAddressPassword(addressId, newPassword) }
    }

    // ---- admin mail browser ----------------------------------------------

    fun setAdminMailFilter(value: String) {
        _adminMailFilter.value = value
    }

    fun setShowUnknownMail(value: Boolean) {
        _showUnknownMail.value = value
        loadAdminMails()
    }

    /**
     * Loads the global mail browser.
     *
     * `/admin/mails` returns raw MIME only, so every row goes through the local
     * MIME parser — the same code path used for the fallback on the user side.
     */
    private var adminMailJob: Job? = null

    fun loadAdminMails(append: Boolean = false) {
        if (append && _adminMailLoading.value) return
        adminMailJob?.cancel()
        if (!append) {
            _adminMailRows.value = emptyList()
            _adminMailTotal.value = null
        }
        adminMailJob = adminScope.launch {
            try {
                _adminMailLoading.value = true
                val offset = if (append) _adminMailRows.value.size else 0
                val filter = _adminMailFilter.value.trim().ifBlank { null }
                val page = if (_showUnknownMail.value) {
                    admin.listUnknownMails(offset = offset)
                } else {
                    admin.listMails(offset = offset, address = filter)
                }
                val parsed = withContext(Dispatchers.Default) {
                    page.rows.map { com.tempmail.app.mail.MimeParser.parse(it).copy(adminOnly = true) }
                }
                _adminMailRows.value = if (append) {
                    val seen = _adminMailRows.value.mapTo(HashSet()) { it.id }
                    _adminMailRows.value + parsed.filterNot { seen.contains(it.id) }
                } else {
                    parsed
                }
                val reported = page.count ?: 0
                if (!append) {
                    _adminMailTotal.value = if (reported > 0) reported else parsed.size
                }
            } catch (e: Exception) {
                ensureActive()
                _toast.value = ApiException.describeForUser(e)
            } finally {
                if (isActive) _adminMailLoading.value = false
            }
        }
    }

    fun adminDeleteMail(mailId: Long) {
        adminScope.launch {
            if (!admin.deleteMail(mailId)) {
                _toast.value = admin.error.value ?: "服务器未确认删除邮件"
                return@launch
            }
            if (_adminMailRows.value.any { it.id == mailId }) {
                _adminMailRows.value = _adminMailRows.value.filterNot { it.id == mailId }
                _adminMailTotal.value = _adminMailTotal.value?.let { (it - 1).coerceAtLeast(0) }
            }
            if (_detailMessage.value?.id == mailId && _detailMessage.value?.adminOnly == true) {
                closeMessage()
            }
            _toast.value = "已删除邮件"
        }
    }

    // ---- admin users ------------------------------------------------------

    fun loadUsers(append: Boolean = false) {
        adminScope.launch { admin.loadUsers(_userQuery.value, append) }
    }

    /** Whether more user rows remain to load; see [hasMoreAddresses] for the count quirk. */
    fun hasMoreUsers(): Boolean = admin.hasMoreUsers()

    fun setUserQuery(query: String) {
        _userQuery.value = query
    }

    fun loadRoles() {
        adminScope.launch { admin.loadRoles() }
    }

    fun adminCreateUser(email: String, password: String) {
        adminScope.launch {
            if (admin.createUser(email, password)) loadUsers()
        }
    }

    fun adminDeleteUser(user: com.tempmail.app.data.model.AdminUser) {
        adminScope.launch { admin.deleteUser(user) }
    }

    fun adminResetUserPassword(userId: Long, newPassword: String) {
        adminScope.launch { admin.resetUserPassword(userId, newPassword) }
    }

    fun adminSetUserRole(user: com.tempmail.app.data.model.AdminUser, roleText: String) {
        adminScope.launch {
            if (admin.setUserRole(user, roleText)) loadUsers()
        }
    }

    fun adminLoadBoundAddresses(userId: Long) {
        adminScope.launch {
            _boundAddresses.value = admin.loadBoundAddresses(userId)
        }
    }

    // ---- messages ---------------------------------------------------------

    fun clearMailboxError() = mailbox.clearError()

    fun clearMailboxNotice() = mailbox.clearNotice()

    fun clearAdminError() = admin.clearError()

    fun clearAdminNotice() = admin.clearNotice()

    fun consumeToast() {
        _toast.value = null
    }

    /** Shows a transient message; used for clipboard confirmations. */
    fun showToast(message: String) {
        _toast.value = message
    }

    override fun onCleared() {
        stopPolling()
        super.onCleared()
    }

    companion object {
        fun factory(app: TempMailApp): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    AppViewModel(
                        app = app,
                        mailbox = app.mailboxRepository,
                        admin = app.adminRepository,
                        prefs = app.prefs,
                    ) as T
            }
    }
}
