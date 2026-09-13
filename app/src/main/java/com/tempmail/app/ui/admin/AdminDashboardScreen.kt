package com.tempmail.app.ui.admin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.tempmail.app.ui.AppViewModel
import com.tempmail.app.ui.components.ErrorBanner
import com.tempmail.app.ui.components.NoticeBanner

/**
 * Tier A: the deployment overview.
 *
 * `GET /admin/statistics` returns exactly six counters and nothing else, so
 * there is no "unknown mail" figure here — that count is only reachable through
 * the mail browser's "无主邮件" tab.
 */
@Composable
fun AdminDashboardScreen(viewModel: AppViewModel) {
    val statistics by viewModel.statistics.collectAsState()
    val loading by viewModel.adminLoading.collectAsState()
    val error by viewModel.adminError.collectAsState()
    val notice by viewModel.adminNotice.collectAsState()
    val capabilities by viewModel.capabilities.collectAsState()

    LaunchedEffect(Unit) {
        if (statistics == null) viewModel.loadStatistics()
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

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text("服务器概览", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "版本 ${capabilities?.version ?: "未知"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = { viewModel.loadStatistics() }, enabled = !loading) {
                Text(if (loading) "刷新中…" else "刷新")
            }
        }

        val stats = statistics
        if (stats == null) {
            Text(
                text = if (loading) "正在读取统计信息…" else "尚未获取到统计数据。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatCard("邮件总数", stats.mailCount, Modifier.weight(1f))
                StatCard("邮箱总数", stats.addressCount, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatCard("7 天活跃邮箱", stats.activeAddressCount7Days, Modifier.weight(1f))
                StatCard("30 天活跃邮箱", stats.activeAddressCount30Days, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatCard("用户总数", stats.userCount, Modifier.weight(1f))
                StatCard("已发送邮件", stats.sendMailCount, Modifier.weight(1f))
            }
        }

        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("说明", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = "「活跃邮箱」指 updated_at 在最近 7/30 天内有更新的地址。" +
                        "「邮件总数」是 raw_mails 的总行数，包含无主邮件。",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    text = "上方标签页可切换到「邮箱 / 邮件 / 用户」进行管理与清理。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        OutlinedButton(
            onClick = { viewModel.adminSignOut() },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("退出管理员登录")
        }
    }
}

@Composable
private fun StatCard(
    label: String,
    value: Long?,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value?.toString() ?: "-",
                style = MaterialTheme.typography.headlineSmall,
            )
        }
    }
}
