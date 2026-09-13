package com.tempmail.app.ui.inbox

import android.annotation.SuppressLint
import android.webkit.WebView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.tempmail.app.data.AppTime
import com.tempmail.app.data.model.Message
import com.tempmail.app.mail.HtmlSanitizer
import com.tempmail.app.ui.AppViewModel
import com.tempmail.app.ui.components.CodeChip
import com.tempmail.app.ui.components.ConfirmDialog
import com.tempmail.app.ui.components.CopyRow
import com.tempmail.app.ui.components.NoticeBanner
import com.tempmail.app.ui.components.copyToClipboard

/**
 * Full mail view.
 *
 * The body is rendered in a WebView because real transactional mail is HTML and
 * frequently table-based, which Compose cannot lay out faithfully. Because mail
 * HTML is attacker controlled, the WebView is locked down hard:
 *
 *  - JavaScript disabled
 *  - file and content access disabled
 *  - network loads blocked, so tracking pixels and remote CSS never fire
 *  - navigation blocked, so a link cannot replace the mail view
 *
 * Remote resources are additionally stripped by [HtmlSanitizer] before the HTML
 * reaches the WebView, so this is defence in depth rather than the only barrier.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MailDetailScreen(
    viewModel: AppViewModel,
    message: Message,
) {
    val context = LocalContext.current
    val detail by viewModel.detailMessage.collectAsState()
    val loading by viewModel.detailLoading.collectAsState()

    // Prefer the fully-loaded version when it has arrived.
    val shown = detail?.takeIf { it.id == message.id } ?: message

    var confirmDelete by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = shown.subject.ifBlank { "(无主题)" },
                style = MaterialTheme.typography.titleMedium,
            )

            CopyRow(label = "发件人", value = shown.senderDisplay)
            if (shown.fromAddress.isNotBlank() && shown.fromName.isNotBlank()) {
                CopyRow(
                    label = "发件地址",
                    value = shown.fromAddress,
                    monospace = true,
                )
            }
            CopyRow(label = "收件地址", value = shown.toAddress, monospace = true)
            CopyRow(label = "时间", value = AppTime.formatFull(shown.createdAtRaw))
            CopyRow(label = "邮件 ID", value = shown.id.toString())
            if (shown.adminOnly) {
                NoticeBanner(
                    message = "该邮件来自管理端的全站邮件浏览器（无对应邮箱凭证），" +
                        "删除会直接作用于服务器。",
                )
            }
            if (shown.parsedLocally) {
                Text(
                    text = "正文由本地解析 MIME 得到",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (!shown.code.isNullOrBlank()) {
                Row(
                    modifier = Modifier.padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CodeChip(code = shown.code!!) { code ->
                        copyToClipboard(context, "验证码", code)
                        viewModel.showToast("验证码 $code 已复制")
                    }
                    Text(
                        text = "点击复制验证码",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                modifier = Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val bodyText = shown.text.ifBlank { HtmlSanitizer.toPlainText(shown.html) }
                Button(
                    onClick = {
                        copyToClipboard(context, "邮件全文", bodyText)
                        viewModel.showToast("已复制全文")
                    },
                    enabled = bodyText.isNotBlank(),
                ) {
                    Text("复制全文")
                }
                OutlinedButton(
                    onClick = {
                        copyToClipboard(context, "发件人", shown.fromAddress)
                        viewModel.showToast("已复制发件地址")
                    },
                    enabled = shown.fromAddress.isNotBlank(),
                ) {
                    Text("复制发件人")
                }
                IconButton(onClick = { confirmDelete = true }) {
                    Icon(Icons.Filled.Delete, contentDescription = "删除邮件")
                }
            }

            if (shown.attachments.isNotEmpty()) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                Text(
                    text = "附件（${shown.attachments.size}）",
                    style = MaterialTheme.typography.titleSmall,
                )
                shown.attachments.forEach { attachment ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Download,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = attachment.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = "${attachment.mimeType.ifBlank { "未知类型" }} · ${attachment.displaySize}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                NoticeBanner(message = "当前版本仅显示附件信息，不下载附件内容。")
            }
        }

        HorizontalDivider()

        Box(
            modifier = Modifier
                .fillMaxSize()
                .heightIn(min = 200.dp),
            contentAlignment = Alignment.Center,
        ) {
            when {
                loading -> CircularProgressIndicator()
                shown.hasHtml -> MailWebView(html = shown.html)
                shown.text.isNotBlank() -> PlainTextView(text = shown.text)
                else -> Text(
                    text = "这封邮件没有可显示的正文。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (confirmDelete) {
        ConfirmDialog(
            title = "删除邮件",
            message = "确定删除「${shown.subject}」？该操作会在服务器上删除。",
            confirmLabel = "删除",
            destructive = true,
            onConfirm = { viewModel.deleteDetailMessage(shown) },
            onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun PlainTextView(text: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        )
    }
}

/**
 * Renders sanitized mail HTML.
 *
 * `HtmlSanitizer.prepareForDisplay` both strips active/remote content and wraps
 * the result in a themed document with a viewport tag, so text is readable and
 * tables do not force horizontal scrolling.
 */
@Composable
private fun MailWebView(html: String) {
    val isDark = androidx.compose.foundation.isSystemInDarkTheme()
    val document = remember(html, isDark) { HtmlSanitizer.prepareForDisplay(html, isDark) }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { context ->
            WebView(context).apply {
                // No script execution: mail bodies never need it, and it removes
                // the main way hostile HTML could act.
                settings.javaScriptEnabled = false
                settings.domStorageEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
                settings.loadsImagesAutomatically = true
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                isVerticalScrollBarEnabled = true
                // Do not open links in-place; a tap should not navigate away from
                // the mail, and we never hand the URL to the browser automatically.
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: android.webkit.WebResourceRequest?,
                    ): Boolean = true
                }
            }
        },
        update = { webView ->
            webView.loadDataWithBaseURL(
                null,
                document,
                "text/html",
                "utf-8",
                null,
            )
        },
    )
}
