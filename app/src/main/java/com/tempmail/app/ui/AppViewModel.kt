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
import kotlinx.coroutines.Job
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

    // ---- mailbox state (proxied from the repository) ----------------------

    val capabilities = mailbox.capabilities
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
            viewModelScope.launch { mailbox.sync(full = false) }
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

        pollJob = viewModelScope.launch {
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
        viewModelScope.launch { mailbox.sync(full = full) }
    }

    fun probeServer() {
        viewModelScope.launch {
            val caps = mailbox.probeCapabilities()
            if (caps != null) {
                admin.rememberAdminCheckDisabled(caps.adminPasswordCheckDisabled)
                prefs.setupComplete = true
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
        viewModelScope.launch {
            val account = mailbox.createMailbox(name, domain, enableRandomSubdomain)
            if (account != null) {
                mailbox.sync(full = true)
                restartPolling()
            }
        }
    }

    fun switchAccount(account: Account) {
        mailbox.switchAccount(account)
        viewModelScope.launch { mailbox.sync(full = false) }
        restartPolling()
    }

    fun removeAccountLocally(account: Account) {
        mailbox.removeAccountLocally(account)
        restartPolling()
    }

    fun deleteAccountOnServer(account: Account) {
        viewModelScope.launch {
            mailbox.deleteAccountOnServer(account)
            restartPolling()
        }
    }

    fun importAccountByJwt(jwt: String) {
        viewModelScope.launch {
            val account = mailbox.importAccountByJwt(jwt)
            if (account != null) {
                mailbox.sync(full = true)
                restartPolling()
            }
        }
    }

    fun loginWithAddressPassword(email: String, password: String) {
        viewModelScope.launch {
            val account = mailbox.loginWithAddressPassword(email, password)
            if (account != null) {
                mailbox.sync(full = true)
                restartPolling()
            }
        }
    }

    fun openMessage(message: Message) {
        // markRead writes to SharedPreferences synchronously. If that write
        // fails (disk full, XML corruption, etc.) it must not prevent the
        // detail view from opening — showing the mail is more important than
        // persisting the read flag. The flag will be retried on next sync.
        try {
            mailbox.markRead(message.id)
        } catch (_: Exception) {
            // Swallow: the UI still shows the message; the read state may be
            // stale until the next successful cache write.
        }
        _detailMessage.value = message
        // The list may only carry a preview when the parsed endpoint was used,
        // so fetch the full body.
        if (!message.hasHtml && message.text.isBlank()) {
            viewModelScope.launch {
                _detailLoading.value = true
                val full = mailbox.loadMessageDetail(message.id)
                if (full != null) _detailMessage.value = full
                _detailLoading.value = false
            }
        }
    }

    fun closeMessage() {
        _detailMessage.value = null
    }

    /**
     * Opens a message from the admin mail browser.
     *
     * Admin lists return raw MIME, so the row already carries subject/text/html;
     * the id is fetched again only to be sure the full body is present. The
     * message is flagged [Message.adminOnly] so deletion routes through
     * `/admin/mails/:id` — there is no mailbox JWT for it.
     */
    fun openAdminMessage(message: Message) {
        _detailMessage.value = message.copy(adminOnly = true)
        if (message.text.isBlank() && !message.hasHtml) {
            viewModelScope.launch {
                _detailLoading.value = true
                val full = admin.fullMessage(message.id)
                if (full != null) _detailMessage.value = full.copy(adminOnly = true)
                _detailLoading.value = false
            }
        }
    }

    /** Deletes the message currently shown, choosing the right endpoint. */
    fun deleteDetailMessage(message: Message) {
        if (message.adminOnly) {
            adminDeleteMail(message.id)
            _detailMessage.value = null
        } else {
            deleteMessage(message.id)
        }
    }

    fun deleteMessage(messageId: Long) {
        viewModelScope.launch {
            val ok = mailbox.deleteMessage(messageId)
            if (ok) {
                _detailMessage.value = null
                _toast.value = "已删除邮件"
            }
        }
    }

    fun markAllRead() = mailbox.markAllRead()

    /** Marks one message read. Read state is local; the backend has no route for it. */
    fun markRead(messageId: Long) = mailbox.markRead(messageId)

    fun verifyActiveAccount() {
        viewModelScope.launch {
            if (mailbox.verifyActiveAccount()) _toast.value = "凭证有效"
        }
    }

    // ---- settings ---------------------------------------------------------

    /** Whether an API base URL has been saved yet. */
    /** Whether an API address has been saved. Reactive, so saving updates the UI. */
    val configured: StateFlow<Boolean> = mailbox.configured

    fun isConfigured(): Boolean = mailbox.isConfigured

    fun saveServerConfig(baseUrl: String, sitePassword: String) {
        mailbox.updateBaseUrl(baseUrl)
        mailbox.sitePassword = sitePassword
    }

    fun setLanguage(language: String) {
        mailbox.language = language
    }

    fun wipeEverything() {
        stopPolling()
        mailbox.wipeLocalData()
        // Admin state lives in a separate repository and is not touched by
        // mailbox.wipeLocalData(). Without an explicit sign-out the admin tab
        // would keep showing stale addresses/users/statistics, and any error
        // or notice banner from the previous session would remain visible.
        admin.signOut()
        // UI flows that are not owned by either repository must also be reset,
        // otherwise the detail overlay, admin mail browser and search fields
        // retain stale content after a wipe until the app is restarted.
        _detailMessage.value = null
        _adminMailRows.value = emptyList()
        _adminMailTotal.value = null
        _addressQuery.value = ""
        _userQuery.value = ""
        _toast.value = null
    }

    // ---- admin actions ----------------------------------------------------

    fun adminSignIn(password: String) {
        viewModelScope.launch { admin.signIn(password) }
    }

    fun adminSignOut() = admin.signOut()

    fun loadStatistics() {
        viewModelScope.launch { admin.loadStatistics() }
    }

    fun loadAddresses(append: Boolean = false) {
        viewModelScope.launch {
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
        viewModelScope.launch { admin.createAddress(name, domain, enableRandomSubdomain) }
    }

    /**
     * Takes over an address by signing a JWT for it and saving it as a followed
     * mailbox, which is the point of the admin console for a deployment owner.
     */
    fun adminTakeOver(address: AdminAddress) {
        viewModelScope.launch {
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
        viewModelScope.launch { admin.clearInbox(address) }
    }

    fun adminClearSent(address: AdminAddress) {
        viewModelScope.launch { admin.clearSentItems(address) }
    }

    fun adminDeleteAddress(address: AdminAddress) {
        viewModelScope.launch { admin.deleteAddress(address) }
    }

    fun adminResetAddressPassword(addressId: Long, newPassword: String) {
        viewModelScope.launch { admin.resetAddressPassword(addressId, newPassword) }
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
    fun loadAdminMails(append: Boolean = false) {
        viewModelScope.launch {
            try {
                _adminMailLoading.value = true
                val offset = if (append) _adminMailRows.value.size else 0
                val filter = _adminMailFilter.value.trim().ifBlank { null }
                val page = if (_showUnknownMail.value) {
                    admin.listUnknownMails(offset = offset)
                } else {
                    admin.listMails(offset = offset, address = filter)
                }
                val parsed = page.rows.map { com.tempmail.app.mail.MimeParser.parse(it) }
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
                _toast.value = ApiException.describeForUser(e)
            } finally {
                _adminMailLoading.value = false
            }
        }
    }

    fun adminDeleteMail(mailId: Long) {
        viewModelScope.launch {
            try {
                admin.deleteMail(mailId)
                _adminMailRows.value = _adminMailRows.value.filterNot { it.id == mailId }
                _toast.value = "已删除邮件"
            } catch (e: Exception) {
                _toast.value = ApiException.describeForUser(e)
            }
        }
    }

    // ---- admin users ------------------------------------------------------

    fun loadUsers(append: Boolean = false) {
        viewModelScope.launch { admin.loadUsers(_userQuery.value, append) }
    }

    /** Whether more user rows remain to load; see [hasMoreAddresses] for the count quirk. */
    fun hasMoreUsers(): Boolean = admin.hasMoreUsers()

    fun setUserQuery(query: String) {
        _userQuery.value = query
    }

    fun loadRoles() {
        viewModelScope.launch { admin.loadRoles() }
    }

    fun adminCreateUser(email: String, password: String) {
        viewModelScope.launch {
            if (admin.createUser(email, password)) loadUsers()
        }
    }

    fun adminDeleteUser(user: com.tempmail.app.data.model.AdminUser) {
        viewModelScope.launch { admin.deleteUser(user) }
    }

    fun adminResetUserPassword(userId: Long, newPassword: String) {
        viewModelScope.launch { admin.resetUserPassword(userId, newPassword) }
    }

    fun adminSetUserRole(user: com.tempmail.app.data.model.AdminUser, roleText: String) {
        viewModelScope.launch {
            if (admin.setUserRole(user, roleText)) loadUsers()
        }
    }

    fun adminLoadBoundAddresses(userId: Long) {
        viewModelScope.launch {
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
