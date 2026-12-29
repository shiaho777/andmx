package com.andmx.ui2.settings

import com.andmx.ui2.theme.WorkbenchDialog
import ui.feice.mochi.effect.content.MochiCounterText
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.TextFields
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.andmx.settings.ProviderSettings
import com.andmx.ui2.theme.AppFonts
import com.andmx.ui2.theme.LocalReadingFont
import com.andmx.ui2.theme.rememberFont
import com.andmx.ui2.theme.ActionIcon
import com.andmx.ui2.theme.TextAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import ui.feice.mochi.m3.M3Slider
import ui.feice.mochi.utils.MochiHapticProfile

@Composable
internal fun FontSettings(prefs: ProviderSettings, save: SaveAppearance) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = MaterialTheme.colorScheme
    var busy by remember { mutableStateOf(false) }
    var failure by rememberSaveable { mutableStateOf(false) }
    var picker by rememberSaveable { mutableStateOf<String?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    val imports by produceState<List<String>>(emptyList(), revision) {
        value = withContext(Dispatchers.IO) { AppFonts.list(context) }
    }
    val builtIn = listOf("", "system")
    fun label(id: String): String = when (id) {
        "" -> "MiSans"
        "system" -> tr("系统默认")
        "inherit" -> tr("跟随界面")
        in imports -> AppFonts.name(id)
        else -> tr("MiSans（原字体不可用）")
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            failure = false
            try {
                val id = withContext(Dispatchers.IO) { AppFonts.importFont(context, uri) }
                revision++
                save { it.copy(uiFont = id) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failure = true
            } finally {
                busy = false
            }
        }
    }
    AppearanceCard("界面字体", Icons.Outlined.TextFields, action = {
        TextAction(enabled = !busy, onClick = { launcher.launch(arrayOf("*/*")) }) {
            Text(tr(if (busy) "导入中…" else "导入字体"))
        }
    }) {
        if (failure) Text(tr("无法导入，请选择不超过 32 MB 的 TTF、OTF 或 TTC 字体文件。"),
            Modifier.padding(6.dp), color = c.error, style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Aa", fontSize = 36.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold, color = c.primary)
            Column(Modifier.weight(1f)) {
                Text(label(prefs.uiFont), style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(tr("项目、任务与数字 0123456789"), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            }
        }
        val choices = if (imports.isEmpty()) builtIn else builtIn + "more"
        AppearanceTabs(choices.map { if (it == "more") "更多字体" else label(it) },
            if (prefs.uiFont in imports) 2 else builtIn.indexOf(prefs.uiFont)) { index ->
            if (index == 2) picker = "ui" else save { it.copy(uiFont = choices[index]) }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
            var size by remember { mutableStateOf<Float?>(null) }
            val value = size ?: prefs.uiFontSizePx.toFloat()
            val title = tr("界面字号")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                MochiCounterText(value.roundToInt().toLong(), color = c.primary, style = MaterialTheme.typography.labelLarge)
            }
            M3Slider(
                value,
                { size = it },
                Modifier.fillMaxWidth().semantics { contentDescription = title },
                valueRange = 12f..20f,
                steps = 7,
                onValueChangeFinished = {
                    val selected = size?.roundToInt()
                    if (selected != null) save { it.copy(uiFontSizePx = selected) }
                    size = null
                },
                hapticProfile = MochiHapticProfile.Rich,
            )
            HorizontalDivider(color = c.outlineVariant.copy(alpha = .5f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("阅读字体"), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                TextAction(onClick = { picker = "reading" }, modifier = Modifier.fillMaxWidth(.58f)) {
                    Text(label(prefs.readingFont), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Text(tr("对话正文和 Markdown 预览 0123456789"), fontFamily = LocalReadingFont.current,
                style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(bottom = 8.dp))
        }
    }
    if (picker != null) {
        val reading = picker == "reading"
        val selected = if (reading) prefs.readingFont else prefs.uiFont
        var removing by rememberSaveable { mutableStateOf<String?>(null) }
        WorkbenchDialog(
            scrollBody = false,
            onDismissRequest = { picker = null },
            title = { Text(tr(if (reading) "阅读字体" else "界面字体")) },
            text = {
                LazyColumn(Modifier.fillMaxWidth().selectableGroup()) {
                    items((if (reading) listOf("inherit") else emptyList()) + builtIn + imports, key = { it }) { id ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(1f).selectable(selected == id, role = Role.RadioButton) {
                                save { if (reading) it.copy(readingFont = id) else it.copy(uiFont = id) }
                                picker = null
                            }.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(label(id), Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    fontFamily = rememberFont(if (id == "inherit") prefs.uiFont else id))
                                if (id == selected) Icon(Icons.Outlined.Check, null, tint = c.primary)
                            }
                            if (id in imports) ActionIcon(onClick = { removing = id }) {
                                Icon(Icons.Outlined.Delete, tr("删除字体") + " " + label(id))
                            }
                        }
                    }
                }
            },
            confirmButton = { TextAction(onClick = { picker = null }) { Text(tr("关闭")) } },
        )
        removing?.let { id ->
            WorkbenchDialog(
                onDismissRequest = { removing = null },
                title = { Text(tr("删除字体")) },
                text = { Text(label(id) + "\n" + tr("仅删除应用内的副本。正在使用此字体的选项将恢复默认。")) },
                dismissButton = { TextAction(onClick = { removing = null }) { Text(tr("取消")) } },
                confirmButton = {
                    TextAction(onClick = {
                        removing = null
                        scope.launch {
                            val deleted = withContext(Dispatchers.IO) { AppFonts.delete(context, id) }
                            if (deleted) {
                                save {
                                    it.copy(
                                        uiFont = if (it.uiFont == id) "" else it.uiFont,
                                        readingFont = if (it.readingFont == id) "inherit" else it.readingFont,
                                    )
                                }
                                revision++
                            } else {
                                android.widget.Toast.makeText(context, tr("无法删除字体"), android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    }) { Text(tr("删除"), color = c.error) }
                },
            )
        }
    }
}
