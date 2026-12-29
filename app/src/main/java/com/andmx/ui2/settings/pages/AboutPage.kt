package com.andmx.ui2.settings.pages

import com.andmx.ui2.theme.WorkbenchDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.andmx.BuildConfig
import com.andmx.R
import com.andmx.ui2.product.PRODUCT_REPO
import com.andmx.ui2.product.productBuildChannelLabel
import com.andmx.ui2.settings.SettingsItem
import com.andmx.ui2.settings.SettingsScaffold
import com.andmx.ui2.settings.UiLang
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.TextAction

@Composable
fun AboutPage(onBack: () -> Unit) {
    val context = LocalContext.current
    var showGuide by rememberSaveable { mutableStateOf(false) }

    SettingsScaffold(title = tr("关于"), onBack = onBack) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    painter = painterResource(R.drawable.andmx_block_m_mascot),
                    contentDescription = null,
                    modifier = Modifier.size(56.dp),
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        "AndMX",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        tr("面向 Android 的独立 Agent 项目"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }

            InfoRow(tr("版本"), "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            InfoRow(tr("渠道"), productBuildChannelLabel)
            InfoRow(tr("内置字体"), "MiSans · Xiaomi")
            InfoRow(tr("构建类型"), BuildConfig.BUILD_TYPE)
            InfoRow(tr("包名"), BuildConfig.APPLICATION_ID)
            InfoRow(tr("系统版本"), "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            InfoRow(tr("设备"), "${Build.MANUFACTURER} ${Build.MODEL}")

            Text(
                tr("应用信息"),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 20.dp, bottom = 4.dp),
            )
            Text(
                tr("我们的目标是在 Android 本地打造最强大的编程 Agent。接入你选择的模型，Agent 就能在设备上读写项目文件、运行命令、构建应用并执行测试。你可以在同一任务中查看改动和验证结果。"),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            InfoRow(tr("项目许可证"), "Apache-2.0")
            SettingsItem(
                icon = Icons.AutoMirrored.Outlined.MenuBook,
                title = tr("离线使用指南"),
                onClick = { showGuide = true },
            )
            AboutLink(context, "项目文档", "$PRODUCT_REPO#readme")
            AboutLink(context, "第三方组件和授权", "$PRODUCT_REPO/blob/main/THIRD_PARTY.md")
            AboutLink(context, "版本记录", "$PRODUCT_REPO/releases")
            AboutLink(context, "维护者与贡献者", "$PRODUCT_REPO/graphs/contributors")
            AboutLink(context, "贡献指南", "$PRODUCT_REPO/blob/main/CONTRIBUTING.md")
            AboutLink(context, "在 GitHub 反馈", "$PRODUCT_REPO/issues")
        }
    }

    if (showGuide) {
        val language = UiLang.tag
        val guide = remember(context, language) {
            context.assets.open("product/readme.$language.txt").bufferedReader().use { it.readText() }
        }
        WorkbenchDialog(
            scrollBody = false,
            onDismissRequest = { showGuide = false },
            title = { Text(tr("离线使用指南")) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(guide) } },
            confirmButton = { TextAction(onClick = { showGuide = false }) { Text(tr("完成")) } },
        )
    }
}

@Composable
internal fun DiagnosticsItem() {
    val context = LocalContext.current
    val diagnostics = diagnostics() + "\nappInitMs=" + com.andmx.exec.alpine.RuntimeRecovery.appMs
    var reviewing by rememberSaveable { mutableStateOf(false) }
    SettingsItem(
        icon = Icons.Outlined.ContentCopy,
        title = tr("预览并复制诊断信息"),
        subtitle = tr("包含版本、网络状态和 Alpine 耗时。由你选择是否粘贴到反馈中。"),
        onClick = { reviewing = true },
    )
    if (reviewing) {
        WorkbenchDialog(
            scrollBody = false,
            onDismissRequest = { reviewing = false },
            title = { Text(tr("诊断信息")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) { Text(diagnostics) }
            },
            confirmButton = {
                TextAction(onClick = {
                    copy(context, diagnostics)
                    reviewing = false
                    Toast.makeText(context, tr("已复制诊断信息"), Toast.LENGTH_SHORT).show()
                }) { Text(tr("复制诊断信息")) }
            },
            dismissButton = { TextAction(onClick = { reviewing = false }) { Text(tr("取消")) } },
        )
    }
}

@Composable
private fun AboutLink(context: Context, title: String, url: String) {
    SettingsItem(
        icon = Icons.AutoMirrored.Outlined.OpenInNew,
        title = tr(title),
        onClick = { openUrl(context, url) },
    )
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
    ) {
        Text(
            tr(label),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(min = 84.dp).padding(end = 12.dp),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private fun diagnostics(): String = buildString {
    appendLine("AndMX ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
    appendLine("network=" + com.andmx.android.DeviceNetwork.snapshots.value.status)
    com.andmx.exec.alpine.AlpineStartup.lastBoot?.let { appendLine("alpineBoot=$it") }
    com.andmx.exec.alpine.AlpineStartup.lastReuse?.let { appendLine("alpineReuse=$it") }
    appendLine("buildType=${BuildConfig.BUILD_TYPE}")
    appendLine("package=${BuildConfig.APPLICATION_ID}")
    appendLine("android=${Build.VERSION.RELEASE} api=${Build.VERSION.SDK_INT}")
}

private fun openUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }
}

private fun copy(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    cm.setPrimaryClip(android.content.ClipData.newPlainText("AndMX diagnostics", text))
}
