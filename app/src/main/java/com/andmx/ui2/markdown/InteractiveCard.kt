package com.andmx.ui2.markdown

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.andmx.ui2.chat.ChatComposerBus
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.TextAction
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import ui.feice.mochi.basic.MochiRadioButton
import ui.feice.mochi.basic.MochiWavyProgressBar
import ui.feice.mochi.m3.M3Checkbox
import ui.feice.mochi.m3.M3OutlinedTextField
import ui.feice.mochi.m3.M3Switch
import ui.feice.mochi.utils.MochiHapticProfile

@Serializable
internal data class InteractiveCardSpec(
    val title: String,
    val fields: List<InteractiveField> = emptyList(),
    val kind: String = "form",
    val items: List<String> = emptyList(),
    val columns: List<String> = emptyList(),
    val rows: List<List<String>> = emptyList(),
    val values: List<Double> = emptyList(),
) {
    companion object {
        private val fieldId = Regex("[A-Za-z][A-Za-z0-9_-]{0,39}")

        fun parse(raw: String): InteractiveCardSpec? {
            if (raw.length > 8192) return null
            return runCatching { Json.decodeFromString<InteractiveCardSpec>(raw) }.getOrNull()?.takeIf { card ->
                if (card.title.isBlank() || card.title.length > 120) return@takeIf false
                val labels = card.items.size in 1..16 && card.items.distinct().size == card.items.size &&
                    card.items.all { it.isNotBlank() && it.length <= 120 }
                if (card.kind != "form") return@takeIf card.fields.isEmpty() && when (card.kind) {
                    "checklist" -> labels && card.values.isEmpty() && card.columns.isEmpty() && card.rows.isEmpty()
                    "chart" -> labels && card.rows.isEmpty() && card.columns.isEmpty() &&
                        card.values.size == card.items.size && card.values.all { it.isFinite() && it in 0.0..1.0e12 }
                    "table" -> card.items.isEmpty() && card.values.isEmpty() && card.columns.size in 1..6 &&
                        card.columns.all { it.isNotBlank() && it.length <= 40 } && card.rows.size in 1..24 &&
                        card.rows.all { row -> row.size == card.columns.size && row.all { it.length <= 160 } }
                    else -> false
                }
                card.items.isEmpty() && card.values.isEmpty() && card.columns.isEmpty() && card.rows.isEmpty() &&
                    card.fields.size in 1..8 &&
                    card.fields.map { it.id }.distinct().size == card.fields.size &&
                    card.fields.all { field ->
                        fieldId.matches(field.id) && field.label.isNotBlank() && field.label.length <= 100 &&
                            when (field.type) {
                                "text", "toggle" -> field.options.isEmpty()
                                "choice" -> field.options.size in 2..8 &&
                                    field.options.distinct().size == field.options.size &&
                                    field.options.all { it.isNotBlank() && it.length <= 80 }
                                else -> false
                            }
                    }
            }
        }
    }
}

@Serializable
internal data class InteractiveField(
    val id: String,
    val label: String,
    val type: String,
    val options: List<String> = emptyList(),
)

@Composable
internal fun InteractiveCard(spec: InteractiveCardSpec) {
    var serialized by rememberSaveable(spec) { mutableStateOf("{}") }
    val values = Json.decodeFromString<Map<String, String>>(serialized)
    fun set(id: String, value: String) {
        serialized = Json.encodeToString(values + (id to value))
    }
    DisableSelection {
        OutlinedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(spec.title, style = MaterialTheme.typography.titleSmall)
                when (spec.kind) {
                    "checklist" -> {
                        Text("已完成 ${values.count { it.value == "true" }} / ${spec.items.size}")
                        spec.items.forEachIndexed { index, label ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                M3Checkbox(values[index.toString()] == "true", { set(index.toString(), it.toString()) })
                                Text(label)
                            }
                        }
                    }
                    "table" -> Column(Modifier.horizontalScroll(rememberScrollState())) {
                        (listOf(spec.columns) + spec.rows).forEachIndexed { index, cells ->
                            Row {
                                cells.forEach { cell ->
                                    Text(cell, Modifier.width(132.dp).padding(6.dp),
                                        style = if (index == 0) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodySmall)
                                }
                            }
                            androidx.compose.material3.HorizontalDivider()
                        }
                    }
                    "chart" -> {
                        val maximum = spec.values.max().takeIf { it > 0 } ?: 1.0
                        spec.items.forEachIndexed { index, label ->
                            val amount = spec.values[index]
                            Row(
                                Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                Text(amount.toString(), style = MaterialTheme.typography.labelMedium)
                            }
                            MochiWavyProgressBar(
                                progress = (amount / maximum).toFloat(),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
                spec.fields.forEach { field ->
                    val value = values[field.id].orEmpty()
                    when (field.type) {
                        "text" -> M3OutlinedTextField(
                            value = value,
                            onValueChange = { set(field.id, it.take(300)) },
                            label = { Text(field.label) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        "toggle" -> Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(field.label, Modifier.weight(1f))
                            M3Switch(
                                checked = value == "true",
                                onCheckedChange = { set(field.id, it.toString()) },
                                hapticProfile = MochiHapticProfile.Rich,
                            )
                        }
                        "choice" -> Column {
                            Text(field.label)
                            field.options.forEach { option ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    MochiRadioButton(selected = value == option, onClick = { set(field.id, option) })
                                    Text(option)
                                }
                            }
                        }
                    }
                }
                if (spec.kind == "form") TextAction(onClick = {
                    val submitted = spec.fields.associate { field ->
                        field.id to (values[field.id] ?: if (field.type == "toggle") "false" else "")
                    }
                    ChatComposerBus.insert("[Interactive card: ${spec.title}]\n${Json.encodeToString(submitted)}")
                }) { Text(tr("将选项加入对话")) }
                if (spec.kind == "checklist") TextAction(onClick = {
                    val chosen = spec.items.filterIndexed { i, _ -> values[i.toString()] == "true" }
                    ChatComposerBus.insert("${spec.title} · 已完成\n" + Json.encodeToString(chosen))
                }) { Text("将勾选结果加入草稿") }
            }
        }
    }
}
