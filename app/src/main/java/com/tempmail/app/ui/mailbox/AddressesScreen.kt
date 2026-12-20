package com.tempmail.app.ui.mailbox

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.tempmail.app.data.AppTime
import com.tempmail.app.data.model.Account
import com.tempmail.app.data.model.DomainOption
import com.tempmail.app.ui.AppViewModel
import com.tempmail.app.ui.components.EmptyState
import com.tempmail.app.ui.components.ErrorBanner
import com.tempmail.app.ui.components.NoticeBanner
import com.tempmail.app.ui.components.copyToClipboard

/**
 * Multiple mailbox management: create, import, switch, delete.
 *
 * A saved mailbox is scoped to the API base URL it was created on, because a
 * mailbox JWT is only valid on the deployment that issued it. Switching is
 * cache-first so the inbox appears instantly and a network refresh follows.
 */
@Composable
fun AddressesScreen(
    viewModel: AppViewModel,
    onGoToSettings: () -> Unit,
) {
    val context = LocalContext.current
    val accounts by viewModel.accounts.collectAsState()
    val active by viewModel.activeAccount.collectAsState()
    val capabilities by viewModel.capabilities.collectAsState()
    val syncing by viewModel.syncing.collectAsState()
    val error by viewModel.mailboxError.collectAsState()
    val notice by viewModel.mailboxNotice.collectAsState()

    var showCreate by remember { mutableStateOf(false) }
    var showImport by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<Account?>(null) }

    // Observed, not sampled: the previous snapshot meant saving an address in
    // Settings left this screen's buttons disabled until the app was restarted.
    val baseUrlConfigured by viewModel.configured.collectAsState()

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilledTonalButton(
                onClick = { showCreate = true },
                enabled = baseUrlConfigured,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("  新建邮箱")
            }
            TextButton(onClick = { showImport = true }, enabled = baseUrlConfigured) {
                Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("  导入/登录")
            }
        }

        if (!baseUrlConfigured) {
            EmptyState(
                title = "还没有配置服务器",
                description = "请先到「设置」填写 API 地址。",
                action = { FilledTonalButton(onClick = onGoToSettings) { Text("去设置") } },
            )
            return@Column
        }

        if (error != null) {
            ErrorBanner(
                message = error!!,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                onDismiss = { viewModel.clearMailboxError() },
            )
        }
        if (notice != null) {
            NoticeBanner(
                message = notice!!,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                onDismiss = { viewModel.clearMailboxNotice() },
            )
        }

        HorizontalDivider()

        if (accounts.isEmpty()) {
            EmptyState(
                title = "还没有保存的邮箱",
                description = "新建一个随机邮箱，或用已有凭证（JWT / 邮箱密码）导入。",
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(items = accounts, key = { it.identityKey }) { account ->
                    val isActive = account.identityKey == active?.identityKey
                    AccountCard(
                        account = account,
                        isActive = isActive,
                        onSelect = { viewModel.switchAccount(account) },
                        onCopy = {
                            copyToClipboard(context, "邮箱地址", account.address)
                            viewModel.showToast("已复制 ${account.address}")
                        },
                        onVerify = { viewModel.verifyActiveAccount() },
                        onDelete = { pendingDelete = account },
                    )
                    HorizontalDivider()
                }
            }
        }
    }

    if (showCreate) {
        CreateMailboxDialog(
            domains = capabilities?.domains.orEmpty(),
            customNameDisabled = capabilities?.customNameDisabled == true,
            randomSubdomainAllowed = capabilities?.randomSubdomainDomains.orEmpty().isNotEmpty(),
            onDismiss = { showCreate = false },
            onConfirm = { name, domain, randomSubdomain ->
                viewModel.createMailbox(name, domain, randomSubdomain)
                showCreate = false
            },
        )
    }

    if (showImport) {
        ImportMailboxDialog(
            onDismiss = { showImport = false },
            onImportJwt = { jwt ->
                viewModel.importAccountByJwt(jwt)
                showImport = false
            },
            onLogin = { email, password ->
                viewModel.loginWithAddressPassword(email, password)
                showImport = false
            },
        )
    }

    pendingDelete?.let { target ->
        DeleteMailboxDialog(
            account = target,
            onRemoveLocal = {
                viewModel.removeAccountLocally(target)
                viewModel.showToast("已从本机移除 ${target.address}")
                pendingDelete = null
            },
            onDeleteOnServer = {
                viewModel.deleteAccountOnServer(target)
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null },
        )
    }

    if (syncing) {
        Text(
            text = "正在处理…",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(12.dp),
        )
    }
}

/**
 * Deleting a mailbox has two genuinely different meanings, so both are offered
 * explicitly instead of hiding one behind a checkbox:
 *
 *  - remove locally only (nothing is destroyed on the server)
 *  - delete on the server, which also cascades to all of that mailbox's mail
 */
@Composable
private fun DeleteMailboxDialog(
    account: Account,
    onRemoveLocal: () -> Unit,
    onDeleteOnServer: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("移除邮箱") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = account.address,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = FontFamily.Monospace,
                    ),
                )
                Text(
                    text = "「仅本机移除」不会影响服务器上的邮箱和邮件，" +
                        "之后仍可用凭证重新导入。\n" +
                        "「服务器删除」会连同该邮箱的全部邮件一起永久删除，无法恢复。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDeleteOnServer) {
                Text("服务器删除", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onDismiss) { Text("取消") }
                TextButton(onClick = onRemoveLocal) { Text("仅本机移除") }
            }
        },
    )
}

