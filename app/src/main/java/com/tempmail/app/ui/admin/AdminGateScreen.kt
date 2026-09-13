package com.tempmail.app.ui.admin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.tempmail.app.ui.AppViewModel
import com.tempmail.app.ui.components.ErrorBanner
import com.tempmail.app.ui.components.NoticeBanner

/**
 * Admin password gate.
 *
 * The password is verified with `POST /open_api/admin_login` (which compares
 * `SHA-256(plaintext)`) and then kept for the raw `x-admin-auth` header that the
 * `/admin/\*` routes require. Those two forms are not interchangeable, which is
 * why the check and the storage happen in one place.
 *
 * The password itself is stored in the same private, backup-excluded file as the
 * mailbox credentials, so the admin tab stays available after a restart.
 */
@Composable
fun AdminGateScreen(viewModel: AppViewModel) {
    val error by viewModel.adminError.collectAsState()
    val loading by viewModel.adminLoading.collectAsState()
    val capabilities by viewModel.capabilities.collectAsState()

    var password by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf<String?>(null) }

    val adminCheckDisabled = capabilities?.adminPasswordCheckDisabled == true

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("管理员登录", style = MaterialTheme.typography.titleLarge)
        Text(
            text = "使用服务器 ADMIN_PASSWORDS 中配置的管理员密码。" +
                "登录后可以管理全站的邮箱、邮件和用户。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (adminCheckDisabled) {
            NoticeBanner(
                message = "服务器设置了 DISABLE_ADMIN_PASSWORD_CHECK=true，" +
                    "管理接口没有密码保护，任意密码均可进入。",
            )
        }

        if (error != null) {
            ErrorBanner(message = error!!, onDismiss = { viewModel.clearAdminError() })
        }
        notice?.let { NoticeBanner(message = it, onDismiss = { notice = null }) }

        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("管理员密码") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )

        Button(
            onClick = { viewModel.adminSignIn(password) },
            enabled = !loading && (password.isNotBlank() || adminCheckDisabled),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(if (loading) "验证中…" else "登录")
        }

        if (adminCheckDisabled) {
            Text(
                text = "提示：该部署未校验管理员密码，直接点「登录」即可（可留空）。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
