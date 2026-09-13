package com.tempmail.app.ui.admin

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.tempmail.app.data.AppTime
import com.tempmail.app.data.model.AdminUser
import com.tempmail.app.ui.AppViewModel
import com.tempmail.app.ui.components.CopyRow
import com.tempmail.app.ui.components.EmptyState
import com.tempmail.app.ui.components.ErrorBanner
import com.tempmail.app.ui.components.NoticeBanner

/**
 * Tier C: everything about one user.
 *
 * Roles come from `GET /admin/user_roles`, which is a JSON array whose element
 * shape has varied across revisions, so it is rendered defensively. Assigning a
 * role posts `role_text`; sending an empty value clears the role server-side.
 *
 * The bound-address list uses `GET /admin/users/bind_address/:user_id`, the one
 * list endpoint in this API that returns no total count.
 */
@Composable
fun AdminUserDetailScreen(
    viewModel: AppViewModel,
    user: AdminUser,
) {
    val bound by viewModel.boundAddresses.collectAsState()
    val roles by viewModel.roles.collectAsState()
    val loading by viewModel.adminLoading.collectAsState()
    val error by viewModel.adminError.collectAsState()
    val notice by viewModel.adminNotice.collectAsState()

    var showResetPassword by remember { mutableStateOf(false) }
    var showRolePicker by remember { mutableStateOf(false) }

    LaunchedEffect(user.id) {
        viewModel.adminLoadBoundAddresses(user.id)
        if (roles.isEmpty()) viewModel.loadRoles()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (error != null) {
            ErrorBanner(message = error!!, onDismiss = { viewModel.clearAdminError() })
        }
        if (notice != null) {
            NoticeBanner(message = notice!!, onDismiss = { viewModel.clearAdminNotice() })
        }

        Card {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text("用户信息", style = MaterialTheme.typography.titleMedium)
                CopyRow(label = "邮箱", value = user.displayEmail)
                CopyRow(label = "用户 ID", value = user.id.toString())
                CopyRow(label = "创建时间", value = AppTime.formatFull(user.createdAt))
                CopyRow(label = "更新时间", value = AppTime.formatFull(user.updatedAt))
                CopyRow(label = "绑定邮箱数", value = (user.addressCount ?: 0).toString())
                CopyRow(
                    label = "角色",
                    value = user.roleText?.takeIf { it.isNotBlank() } ?: "默认角色（未单独设置）",
                )

                Row(
                    modifier = Modifier.padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(onClick = { showRolePicker = true }) { Text("设置角色") }
                    TextButton(onClick = { showResetPassword = true }) { Text("重置密码") }
                }
            }
        }

        Card {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("绑定的邮箱地址", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "该接口不返回总数，因此这里不做分页。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (bound.isEmpty() && !loading) {
                    Text(
                        text = "该用户没有绑定任何邮箱地址。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    bound.forEach { address ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column {
                                Text(
                                    text = address.displayName,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontFamily = FontFamily.Monospace,
                                    ),
                                )
                                Text(
                                    text = "ID ${address.id} · 收件 ${address.mailCount ?: 0} · " +
                                        "创建 ${AppTime.formatDisplay(address.createdAt)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            AssistChip(
                                onClick = { viewModel.adminTakeOver(address) },
                                label = { Text("接管") },
                            )
                        }
                    }
                }
            }
        }

        TextButton(onClick = { viewModel.adminLoadBoundAddresses(user.id) }) {
            Text("刷新绑定列表")
        }
    }

    if (showResetPassword) {
        ResetUserPasswordDialog(
            user = user,
            onDismiss = { showResetPassword = false },
            onConfirm = { newPassword ->
                viewModel.adminResetUserPassword(user.id, newPassword)
                showResetPassword = false
            },
        )
    }

    if (showRolePicker) {
        RolePickerDialog(
            roles = roles.map { it.roleId }.filter { it.isNotBlank() },
            current = user.roleText.orEmpty(),
            onDismiss = { showRolePicker = false },
            onPick = { role ->
                viewModel.adminSetUserRole(user, role)
                showRolePicker = false
            },
        )
    }
}

@Composable
private fun ResetUserPasswordDialog(
    user: AdminUser,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var password by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("重置用户密码") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(user.displayEmail, style = MaterialTheme.typography.bodyMedium)
                Text(
                    text = "密码以明文由服务器保存（长度 1-100），不会在此做哈希。请自行告知用户。",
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
                enabled = password.isNotEmpty() && password.length <= 100,
            ) { Text("重置") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/**
 * Role assignment.
 *
 * The role list is a server-side configuration (`USER_ROLES`), so an empty list
 * is normal on a deployment that does not use roles; clearing the role is always
 * offered because the backend deletes the row when `role_text` is empty.
 */
@Composable
private fun RolePickerDialog(
    roles: List<String>,
    current: String,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置用户角色") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (roles.isEmpty()) {
                    Text(
                        text = "服务器未返回可用角色（/admin/user_roles 为空）。" +
                            "角色需要先在 Worker 的 USER_ROLES 中配置。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text("当前：${current.ifBlank { "默认角色" }}")
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        roles.forEach { role ->
                            FilterChip(
                                selected = role == current,
                                onClick = { onPick(role) },
                                label = { Text(role) },
                            )
                        }
                    }
                }
                TextButton(onClick = { onPick("") }) {
                    Text("清除该用户的角色", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}