@Composable
private fun AccountCard(
    account: Account,
    isActive: Boolean,
    onSelect: () -> Unit,
    onCopy: () -> Unit,
    onVerify: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .clickable(onClick = onSelect),
        colors = CardDefaults.cardColors(
            containerColor = if (isActive) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surface
            },
        ),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isActive) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = "当前使用",
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = account.address,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = FontFamily.Monospace,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = if (isActive) 6.dp else 0.dp),
                )
                IconButton(onClick = onCopy) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "复制地址")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.Delete, contentDescription = "删除邮箱")
                }
            }

            Text(
                text = buildString {
                    append("创建于 ")
                    append(AppTime.formatFull(account.createdAt))
                    if (account.addressId != null) append(" · ID ${account.addressId}")
                    if (!account.passwordHash.isNullOrBlank()) append(" · 已设地址密码")
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = account.baseUrl,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (isActive) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onVerify) { Text("校验凭证") }
                }
            }
        }
    }
}

/**
 * Create dialog.
 *
 * Random naming is the default and relies on the server generating the name
 * (the `name` field is omitted from the request). A custom name is offered only
 * when the deployment has not disabled custom names.
 */
@Composable
private fun CreateMailboxDialog(
    domains: List<DomainOption>,
    customNameDisabled: Boolean,
    randomSubdomainAllowed: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (name: String?, domain: String?, randomSubdomain: Boolean) -> Unit,
) {
    var useCustomName by remember { mutableStateOf(false) }
    var customName by remember { mutableStateOf("") }
    var selectedDomain by remember { mutableStateOf(domains.firstOrNull()?.domain) }
    var randomSubdomain by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建邮箱") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "默认由服务器生成随机名称，最省事也最不容易撞名。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (!customNameDisabled) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = useCustomName,
                            onCheckedChange = { useCustomName = it },
                        )
                        Text("自定义名称", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (useCustomName) {
                        OutlinedTextField(
                            value = customName,
                            onValueChange = { customName = it },
                            label = { Text("名称（仅小写字母和数字）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                if (domains.size > 1) {
                    Text("选择域名", style = MaterialTheme.typography.labelMedium)
                    domains.forEach { option ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selectedDomain = option.domain
                                    // Random subdomains are per-domain, so reset
                                    // when the domain changes.
                                    randomSubdomain = false
                                },
                        ) {
                            RadioButton(
                                selected = selectedDomain == option.domain,
                                onClick = { selectedDomain = option.domain },
                            )
                            Text(
                                text = if (option.label == option.domain) {
                                    option.domain
                                } else {
                                    "${option.label}（${option.domain}）"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                } else if (domains.size == 1) {
                    Text(
                        text = "域名：${domains.first().domain}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    Text(
                        text = "服务器未返回可用域名，请检查 Worker 的 DOMAINS 配置。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                val currentSupportsRandom = domains
                    .firstOrNull { it.domain == selectedDomain }
                    ?.supportsRandomSubdomain == true
                if (randomSubdomainAllowed && currentSupportsRandom) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = randomSubdomain,
                            onCheckedChange = { randomSubdomain = it },
                        )
                        Text("使用随机二级域名", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val name = if (useCustomName && !customNameDisabled) {
                        customName.trim().ifBlank { null }
                    } else {
                        null
                    }
                    onConfirm(name, selectedDomain, randomSubdomain)
                },
                enabled = domains.isNotEmpty() && (!useCustomName || customName.isNotBlank()),
            ) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** Import an existing mailbox either by pasted JWT or by address + password. */
@Composable
private fun ImportMailboxDialog(
    onDismiss: () -> Unit,
    onImportJwt: (String) -> Unit,
    onLogin: (String, String) -> Unit,
) {
    var mode by remember { mutableStateOf(ImportMode.JWT) }
    var jwt by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导入已有邮箱") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = mode == ImportMode.JWT,
                        onClick = { mode = ImportMode.JWT },
                        label = { Text("凭证 JWT") },
                    )
                    FilterChip(
                        selected = mode == ImportMode.PASSWORD,
                        onClick = { mode = ImportMode.PASSWORD },
                        label = { Text("邮箱+密码") },
                    )
                }

                when (mode) {
                    ImportMode.JWT -> {
                        Text(
                            text = "在网页版前端创建/登录邮箱后可复制到「凭证」。粘进来即可校验并导入。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = jwt,
                            onValueChange = { jwt = it },
                            label = { Text("Address JWT") },
                            minLines = 3,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    ImportMode.PASSWORD -> {
                        Text(
                            text = "需要服务器开启 ENABLE_ADDRESS_PASSWORD。密码会在本机做 SHA-256 后发送。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = email,
                            onValueChange = { email = it },
                            label = { Text("完整邮箱地址") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("地址密码") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    when (mode) {
                        ImportMode.JWT -> onImportJwt(jwt.trim())
                        ImportMode.PASSWORD -> onLogin(email.trim(), password)
                    }
                },
                enabled = when (mode) {
                    ImportMode.JWT -> jwt.isNotBlank()
                    ImportMode.PASSWORD -> email.isNotBlank() && password.isNotEmpty()
                },
            ) { Text("导入") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

private enum class ImportMode { JWT, PASSWORD }
