package com.tempmail.app.ui.admin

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.unit.dp
import com.tempmail.app.data.model.Message
import com.tempmail.app.ui.AppViewModel
import com.tempmail.app.ui.components.ConfirmDialog
import com.tempmail.app.ui.components.EmptyState
import com.tempmail.app.ui.components.ErrorBanner

/**
 * Tier B: the deployment-wide mail browser.
 *
 * Two views share one list because the backend exposes them as a single
 * endpoint with a filter:
 *
 *  - **全部邮件** (`GET /admin/mails`) — every message, optionally narrowed to
 *    one address.
 *  - **无主邮件** (`GET /admin/mails_unknow`) — messages whose recipient address
 *    no longer exists, which is where leaked or deleted-mailbox traffic shows up.
 *
 * Both return raw MIME, so rows are parsed locally before display.
 */
@Composable
fun AdminMailBrowserScreen(viewModel: AppViewModel) {
    val rows by viewModel.adminMailRows.collectAsState()
    val total by viewModel.adminMailTotal.collectAsState()
    val loading by viewModel.adminMailLoading.collectAsState()
    val showUnknown by viewModel.showUnknownMail.collectAsState()
    val filter by viewModel.adminMailFilter.collectAsState()
    val error by viewModel.adminError.collectAsState()

    var filterInput by remember { mutableStateOf(filter) }
    var pendingDelete by remember { mutableStateOf<Message?>(null) }

    // Load only on first entry so switching admin tabs does not re-query.
    LaunchedEffect(Unit) {
        if (rows.isEmpty()) viewModel.loadAdminMails()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = !showUnknown,
                onClick = {
                    viewModel.setAdminMailFilter("")
                    filterInput = ""
                    viewModel.setShowUnknownMail(false)
                },
                label = { Text("全部邮件") },
            )
            FilterChip(
                selected = showUnknown,
                onClick = {
                    viewModel.setShowUnknownMail(true)
                },
                label = { Text("无主邮件") },
            )
        }

        if (!showUnknown) {
            OutlinedTextField(
                value = filterInput,
                onValueChange = { filterInput = it },
                label = { Text("按收件地址过滤（留空为全部）") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                trailingIcon = {
                    TextButton(onClick = {
                        viewModel.setAdminMailFilter(filterInput)
                        viewModel.loadAdminMails()
                    }) { Text("过滤") }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
            )
        } else {
            Text(
                text = "无主邮件：收件地址在 address 表中已不存在。常见于邮箱被删除后仍收到的邮件。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "共 ${total?.toString() ?: "?"} 封 · 已加载 ${rows.size}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = { viewModel.loadAdminMails() }, enabled = !loading) {
                Text(if (loading) "读取中…" else "刷新")
            }
        }

        if (error != null) {
            ErrorBanner(
                message = error!!,
                modifier = Modifier.padding(horizontal = 12.dp),
                onRetry = { viewModel.loadAdminMails() },
                onDismiss = { viewModel.clearAdminError() },
            )
        }

        HorizontalDivider()

        if (rows.isEmpty() && !loading) {
            EmptyState(
                title = if (showUnknown) "没有无主邮件" else "没有邮件",
                description = if (showUnknown) {
                    "所有收到的邮件都能对应到一个存在的邮箱地址。"
                } else {
                    "换一个过滤条件，或确认服务器上确实还没有邮件。"
                },
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(items = rows, key = { it.id }) { message ->
                    AdminMailRow(
                        message = message,
                        onClick = { viewModel.openAdminMessage(message) },
                        onDelete = { pendingDelete = message },
                        onCopied = { viewModel.showToast(it) },
                        showAddress = true,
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
                            loading -> CircularProgressIndicator(modifier = Modifier.size(20.dp))
                            rows.size < (total ?: 0) -> FilledTonalButton(
                                onClick = { viewModel.loadAdminMails(append = true) },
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

    pendingDelete?.let { target ->
        ConfirmDialog(
            title = "删除邮件",
            message = "将在服务器上删除「${target.subject}」（ID ${target.id}）。无法恢复。",
            confirmLabel = "删除",
            destructive = true,
            onConfirm = { viewModel.adminDeleteMail(target.id) },
            onDismiss = { pendingDelete = null },
        )
    }
}
