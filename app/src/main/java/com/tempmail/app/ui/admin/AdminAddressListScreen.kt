package com.tempmail.app.ui.admin

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.tempmail.app.data.model.AdminAddress
import com.tempmail.app.data.remote.AdminAddressSort
import com.tempmail.app.data.remote.SortDirection
import com.tempmail.app.ui.AppViewModel
import com.tempmail.app.ui.components.ConfirmDialog
import com.tempmail.app.ui.components.EmptyState
import com.tempmail.app.ui.components.ErrorBanner
import com.tempmail.app.ui.components.NoticeBanner
import com.tempmail.app.ui.components.copyToClipboard

/**
 * Tier A/B: the full address list for the deployment.
 *
 * Supports server-side search and sorting. Only these six sort columns are
 * accepted by the backend (`id, name, created_at, updated_at, source_meta,
 * mail_count, send_count`); anything else silently falls back to `id`, so the UI
 * only offers the valid set.
 *
 * Note that `GET /admin/address` deliberately omits the `password` column, so
 * credentials are obtained on demand via `GET /admin/show_password/:id`, which
 * mints a fresh JWT for that address.
 */
@Composable
fun AdminAddressListScreen(
    viewModel: AppViewModel,
    onOpenAddress: (AdminAddress) -> Unit,
) {
    val context = LocalContext.current
    val addresses by viewModel.adminAddresses.collectAsState()
    val total by viewModel.adminAddressTotal.collectAsState()
    val loading by viewModel.adminLoading.collectAsState()
    val loadingMore by viewModel.adminLoadingMore.collectAsState()
    val error by viewModel.adminError.collectAsState()
    val notice by viewModel.adminNotice.collectAsState()
    val query by viewModel.addressQuery.collectAsState()
    val sort by viewModel.addressSort.collectAsState()
    val direction by viewModel.addressDirection.collectAsState()
    val capabilities by viewModel.capabilities.collectAsState()

    var queryInput by remember { mutableStateOf(query) }
    var showCreate by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<AdminAddress?>(null) }
    var pendingClear by remember { mutableStateOf<AdminAddress?>(null) }
    var pendingReset by remember { mutableStateOf<AdminAddress?>(null) }

    LaunchedEffect(Unit) {
        if (addresses.isEmpty()) viewModel.loadAddresses()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = queryInput,
            onValueChange = { queryInput = it },
            label = { Text("搜索邮箱地址") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            singleLine = true,
            trailingIcon = {
                TextButton(onClick = {
                    viewModel.setAddressQuery(queryInput)
                    viewModel.loadAddresses()
                }) { Text("搜索") }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )

        // Sort chips: tapping the active chip flips the direction.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            enumValues<AdminAddressSort>().forEach { option ->
                FilterChip(
                    selected = sort == option,
                    onClick = { viewModel.setAddressSort(option) },
                    label = {
                        Text(
                            if (sort == option) {
                                option.label + if (direction == SortDirection.ASC) " ↑" else " ↓"
                            } else {
                                option.label
                            },
                        )
                    },
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = buildString {
                    append("共 ")
                    append(total?.toString() ?: "?")
                    append(" 个邮箱")
                    if (addresses.isNotEmpty()) {
                        append(" · 已加载 ")
                        append(addresses.size)
                    }
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { viewModel.loadAddresses() }, enabled = !loading) {
                    Text(if (loading) "刷新中…" else "刷新")
                }
                TextButton(
                    onClick = { showCreate = true },
                    enabled = capabilities?.creationAllowed != false,
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(" 新建")
                }
            }
        }

        if (error != null) {
            ErrorBanner(
                message = error!!,
                modifier = Modifier.padding(horizontal = 12.dp),
                onRetry = { viewModel.loadAddresses() },
                onDismiss = { viewModel.clearAdminError() },
            )
        }
        if (notice != null) {
            NoticeBanner(
                message = notice!!,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                onDismiss = { viewModel.clearAdminNotice() },
            )
        }

        HorizontalDivider()

        if (addresses.isEmpty() && !loading) {
            EmptyState(
                title = "没有匹配的邮箱",
                description = if (query.isBlank()) {
                    "服务器上还没有任何邮箱地址。"
                } else {
                    "换个关键词试试，或清空搜索框后点「搜索」。"
                },
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(items = addresses, key = { it.id }) { address ->
                    AdminAddressRow(
                        address = address,
                        onOpen = { onOpenAddress(address) },
                        onTakeOver = { viewModel.adminTakeOver(address) },
                        onCopyName = {
                            copyToClipboard(context, "邮箱地址", address.displayName)
                            viewModel.showToast("已复制 ${address.displayName}")
                        },
                        onClearInbox = { pendingClear = address },
                        onResetPassword = { pendingReset = address },
                        onDelete = { pendingDelete = address },
                    )
                    HorizontalDivider()
                }

                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            loadingMore -> CircularProgressIndicator(modifier = Modifier.size(20.dp))
                            viewModel.hasMoreAddresses() -> FilledTonalButton(
                                onClick = { viewModel.loadAddresses(append = true) },
                            ) { Text("加载更多") }
                            else -> Text(
                                text = "已加载全部",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreate) {
        AdminCreateAddressDialog(
            domains = capabilities?.domains.orEmpty(),
            onDismiss = { showCreate = false },
            onConfirm = { name, domain, randomSubdomain ->
                viewModel.adminCreateAddress(name, domain, randomSubdomain)
                showCreate = false
            },
        )
    }

    pendingClear?.let { target ->
        ConfirmDialog(
            title = "清空收件箱",
            message = "将删除 ${target.displayName} 的全部收件（当前 ${target.mailCount ?: 0} 封）。邮件无法恢复。",
            confirmLabel = "清空",
            destructive = true,
            onConfirm = { viewModel.adminClearInbox(target) },
            onDismiss = { pendingClear = null },
        )
    }

    pendingDelete?.let { target ->
        ConfirmDialog(
            title = "删除邮箱",
            message = "将永久删除 ${target.displayName}，并连带删除它的全部收件（${target.mailCount ?: 0} 封）、" +
                "发件（${target.sendCount ?: 0} 封）、发件人记录与用户绑定。此操作在一个事务内执行，无法撤销。",
            confirmLabel = "永久删除",
            destructive = true,
            onConfirm = { viewModel.adminDeleteAddress(target) },
            onDismiss = { pendingDelete = null },
        )
    }

    pendingReset?.let { target ->
        AdminResetPasswordDialog(
            address = target,
            onDismiss = { pendingReset = null },
            onConfirm = { newPassword ->
                viewModel.adminResetAddressPassword(target.id, newPassword)
                pendingReset = null
            },
        )
    }
}

@Composable
private fun AdminAddressRow(
    address: AdminAddress,
    onOpen: () -> Unit,
    onTakeOver: () -> Unit,
    onCopyName: () -> Unit,
    onClearInbox: () -> Unit,
    onResetPassword: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .clickable(onClick = onOpen),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = address.displayName.ifBlank { "(无名称)" },
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontFamily = FontFamily.Monospace,
                    ),
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onCopyName) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "复制地址")
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = "删除邮箱",
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "ID ${address.id}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "收件 ${address.mailCount ?: 0}",
                    style = MaterialTheme.typography.labelSmall,
                )
                Text(
                    text = "发件 ${address.sendCount ?: 0}",
                    style = MaterialTheme.typography.labelSmall,
                )
                Text(
                    text = address.sourceMeta?.takeIf { it.isNotBlank() } ?: "来源未知",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Text(
                text = "创建 ${AppTime.formatDisplay(address.createdAt)} · 更新 ${AppTime.formatDisplay(address.updatedAt)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(
                modifier = Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                AssistChip(
                    onClick = onTakeOver,
                    label = { Text("接管") },
                    leadingIcon = {
                        Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                    },
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        labelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        leadingIconContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                )
                AssistChip(onClick = onClearInbox, label = { Text("清空收件") })
                AssistChip(onClick = onResetPassword, label = { Text("重置密码") })
            }
        }
    }
}

