package com.tempmail.app.ui.settings

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.tempmail.app.TempMailApp
import com.tempmail.app.data.model.PollInterval
import com.tempmail.app.data.remote.ApiClient
import com.tempmail.app.ui.AppViewModel
import com.tempmail.app.ui.components.ConfirmDialog
import com.tempmail.app.ui.components.CopyRow
import com.tempmail.app.ui.components.ErrorBanner
import com.tempmail.app.ui.components.NoticeBanner

/**
 * Server and app configuration.
 *
 * The API base URL is the one thing that must be right for anything to work, so
 * it gets an explicit "test connection" action that reports the server version,
 * the domains it offers, and which optional features are enabled. Those flags
 * decide what the rest of the UI is allowed to offer — for example a deployment
 * with Cloudflare Turnstile enabled cannot have mailboxes created
 * programmatically, and one with address passwords disabled has no login path.
 */
@Composable
fun SettingsScreen(
    viewModel: AppViewModel,
) {
    val app = TempMailApp.get()
    val capabilities by viewModel.capabilities.collectAsState()
    val error by viewModel.mailboxError.collectAsState()
    val notice by viewModel.mailboxNotice.collectAsState()
    val probing by viewModel.probing.collectAsState()

    var baseUrlInput by remember { mutableStateOf(app.mailboxRepository.baseUrl) }
    var sitePasswordInput by remember { mutableStateOf(app.mailboxRepository.sitePassword) }
    var adminPasswordInput by remember { mutableStateOf(app.credentials.adminPassword) }
    var language by remember { mutableStateOf(app.mailboxRepository.language) }
    var pollSeconds by remember { mutableStateOf(app.prefs.pollIntervalSeconds) }
    var confirmWipe by remember { mutableStateOf(false) }
    val matchesSavedConfig = ApiClient.normalizeBaseUrl(baseUrlInput) == app.mailboxRepository.baseUrl &&
        sitePasswordInput.trim() == app.mailboxRepository.sitePassword

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (error != null) {
            ErrorBanner(message = error!!, onDismiss = { viewModel.clearMailboxError() })
        }
        if (notice != null) {
            NoticeBanner(message = notice!!, onDismiss = { viewModel.clearMailboxNotice() })
        }

        Card {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("服务器", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "填写你部署的 Worker/Pages 地址，与网页版前端同源。" +
                        "例如 https://mail.example.com。不填协议时默认按 https 处理。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                OutlinedTextField(
                    value = baseUrlInput,
                    onValueChange = { updated ->
                        val previous = ApiClient.normalizeBaseUrl(baseUrlInput)
                        if (previous.isNotEmpty() && previous != ApiClient.normalizeBaseUrl(updated)) {
                            sitePasswordInput = ""
                            adminPasswordInput = ""
                        }
                        baseUrlInput = updated
                    },
                    label = { Text("API 地址") },
                    singleLine = true,
                    placeholder = { Text("https://mail.example.com") },
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = sitePasswordInput,
                    onValueChange = { sitePasswordInput = it },
                    label = { Text("站点密码（可选）") },
                    supportingText = {
                        Text("仅当服务器设置了 PASSWORDS 环境变量时需要，会作为 x-custom-auth 发送。")
                    },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )

                OutlinedTextField(
                    value = adminPasswordInput,
                    onValueChange = { adminPasswordInput = it },
                    label = { Text("管理员密码（可选）") },
                    supportingText = {
                        Text("填写后底部会多出「管理」标签页。对应服务器 ADMIN_PASSWORDS。")
                    },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            if (viewModel.saveServerConfig(baseUrlInput, sitePasswordInput, adminPasswordInput)) {
                                viewModel.probeServer()
                            }
                        },
                        enabled = !probing && baseUrlInput.isNotBlank(),
                    ) {
                        Text(if (probing) "检查中…" else "保存并测试连接")
                    }
                    OutlinedButton(
                        onClick = {
                            if (viewModel.saveServerConfig(baseUrlInput, sitePasswordInput, adminPasswordInput)) {
                                viewModel.showToast("已保存")
                            }
                        },
                    ) {
                        Text("仅保存")
                    }
                }
            }
        }

        if (capabilities != null && matchesSavedConfig && !probing) {
            val caps = capabilities!!
            Card {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text("连接正常", style = MaterialTheme.typography.titleMedium)
                    CopyRow(label = "服务端版本", value = caps.version ?: "未知")
                    CopyRow(label = "站点标题", value = caps.title ?: "-")
                    CopyRow(
                        label = "可用域名（${caps.domains.size}）",
                        value = caps.domains.joinToString(", ") { it.domain }.ifBlank { "-" },
                    )
                    CopyRow(label = "地址前缀", value = caps.prefix.ifBlank { "（无）" })
                    CopyRow(
                        label = "名称长度限制",
                        value = "${caps.minAddressLen} - ${caps.maxAddressLen}",
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))

                    FeatureRow("自行创建邮箱", caps.creationAllowed)
                    FeatureRow("禁止自定义名称", caps.customNameDisabled)
                    FeatureRow("地址密码登录", caps.addressPasswordEnabled)
                    FeatureRow("用户可删除邮件", caps.enableUserDeleteEmail)
                    FeatureRow("Turnstile 人机验证", caps.turnstileEnabled)

                    if (caps.turnstileEnabled) {
                        WarningRow(
                            "该部署启用了 Turnstile。应用无法自动通过人机验证，" +
                                "「生成随机邮箱」会被服务器拒绝；请在网页端创建后用「导入/登录」导入凭证。",
                        )
                    }
                    if (caps.adminPasswordCheckDisabled) {
                        WarningRow(
                            "该部署设置了 DISABLE_ADMIN_PASSWORD_CHECK=true，/admin/* 接口对任何人开放，" +
                                "任何密码都能进入管理页。建议在服务器上关闭该选项。",
                        )
                    }
                }
            }
        }

        Card {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("收件刷新", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "应用只在前台轮询，不使用后台服务，也不会驻留通知。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                ) {
                    enumValues<PollInterval>().forEach { interval ->
                        FilterChip(
                            selected = pollSeconds == interval.seconds,
                            onClick = {
                                pollSeconds = interval.seconds
                                viewModel.setPollInterval(interval)
                            },
                            label = { Text(interval.label) },
                        )
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                Text("错误提示语言", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = "服务器返回的错误是纯文本，该选项决定它用中文还是英文（x-lang 请求头）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(
                        selected = language == "zh",
                        onClick = {
                            language = "zh"
                            viewModel.setLanguage("zh")
                        },
                        label = { Text("中文") },
                    )
                    FilterChip(
                        selected = language == "en",
                        onClick = {
                            language = "en"
                            viewModel.setLanguage("en")
                        },
                        label = { Text("English") },
                    )
                }
            }
        }

        Card {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("数据", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "凭证、站点密码与邮件缓存都保存在应用私有目录，且已排除出系统云备份与设备迁移。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                CopyRow(
                    label = "本机保存的邮箱数量",
                    value = app.credentials.accounts.size.toString(),
                )
                OutlinedButton(onClick = { confirmWipe = true }) {
                    Text("清除全部本机数据", color = MaterialTheme.colorScheme.error)
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("关于", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "TempMail 是 cloudflare_temp_email 的非官方 Android 客户端。" +
                        "收件刷新依赖前台轮询；应用不修改服务器，也不上传任何数据到你之外的第三方。",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "包名 com.tempmail.app · 版本 ${com.tempmail.app.BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                    ),
                )
            }
        }
    }

    if (confirmWipe) {
        ConfirmDialog(
            title = "清除全部本机数据",
            message = "将删除 API 地址、站点密码、管理员密码、所有已保存的邮箱凭证与邮件缓存。" +
                "服务器上的邮箱和邮件不会被删除。此操作不可撤销。",
            confirmLabel = "清除",
            destructive = true,
            onConfirm = {
                viewModel.wipeEverything()
                baseUrlInput = ""
                sitePasswordInput = ""
                adminPasswordInput = ""
                language = app.mailboxRepository.language
                pollSeconds = app.prefs.pollIntervalSeconds
            },
            onDismiss = { confirmWipe = false },
        )
    }
}

@Composable
private fun FeatureRow(label: String, enabled: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Text(
            text = if (enabled) "已开启" else "未开启",
            style = MaterialTheme.typography.bodySmall,
            color = if (enabled) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

@Composable
private fun WarningRow(text: String) {
    Row(
        modifier = Modifier.padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = Icons.Filled.Warning,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}
