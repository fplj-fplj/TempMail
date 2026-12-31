package com.tempmail.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.viewmodel.compose.viewModel
import com.tempmail.app.TempMailApp
import com.tempmail.app.data.model.AdminAddress
import com.tempmail.app.data.model.AdminUser
import com.tempmail.app.data.model.Message
import com.tempmail.app.ui.admin.AdminAddressDetailScreen
import com.tempmail.app.ui.admin.AdminAddressListScreen
import com.tempmail.app.ui.admin.AdminDashboardScreen
import com.tempmail.app.ui.admin.AdminGateScreen
import com.tempmail.app.ui.admin.AdminMailBrowserScreen
import com.tempmail.app.ui.admin.AdminUserDetailScreen
import com.tempmail.app.ui.admin.AdminUserListScreen
import com.tempmail.app.ui.inbox.InboxScreen
import com.tempmail.app.ui.inbox.MailDetailScreen
import com.tempmail.app.ui.mailbox.AddressesScreen
import com.tempmail.app.ui.settings.SettingsScreen

/** The four top-level destinations. */
enum class AppTab(val label: String, val icon: ImageVector) {
    INBOX("收件箱", Icons.Filled.Email),
    MAILBOXES("邮箱", Icons.Filled.MarkEmailRead),
    ADMIN("管理", Icons.Filled.AdminPanelSettings),
    SETTINGS("设置", Icons.Filled.Settings),
}

/** The admin console's own sections. */
enum class AdminSection(val label: String) {
    DASHBOARD("概览"),
    ADDRESSES("邮箱"),
    MAILS("邮件"),
    USERS("用户"),
}

/**
 * Screens pushed on top of a tab.
 *
 * Navigation-Compose is deliberately avoided: there are only a handful of
 * destinations and each is a plain full-screen view, so a sealed hierarchy plus
 * `rememberSaveable` is simpler and removes a build dependency.
 */
private sealed interface Overlay {
    data class Mail(val message: Message) : Overlay
    data class AdminAddressDetail(val address: AdminAddress) : Overlay
    data class AdminUserDetail(val user: AdminUser) : Overlay
}

/** `enumValues` is used rather than `.entries` to avoid requiring Kotlin 1.9 language mode. */
private val tabs: List<AppTab> get() = enumValues<AppTab>().toList()
private val adminSections: List<AdminSection> get() = enumValues<AdminSection>().toList()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot() {
    val app = TempMailApp.get()
    val viewModel: AppViewModel = viewModel(factory = AppViewModel.factory(app))

    val snackbarHostState = remember { SnackbarHostState() }

    var selectedTabName by rememberSaveable { mutableStateOf(AppTab.INBOX.name) }
    var overlay by remember { mutableStateOf<Overlay?>(null) }

    val toast by viewModel.toast.collectAsState()
    val adminSignedIn by viewModel.adminSignedIn.collectAsState()

    LaunchedEffect(toast) {
        val pending = toast
        if (pending != null) {
            snackbarHostState.showSnackbar(pending)
            viewModel.consumeToast()
        }
    }

    val tab = tabs.firstOrNull { it.name == selectedTabName } ?: AppTab.INBOX
    val detail by viewModel.detailMessage.collectAsState()
    val currentOverlay = detail?.let { Overlay.Mail(it) } ?: overlay
    val goBack: () -> Unit = {
        if (detail != null) viewModel.closeMessage() else overlay = null
    }
    BackHandler(enabled = currentOverlay != null, onBack = goBack)
    var sectionName by rememberSaveable { mutableStateOf(AdminSection.DASHBOARD.name) }
    val showAdminTab = adminSignedIn || app.credentials.hasAdminPassword

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when (currentOverlay) {
                            is Overlay.Mail -> "邮件详情"
                            is Overlay.AdminAddressDetail -> "邮箱详情"
                            is Overlay.AdminUserDetail -> "用户详情"
                            null -> tab.label
                        },
                    )
                },
                navigationIcon = {
                    if (currentOverlay != null) {
                        IconButton(onClick = goBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (currentOverlay == null) {
                NavigationBar {
                    tabs.forEach { entry ->
                        // The admin tab only appears once an admin password is
                        // known, so an ordinary user never sees a dead tab.
                        if (entry == AppTab.ADMIN && !showAdminTab) return@forEach
                        NavigationBarItem(
                            selected = tab == entry,
                            onClick = { selectedTabName = entry.name },
                            icon = { Icon(entry.icon, contentDescription = entry.label) },
                            label = { Text(entry.label) },
                        )
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (val current = currentOverlay) {
                is Overlay.Mail -> MailDetailScreen(
                    viewModel = viewModel,
                    message = current.message,
                )

                is Overlay.AdminAddressDetail -> AdminAddressDetailScreen(
                    viewModel = viewModel,
                    address = current.address,
                    onOpenMail = viewModel::openMessage,
                )

                is Overlay.AdminUserDetail -> AdminUserDetailScreen(
                    viewModel = viewModel,
                    user = current.user,
                )

                null -> when (tab) {
                    AppTab.INBOX -> InboxScreen(
                        viewModel = viewModel,
                        onOpenMessage = viewModel::openMessage,
                        onGoToSettings = { selectedTabName = AppTab.SETTINGS.name },
                        onGoToMailboxes = { selectedTabName = AppTab.MAILBOXES.name },
                    )

                    AppTab.MAILBOXES -> AddressesScreen(
                        viewModel = viewModel,
                        onGoToSettings = { selectedTabName = AppTab.SETTINGS.name },
                    )

                    AppTab.ADMIN -> AdminArea(
                        viewModel = viewModel,
                        sectionName = sectionName,
                        onSectionChange = { sectionName = it },
                        onOpenAddress = { overlay = Overlay.AdminAddressDetail(it) },
                        onOpenUser = { overlay = Overlay.AdminUserDetail(it) },
                    )

                    AppTab.SETTINGS -> SettingsScreen(viewModel = viewModel)
                }
            }
        }
    }
}

/**
 * The admin area: either the password gate or the console, which hosts the
 * dashboard plus the address, mail and user sections.
 */
@Composable
private fun AdminArea(
    viewModel: AppViewModel,
    sectionName: String,
    onSectionChange: (String) -> Unit,
    onOpenAddress: (AdminAddress) -> Unit,
    onOpenUser: (AdminUser) -> Unit,
) {
    val signedIn by viewModel.adminSignedIn.collectAsState()

    if (!signedIn) {
        AdminGateScreen(viewModel = viewModel)
        return
    }

    val section = adminSections.firstOrNull { it.name == sectionName } ?: AdminSection.DASHBOARD

    Column(modifier = Modifier.fillMaxSize()) {
        ScrollableTabRow(selectedTabIndex = section.ordinal) {
            adminSections.forEach { entry ->
                Tab(
                    selected = entry == section,
                    onClick = { onSectionChange(entry.name) },
                    text = { Text(entry.label) },
                )
            }
        }
        when (section) {
            AdminSection.DASHBOARD -> AdminDashboardScreen(viewModel = viewModel)
            AdminSection.ADDRESSES -> AdminAddressListScreen(
                viewModel = viewModel,
                onOpenAddress = onOpenAddress,
            )
            AdminSection.MAILS -> AdminMailBrowserScreen(viewModel = viewModel)
            AdminSection.USERS -> AdminUserListScreen(
                viewModel = viewModel,
                onOpenUser = onOpenUser,
            )
        }
    }
}