/**
 * Admin-side creation.
 *
 * Unlike the user endpoint, this one **requires** a name: the server rejects a
 * blank `name` with `400 Required field is missing`. Length, allow-domain and
 * name-regex checks are all skipped by the backend here, so the dialog only
 * insists on a non-empty name.
 */
@Composable
private fun AdminCreateAddressDialog(
    domains: List<com.tempmail.app.data.model.DomainOption>,
    onDismiss: () -> Unit,
    onConfirm: (name: String, domain: String?, randomSubdomain: Boolean) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var domain by remember { mutableStateOf(domains.firstOrNull()?.domain) }
    var randomSubdomain by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("管理员新建邮箱") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "管理员接口要求必须填写名称，且会跳过长度与域名白名单校验。" +
                        "创建来源会记为 admin。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("名称（必填）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (domains.size > 1) {
                    Text("选择域名", style = MaterialTheme.typography.labelMedium)
                    domains.forEach { option ->
                        FilterChip(
                            selected = domain == option.domain,
                            onClick = {
                                domain = option.domain
                                randomSubdomain = false
                            },
                            label = { Text(option.domain) },
                        )
                    }
                } else if (domains.size == 1) {
                    Text("域名：${domains.first().domain}", style = MaterialTheme.typography.bodySmall)
                }
                val supportsRandom = domains
                    .firstOrNull { it.domain == domain }
                    ?.supportsRandomSubdomain == true
                if (supportsRandom) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Checkbox(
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
                onClick = { onConfirm(name.trim(), domain, randomSubdomain) },
                enabled = name.isNotBlank(),
            ) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** Resets an address password; the value is hashed client-side before sending. */
@Composable
private fun AdminResetPasswordDialog(
    address: AdminAddress,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var password by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重置地址密码") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = address.displayName,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = FontFamily.Monospace,
                    ),
                )
                Text(
                    text = "仅在服务器开启 ENABLE_ADDRESS_PASSWORD 时可用。" +
                        "密码会在本机做 SHA-256 后发送（服务器直接存该哈希值），" +
                        "请自行记录，因为它不会以明文保存。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("新密码") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(password) },
                enabled = password.isNotBlank(),
            ) { Text("重置") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
