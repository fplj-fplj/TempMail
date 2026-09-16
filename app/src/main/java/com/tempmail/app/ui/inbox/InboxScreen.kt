package com.tempmail.app.ui.inbox

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tempmail.app.data.AppTime
import com.tempmail.app.data.model.Message
import com.tempmail.app.data.model.PollInterval
import com.tempmail.app.ui.AppViewModel
import com.tempmail.app.ui.components.CodeChip
import com.tempmail.app.ui.components.ConfirmDialog
import com.tempmail.app.ui.components.EmptyState
import com.tempmail.app.ui.components.ErrorBanner
import com.tempmail.app.ui.components.NoticeBanner
import com.tempmail.app.ui.components.copyToClipboard

/**
 * The inbox: the app's primary screen.
 *
 * Shows the active address (tappable to copy), an unread count, the polling
 * state, and the mail list. Verification codes appear directly on each row so
 * the common case — grab a code — never requires opening the message.
 */
@Composable
fun InboxScreen(
    viewModel: AppViewModel,
    onOpenMessage: (Message) -> Unit,
    onGoToSettings: () -> Unit,
    onGoToMailboxes: () -> Unit,
) {
    val context = LocalContext.current
    val messages by viewModel.messages.collectAsState()
    val account by viewModel.activeAccount.collectAsState()
    // Observed, not passed in as a one-off value. The previous snapshot meant that
    // saving an address in Settings left the inbox claiming no server was
    // configured until the app was restarted.
    val baseUrlConfigured by viewModel.configured.collectAsState()
    val syncing by viewModel.syncing.collectAsState()
    val error by viewModel.mailboxError.collectAsState()
    val notice by viewModel.mailboxNotice.collectAsState()
    val usingRawFallback by viewModel.usingRawFallback.collectAsState()
    val capabilities by viewModel.capabilities.collectAsState()
    val listState = rememberLazyListState()

    var pendingDelete by remember { mutableStateOf<Message?>(null) }

    val unread = messages.count { !it.read }
    val pollInterval = viewModel.pollInterval

    // Jump back to the newest mail whenever a refresh brings something in.
    LaunchedEffect(messages.firstOrNull()?.id) {
        if (messages.isNotEmpty() && listState.firstVisibleItemIndex <= 2) {
            listState.animateScrollToItem(0)
        }
    }

    if (!baseUrlConfigured) {
        EmptyState(
            title = "还没有配置服务器",
            description = "请先到「设置」填写你的临时邮箱 API 地址，例如 https://mail.example.com",
            action = {
                FilledTonalButton(onClick = onGoToSettings) { Text("去设置") }
            },
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        AddressHeader(
            address = account?.address.orEmpty(),
            unread = unread,
            syncing = syncing,
            pollInterval = pollInterval,
            onCopyAddress = {
                val current = account?.address
                if (!current.isNullOrBlank()) {
                    copyToClipboard(context, "邮箱地址", current)
                    viewModel.showToast("已复制地址")
                }
            },
            onRefresh = { viewModel.refresh(full = false) },
            onFullRefresh = { viewModel.refresh(full = true) },
            onMarkAllRead = { viewModel.markAllRead() },
        )

        ActionRow(
            onCreateRandom = {
                // Choosing a domain matters only when the deployment offers more
                // than one; otherwise let the server pick.
                val domains = capabilities?.domains.orEmpty()
                viewModel.createMailbox(
                    name = null,
                    domain = domains.singleOrNull()?.domain,
                    enableRandomSubdomain = false,
                )
            },
            onManageMailboxes = onGoToMailboxes,
            enabled = capabilities?.creationAllowed != false,
            turnstileBlocked = capabilities?.turnstileEnabled == true,
        )

        if (error != null) {
            ErrorBanner(
                message = error!!,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                onRetry = { viewModel.refresh(full = false) },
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
        if (usingRawFallback) {
            NoticeBanner(
                message = "该部署不支持服务端解析接口，已自动切换为本地解析邮件（功能不受影响）",
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                onDismiss = null,
            )
        }

        HorizontalDivider()

        when {
            account == null -> EmptyState(
                title = "还没有邮箱",
                description = "点击上方「生成随机邮箱」创建第一个地址，或在「邮箱」页导入已有凭证。",
            )

            messages.isEmpty() && !syncing -> EmptyState(
                title = "收件箱是空的",
                description = "把这个地址用在需要邮箱的地方，收到的邮件会自动出现在这里。" +
                    "当前每 ${pollInterval.seconds.takeIf { it > 0 } ?: 0} 秒自动检查一次。",
            )

            else -> LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
            ) {
                items(items = messages, key = { it.id }) { message ->
                    MessageRow(
                        message = message,
                        onClick = { onOpenMessage(message) },
                        onLongClick = { pendingDelete = message },
                        onCopyCode = { code ->
                            copyToClipboard(context, "验证码", code)
                            viewModel.showToast("验证码 $code 已复制")
                            viewModel.markRead(message.id)
                        },
                    )
                    HorizontalDivider()
                }
                if (syncing) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }

    pendingDelete?.let { target ->
        ConfirmDialog(
            title = "删除邮件",
            message = "确定删除「${target.subject}」？此操作会在服务器上删除该邮件。",
            confirmLabel = "删除",
            destructive = true,
            onConfirm = { viewModel.deleteMessage(target.id) },
            onDismiss = { pendingDelete = null },
        )
    }
}

@Composable
private fun AddressHeader(
    address: String,
    unread: Int,
    syncing: Boolean,
    pollInterval: PollInterval,
    onCopyAddress: () -> Unit,
    onRefresh: () -> Unit,
    onFullRefresh: () -> Unit,
    onMarkAllRead: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = address.ifBlank { "未选择邮箱" },
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = FontFamily.Monospace,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .clickable(enabled = address.isNotBlank(), onClick = onCopyAddress),
                    )
                    if (address.isNotBlank()) {
                        Icon(
                            imageVector = Icons.Filled.ContentCopy,
                            contentDescription = "复制地址",
                            modifier = Modifier
                                .size(16.dp)
                                .clickable(onClick = onCopyAddress),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                val status = when {
                    syncing -> "正在检查新邮件…"
                    pollInterval.seconds <= 0 -> "自动刷新已关闭"
                    else -> "每 ${pollInterval.label} 自动检查"
                }
                Text(
                    text = if (unread > 0) "$unread 封未读 · $status" else status,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (unread > 0) {
                IconButton(onClick = onMarkAllRead) {
                    Icon(Icons.Filled.DoneAll, contentDescription = "全部标为已读")
                }
            }
            IconButton(
                onClick = onRefresh,
                enabled = !syncing,
            ) {
                if (syncing) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp))
                } else {
                    Icon(Icons.Filled.Refresh, contentDescription = "刷新")
                }
            }
            // Long-press style full refresh is exposed as a separate small button
            // so a stale anchor can always be recovered without hunting.
            TextButton(onClick = onFullRefresh, enabled = !syncing) {
                Text("重载", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun ActionRow(
    onCreateRandom: () -> Unit,
    onManageMailboxes: () -> Unit,
    enabled: Boolean,
    turnstileBlocked: Boolean,
) {
    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                onClick = onCreateRandom,
                enabled = enabled,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("  生成随机邮箱")
            }
            TextButton(onClick = onManageMailboxes) { Text("管理邮箱") }
        }
        if (turnstileBlocked) {
            Text(
                text = "注意：该部署启用了 Cloudflare Turnstile 人机验证，应用无法自动创建邮箱。" +
                    "请先在网页端创建，再用「凭证登录」导入。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 4.dp),
            )
        } else if (!enabled) {
            Text(
                text = "该部署已禁用自行创建邮箱（ENABLE_USER_CREATE_EMAIL=false）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageRow(
    message: Message,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onCopyCode: (String) -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            // Long-press also opens the delete confirmation. It used to be an
            // accepted-but-unwired parameter, so long-pressing did nothing.
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        colors = CardDefaults.cardColors(
            containerColor = if (message.read) {
                MaterialTheme.colorScheme.surface
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = if (message.read) 0.dp else 1.dp),
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!message.read) {
                    Box(
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .size(7.dp)
                            .background(MaterialTheme.colorScheme.primary, CircleShape),
                    )
                }
                Text(
                    text = message.senderDisplay,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (message.read) FontWeight.Normal else FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = AppTime.formatDisplay(message.createdAtRaw),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // An explicit delete affordance. Relying on long-press alone was
                // undiscoverable (and the gesture was not even wired up).
                IconButton(
                    onClick = onLongClick,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = "删除邮件",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Text(
                text = message.subject,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (message.read) FontWeight.Normal else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )

            Text(
                text = message.preview,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )

            if (!message.code.isNullOrBlank()) {
                Row(
                    modifier = Modifier.padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CodeChip(code = message.code!!, onClick = onCopyCode)
                    if (message.attachments.isNotEmpty()) {
                        Text(
                            text = "${message.attachments.size} 个附件",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else if (message.attachments.isNotEmpty()) {
                Text(
                    text = "${message.attachments.size} 个附件",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}
