package com.tempmail.app.ui.admin

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.tempmail.app.data.AppTime
import com.tempmail.app.data.model.AdminUser
import com.tempmail.app.ui.AppViewModel
import com.tempmail.app.ui.components.ConfirmDialog
import com.tempmail.app.ui.components.EmptyState
import com.tempmail.app.ui.components.ErrorBanner
import com.tempmail.app.ui.components.NoticeBanner
import com.tempmail.app.ui.components.copyToClipboard

/**
 * Tier C: user management.
 *
 * `GET /admin/users` returns the user's email, timestamps, role text and how
 * many addresses are bound to them. Note that **both** the create and the
 * password-reset endpoints store the password exactly as supplied — unlike
 * address passwords, the client must NOT hash it here.
 */
@Composable
fun AdminUserListScreen(
    viewModel: AppViewModel,
    onOpenUser: (AdminUser) -> Unit,
) {
    val context = LocalContext.current
    val users by viewModel.adminUsers.collectAsState()
    val total by viewModel.adminUserTotal.collectAsState()
    val loading by viewModel.adminLoading.collectAsState()
    val loadingMore by viewModel.adminLoadingMore.collectAsState()
    val error by viewModel.adminError.collectAsState()
    val notice by viewModel.adminNotice.collectAsState()
    val query by viewModel.userQuery.collectAsState()

    var queryInput by remember { mutableStateOf(query) }
    var showCreate by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<AdminUser?>(null) }

    LaunchedEffect(Unit) {
        if (users.isEmpty()) {
            viewModel.loadUsers()
            viewModel.loadRoles()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = queryInput,
            onValueChange = { queryInput = it },
            label = { Text("按邮箱搜索用户") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            singleLine = true,
            trailingIcon = {
                TextButton(onClick = {
                    viewModel.setUserQuery(queryInput)
                    viewModel.loadUsers()
                }) { Text("搜索") }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "共 ${total?.toString() ?: "?"} 个用户 · 已加载 ${users.size}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { viewModel.loadUsers() }, enabled = !loading) {
                    Text(if (loading) "刷新中…" else "刷新")
                }
                TextButton(onClick = { showCreate = true }) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(" 新建用户")
                }
            }
        }

        if (error != null) {
            ErrorBanner(
                message = error!!,
                modifier = Modifier.padding(horizontal = 12.dp),
                onRetry = { viewModel.loadUsers() },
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

        if (users.isEmpty() && !loading) {
            EmptyState(
                title = "没有用户",
                description = "该部署可能未开放用户注册，或搜索条件没有匹配结果。",
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(items = users, key = { it.id }) { user ->
                    UserRow(
                        user = user,
                        onOpen = { onOpenUser(user) },
                        onCopy = {
                            copyToClipboard(context, "用户邮箱", user.displayEmail)
                            viewModel.showToast("已复制 ${user.displayEmail}")
                        },
                        onDelete = { pendingDelete = user },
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
                            viewModel.hasMoreUsers() -> FilledTonalButton(
                                onClick = { viewModel.loadUsers(append = true) },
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
        CreateUserDialog(
            onDismiss = { showCreate = false },
            onConfirm = { email, password ->
                viewModel.adminCreateUser(email, password)
                showCreate = false
            },
        )
    }

    pendingDelete?.let { target ->
        ConfirmDialog(
            title = "删除用户",
            message = "将删除用户 ${target.displayEmail} 及其地址绑定关系。" +
                "该用户创建的邮箱地址本身不会被删除。",
            confirmLabel = "删除",
            destructive = true,
            onConfirm = { viewModel.adminDeleteUser(target) },
            onDismiss = { pendingDelete = null },
        )
    }
}

@Composable
private fun UserRow(
    user: AdminUser,
    onOpen: () -> Unit,
    onCopy: () -> Unit,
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
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = user.displayEmail.ifBlank { "(无邮箱)" },
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = "ID ${user.id} · 绑定邮箱 ${user.addressCount ?: 0} 个",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onCopy) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "复制邮箱")
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = "删除用户",
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }

            Row(
                modifier = Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val role = user.roleText
                if (role.isNullOrBlank()) {
                    Text(
                        text = "默认角色",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .background(
                                MaterialTheme.colorScheme.primaryContainer,
                                MaterialTheme.shapes.small,
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = role,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                Text(
                    text = "创建 ${AppTime.formatDisplay(user.createdAt)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * Creates a user.
 *
 * The password is sent as typed. `POST /admin/users` stores it verbatim (the
 * backend only validates length 1..100), so hashing it here would silently
 * break the user's ability to log in.
 */
@Composable
private fun CreateUserDialog(
    onDismiss: () -> Unit,
    onConfirm: (email: String, password: String) -> Unit,
) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建用户") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "密码会以明文形式由服务器保存（长度 1-100 字符）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("邮箱") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密码") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(email.trim(), password) },
                enabled = email.isNotBlank() && password.isNotEmpty() && password.length <= 100,
            ) { Text("创建") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
