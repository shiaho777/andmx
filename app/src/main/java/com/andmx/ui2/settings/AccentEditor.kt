package com.andmx.ui2.settings

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.Button
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.andmx.ui2.theme.*
import com.andmx.settings.BackgroundTint
import kotlin.math.roundToInt

private val hsvSaver = listSaver<AccentHsv, Float>(
    save = { listOf(it.hue, it.saturation, it.brightness) },
    restore = { AccentHsv(it[0], it[1], it[2]) },
)

@Composable
internal fun AccentEditor(
    initial: Color,
    backgroundTint: BackgroundTint,
    dismiss: () -> Unit,
    apply: (Color) -> Unit,
) {
    var hsv by rememberSaveable(stateSaver = hsvSaver) { mutableStateOf(AccentHsv.from(initial)) }
    var draft by rememberSaveable { mutableStateOf(initial.accentHex()) }
    val parsed = parseAccentHex(draft)
    val preview = LocalAccentPreview.current
    val seed = parsed ?: hsv.color
    val palette = remember(seed) { AccentPalette.from(seed) }
    LaunchedEffect(seed) { preview(seed) }
    DisposableEffect(preview) { onDispose { preview(null) } }
    fun select(value: AccentHsv) {
        hsv = value
        draft = value.color.accentHex()
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(tr("自定义主题色")) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth().padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (mode in listOf("light", "dark")) {
                        ThemeMiniature(mode, palette, backgroundTint, Modifier.weight(1f).aspectRatio(1.7f))
                    }
                }
                AccentSlider(tr("色相"), hsv.hue / 360f, "${hsv.hue.roundToInt()}°") {
                    select(hsv.copy(hue = it * 360f))
                }
                AccentSlider(tr("饱和度"), hsv.saturation, "${(hsv.saturation * 100).roundToInt()}%") {
                    select(hsv.copy(saturation = it))
                }
                AccentSlider(tr("亮度"), hsv.brightness, "${(hsv.brightness * 100).roundToInt()}%") {
                    select(hsv.copy(brightness = it))
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(44.dp).background(seed, MaterialTheme.shapes.small)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small),
                    )
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { input ->
                            draft = input.trim().removePrefix("#").take(12).uppercase()
                            parseAccentHex(draft)?.let { hsv = AccentHsv.from(it, hsv.hue) }
                        },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                        label = { Text(tr("基准色号")) },
                        prefix = { Text("#") },
                        isError = parsed == null,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { parsed?.let(apply) }),
                    )
                }
                if (parsed == null) {
                    Text(tr("请输入 6 位十六进制色号"), color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                }
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { select(AccentHsv.from(initial)) }) { Text(tr("还原")) }
                TextButton(onClick = dismiss) { Text(tr("取消")) }
            }
        },
        confirmButton = {
            Button({ parsed?.let(apply) }, enabled = parsed != null) { Text(tr("应用")) }
        },
    )
}

@Composable
private fun AccentSlider(label: String, value: Float, reading: String, onChange: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(72.dp), style = MaterialTheme.typography.labelLarge)
        Slider(value, onChange, Modifier.weight(1f).height(48.dp)
            .semantics { contentDescription = label; stateDescription = reading })
        Text(reading, Modifier.width(52.dp), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.End)
    }
}
