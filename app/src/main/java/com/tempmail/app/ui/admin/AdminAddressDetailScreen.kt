package com.tempmail.app.ui.admin

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tempmail.app.data.AppTime
import com.tempmail.app.data.model.AdminAddress
import com.tempmail.app.data.model.Message
import com.tempmail.app.mail.MimeParser
import com.tempmail.app.ui.AppViewModel
import com.tempmail.app.ui.components.CodeChip
import com.tempmail.app.ui.components.ConfirmDialog
import com.tempmail.app.ui.components.CopyRow
import com.tempmail.app.ui.components.EmptyState
import com.tempmail.app.ui.components.copyToClipboard

/**
 * One address from the admin perspective: its metadata plus its inbox.
 *
 * Mail is read through `GET /admin/mails?address=...`, which returns raw MIME
 * only, so each row is run through the local MIME parser. Deleting here removes
 * the message from the server regardless of which address owns it.
 */
@Composable
fun AdminAddressDetailScreen(
    viewModel: AppViewModel,
    address: AdminAddress,
    onOpenMail: (Message) -> Unit,
) {
    val context = LocalContext.current
    val rows by viewModel.adminMailRows.collectAsState()
    val total by viewModel.adminMailTotal.collectAsState()
    val loading by viewModel.adminMailLoading.collectAsState()

    var pendingDelete by remember { mutableStateOf<Message?>(null) }

    LaunchedEffect(address.id) {
        viewModel.setAdminMailFilter(address.displayName)
        viewModel.setShowUnknownMail(false)
        viewModel.loadAdminMails()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                CopyRow(
                    label = "邮箱地址",
                    value = address.displayName,
                    monospace = true,
                    onCopied = { viewModel.showToast("已复制地址") },
                )
                CopyRow(label = "地址 ID", value = address.id.toString())
                CopyRow(label = "创建时间", value = AppTime.formatFull(address.createdAt))
                CopyRow(label = "最后更新", value = AppTime.formatFull(address.updatedAt))
                CopyRow(label = "来源", value = address.sourceMeta.orEmpty())
                CopyRow(
                    label = "收件 / 发件",
                    value = "${address.mailCount ?: 0} / ${address.sendCount ?: 0}",
                )

                Row(
                    modifier = Modifier.padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(onClick = { viewModel.adminTakeOver(address) }) {
                        Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("  接管该邮箱")
                    }
                    TextButton(onClick = { viewModel.adminClearInbox(address) }) {
                        Text("清空收件")
                    }
                    TextButton(onClick = { viewModel.loadAdminMails() }) {
                        Text("刷新邮件")
                    }
                }
            }
        }

        HorizontalDivider()

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "收件箱：共 ${total?.toString() ?: "?"} 封",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (loading) CircularProgressIndicator(modifier = Modifier.size(16.dp))
        }

        if (rows.isEmpty() && !loading) {
            EmptyState(title = "该邮箱没有邮件", description = "收件箱为空，或被自动清理策略清掉了。")
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(items = rows, key = { it.id }) { message ->
                    AdminMailRow(
                        message = message,
                        onClick = { onOpenMail(message) },
                        onDelete = { pendingDelete = message },
                        onCopied = { viewModel.showToast(it) },
                    )
                    HorizontalDivider()
                }
                if (rows.size < (total ?: 0)) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            FilledTonalButton(onClick = { viewModel.loadAdminMails(append = true) }) {
                                Text("加载更多")
                            }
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

/** A compact mail row used by both admin mail views. */
@Composable
fun AdminMailRow(
    message: Message,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    onCopied: (String) -> Unit,
    showAddress: Boolean = false,
) {
    val context = LocalContext.current
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = message.senderDisplay,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "ID ${message.id}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = "删除邮件",
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }

            Text(
                text = message.subject,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            if (showAddress) {
                Text(
                    text = "收件地址：${message.toAddress.ifBlank { "(未知)" }}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Text(
                text = "${AppTime.formatFull(message.createdAtRaw)} · ${message.preview}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (!message.code.isNullOrBlank()) {
                Row(modifier = Modifier.padding(top = 6.dp)) {
                    CodeChip(code = message.code!!) { code ->
                        copyToClipboard(context, "验证码", code)
                        onCopied("验证码 $code 已复制")
                    }
                }
            }
        }
    }
}
