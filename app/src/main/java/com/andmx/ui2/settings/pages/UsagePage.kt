package com.andmx.ui2.settings.pages

import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import com.andmx.ui2.theme.pressAction
import ui.feice.mochi.shape.MochiRoundedRectangle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Token
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.andmx.ui2.settings.backAppBar
import com.andmx.ui2.settings.tr
import com.andmx.ui2.theme.AndMXType
import com.andmx.ui2.theme.Chrome
import com.andmx.ui2.theme.LocalMotion
import com.andmx.ui2.theme.SlidingChoices
import com.andmx.ui2.usage.DayBucket
import com.andmx.ui2.usage.UsageCalculator
import com.andmx.ui2.usage.UsageChartLogic
import com.andmx.ui2.usage.UsageRange
import com.andmx.ui2.usage.UsageStats
import kotlin.math.max
import kotlinx.collections.immutable.toImmutableList
import ui.feice.mochi.basic.MochiMorphIndicator
import ui.feice.mochi.chart.MochiChartDefaults
import ui.feice.mochi.chart.MochiChartPoint
import ui.feice.mochi.chart.MochiChartSeries
import ui.feice.mochi.chart.MochiLineChart
import ui.feice.mochi.chart.MochiSectorChart
import ui.feice.mochi.utils.MochiHapticProfile

/**
 * Palette order mirrors `--color-usage-chart-1..6`
 * (sky-600, teal-600, violet-600, rose-500, indigo-500, cyan-600).
 */
private val ModelPalette = listOf(
    Color(0xFF0084CC),
    Color(0xFF0D9488),
    Color(0xFF7C3AED),
    Color(0xFFF43F5E),
    Color(0xFF6366F1),
    Color(0xFF0891B2),
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun UsagePage(onBack: () -> Unit) {
    val context = LocalContext.current
    var range by remember { mutableStateOf(UsageRange.D30) }
    var refreshKey by remember { mutableIntStateOf(0) }
    val stats by produceState(
        initialValue = UsageStats(),
        key1 = range,
        key2 = refreshKey,
    ) {
        value = runCatching { UsageCalculator.compute(context, range) }
            .getOrDefault(UsageStats(loaded = true))
    }
    val loading = !stats.loaded
    val pageBg = MaterialTheme.colorScheme.surfaceContainerLow
    val cardBg = MaterialTheme.colorScheme.surface
    val cardBgAlt = MaterialTheme.colorScheme.surfaceContainer
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val subtle = MaterialTheme.colorScheme.outline
    val onSurface = MaterialTheme.colorScheme.onSurface

    Scaffold(
        containerColor = pageBg,
        contentColor = onSurface,
        topBar = { backAppBar(tr("使用统计"), onBack) },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
        ) {
            Text(
                tr("应用用量"),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            Text(
                tr("优先使用会话 rollout 中的真实 token 用量；没有记录的旧会话按消息长度估算。"),
                style = MaterialTheme.typography.bodySmall,
                color = muted,
            )
            Spacer(Modifier.height(14.dp))

            SummaryRow(
                stats = stats,
                muted = muted,
                onSurface = onSurface,
                divider = MaterialTheme.colorScheme.outlineVariant,
            )

            Spacer(Modifier.height(16.dp))

            HeatmapCard(
                stats = stats,
                cardBg = cardBg,
                muted = muted,
                subtle = subtle,
                onSurface = onSurface,
            )

            Spacer(Modifier.height(16.dp))

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("时间范围"), color = onSurface, style = MaterialTheme.typography.bodyMedium)
                SlidingChoices(
                    labels = UsageRange.entries.map { it.label },
                    selected = range.ordinal,
                    modifier = Modifier.weight(1f).padding(start = 16.dp),
                ) { range = UsageRange.entries[it] }
            }

            Spacer(Modifier.height(14.dp))

            if (loading) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 64.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    MochiMorphIndicator(Modifier.size(28.dp), size = 28.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(tr("正在统计中"), color = onSurface, style = MaterialTheme.typography.titleSmall)
                    Text(tr("正在读取本地应用会话历史，可能需要一点时间。"),
                        color = muted,
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 6.dp, start = 24.dp, end = 24.dp),
                    )
                }
                return@Column
            }

            if (stats.messages == 0 && stats.totalTokens == 0L) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(MochiRoundedRectangle(16.dp))
                        .background(cardBg)
                        .padding(vertical = 48.dp, horizontal = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(tr("还没有可展示的数据"), color = onSurface, style = MaterialTheme.typography.titleSmall)
                        Text(tr("当前区间暂无可展示的用量数据。"),
                            color = muted,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 6.dp),
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                MochiListSection(header = "Tokens") {
                    MochiListRow("供应商上报", value = "${stats.reportedTokens}")
                    MochiListRow("旧记录估算", value = "${stats.totalTokens - stats.reportedTokens}")
                    MochiListRow(
                        title = tr("输入"),
                        subtitle = "缓存读取 ${stats.cacheReads}，写入 ${stats.cacheWrites}",
                        value = "${stats.inputTokens}",
                    )
                    MochiListRow(tr("输出"), value = "${stats.outputTokens}")
                }
                Spacer(Modifier.height(14.dp))
                DailyTrendCard(
                    daily = stats.daily,
                    cardBg = cardBg,
                    muted = muted,
                    onSurface = onSurface,
                )

                Spacer(Modifier.height(14.dp))

                ToolCallCard(
                    stats = stats,
                    cardBg = cardBg,
                    muted = muted,
                    onSurface = onSurface,
                )

                Spacer(Modifier.height(16.dp))

                ModelUsageCard(
                    stats = stats,
                    cardBg = cardBg,
                    cardInner = cardBgAlt,
                    muted = muted,
                    onSurface = onSurface,
                )
            }

            RefreshRow(onRefresh = { refreshKey++ }, muted = muted, onSurface = onSurface)
        }
    }
}

@Composable
private fun RefreshRow(onRefresh: () -> Unit, muted: Color, onSurface: Color) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 18.dp),
        horizontalArrangement = Arrangement.End,
    ) {
        Row(
            Modifier
                .clip(MochiRoundedRectangle(20.dp))
                .border(1.dp, muted.copy(alpha = 0.35f), MochiRoundedRectangle(20.dp))
                .pressAction(onClick = onRefresh)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Outlined.Refresh, contentDescription = null, tint = muted, modifier = Modifier.size(16.dp))
            Text(tr("刷新"), color = onSurface, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun SummaryRow(
    stats: UsageStats,
    muted: Color,
    onSurface: Color,
    divider: Color,
) {
    val items = listOf(
        SummaryItem(
            UsageCalculator.formatCount(stats.lifetimeTotalTokens),
            tr("累计 Token 数"),
        ),
        SummaryItem(
            UsageCalculator.formatCount(stats.peakDayTokens),
            tr("峰值 Token 数"),
        ),
    )
    Row(
        Modifier
            .fillMaxWidth()
            .clip(MochiRoundedRectangle(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { i, item ->
            if (i > 0) {
                Box(
                    Modifier
                        .width(1.dp)
                        .height(28.dp)
                        .background(divider),
                )
            }
            Column(
                Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    item.value,
                    color = onSurface,
                    fontSize = AndMXType.stat.fontSize,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    item.label,
                    color = muted,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private data class SummaryItem(val value: String, val label: String)

/**
 * 52-week × 7-day activity heatmap with a month label row underneath,
 * matching the grid (`i7=52`, gap-0.5, 4px corner radius, hover scale).
 */
@Composable
private fun HeatmapCard(
    stats: UsageStats,
    cardBg: Color,
    muted: Color,
    subtle: Color,
    onSurface: Color,
) {
    var mode by remember { mutableStateOf(UsageChartLogic.HeatMode.DAILY) }
    val baseGrid = remember(stats.heatmapDayTokens) {
        UsageChartLogic.heatGrid(
            stats.heatmapDayTokens,
            maxTokens = (stats.heatmapDayTokens.values.maxOrNull() ?: 0L),
        )
    }
    val grid = remember(baseGrid, mode) { UsageChartLogic.applyHeatMode(baseGrid, mode) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(Chrome.panel)
            .background(cardBg)
            .padding(horizontal = 12.dp, vertical = 12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr("Token 活动"), color = onSurface, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.height(8.dp))
        val modes = listOf(
            tr("每日") to UsageChartLogic.HeatMode.DAILY,
            tr("每周") to UsageChartLogic.HeatMode.WEEKLY,
            tr("累计") to UsageChartLogic.HeatMode.CUMULATIVE,
        )
        SlidingChoices(modes.map { it.first }, modes.indexOfFirst { it.second == mode }) { mode = modes[it].second }
        Spacer(Modifier.height(12.dp))

        val heatBase = MaterialTheme.colorScheme.surfaceContainerHighest
        val accent = MaterialTheme.colorScheme.primary
        Column(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                grid.columns.forEach { col ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        col.levels.forEach { level ->
                            Box(
                                Modifier
                                    .size(9.dp)
                                    .clip(MochiRoundedRectangle(2.dp))
                                    .background(
                                        if (level == 0) {
                                            heatBase
                                        } else {
                                            mixHeat(accent, heatBase, UsageChartLogic.heatLevelRatios[level])
                                        },
                                    ),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                grid.monthLabels.forEach { label ->
                    Box(Modifier.width((label.span * 11).dp)) {
                        Text(
                            label.label,
                            color = subtle,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr("较少"), color = subtle, style = MaterialTheme.typography.labelSmall)
            Spacer(Modifier.width(6.dp))
            UsageChartLogic.heatLevelRatios.forEachIndexed { i, ratio ->
                Box(
                    Modifier
                        .size(9.dp)
                        .clip(MochiRoundedRectangle(2.dp))
                        .background(if (i == 0) heatBase else mixHeat(accent, heatBase, ratio)),
                )
                Spacer(Modifier.width(3.dp))
            }
            Spacer(Modifier.width(2.dp))
            Text(tr("较多"), color = subtle, style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** Mix accent into base at `ratio` in linear RGB — mirrors color-mix(in oklab, sky, surface). */
private fun mixHeat(accent: Color, base: Color, ratio: Float): Color {
    val r = base.red + (accent.red - base.red) * ratio
    val g = base.green + (accent.green - base.green) * ratio
    val b = base.blue + (accent.blue - base.blue) * ratio
    return Color(r, g, b, 1f)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun DailyTrendCard(
    daily: List<DayBucket>,
    cardBg: Color,
    muted: Color,
    onSurface: Color,
) {
    val topModels = remember(daily) {
        val totals = HashMap<String, Long>()
        daily.forEach { day ->
            day.byModel.forEach { (m, t) -> totals[m] = (totals[m] ?: 0L) + t }
        }
        totals.entries.sortedByDescending { it.value }.take(UsageChartLogic.CHART_SERIES)
            .map { it.key }
    }
    val series = remember(daily, topModels) {
        topModels.mapIndexed { index, model ->
            MochiChartSeries(
                name = model,
                points = daily.map { day ->
                    MochiChartPoint(UsageCalculator.formatDayLabel(day.dayStart), (day.byModel[model] ?: 0L).toFloat())
                }.toImmutableList(),
                color = ModelPalette[index % ModelPalette.size],
            )
        }.toImmutableList()
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(Chrome.panel)
            .background(cardBg)
            .padding(14.dp),
    ) {
        Text(tr("每日 Token 趋势图"), color = onSurface, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(10.dp))

        if (series.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                series.forEach { (model, _, color) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(color),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(model, color = muted, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        if (series.isNotEmpty()) {
            MochiLineChart(
                series = series,
                modifier = Modifier.fillMaxWidth().height(210.dp),
                showPoints = daily.size <= 7,
                includeZero = true,
                valueFormatter = { UsageCalculator.formatCount(it.toLong()) },
                behavior = MochiChartDefaults.behavior(
                    animate = LocalMotion.current.baseMs > 0,
                    hapticProfile = MochiHapticProfile.Rich,
                ),
            )
        } else {
            Text(tr("当前区间暂无可展示的用量数据。"), color = muted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun ToolCallCard(
    stats: UsageStats,
    cardBg: Color,
    muted: Color,
    onSurface: Color,
) {
    val total = stats.toolCalls.sumOf { it.count }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(Chrome.panel)
            .background(cardBg)
            .padding(14.dp),
    ) {
        Text(tr("工具调用"), color = onSurface, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(8.dp))
        Text(
            if (total == 0) tr("这段时间没有工具调用") else "合计 $total 次",
            color = muted,
            style = MaterialTheme.typography.bodySmall,
        )
        stats.toolCalls.forEach { item ->
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(item.name, color = onSurface, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                Text("${item.count}", color = muted, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun ModelUsageCard(
    stats: UsageStats,
    cardBg: Color,
    cardInner: Color,
    muted: Color,
    onSurface: Color,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(Chrome.panel)
            .background(cardBg)
            .padding(14.dp),
    ) {
        Text(tr("模型用量"), color = onSurface, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(14.dp))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(MochiRoundedRectangle(12.dp))
                .background(cardInner)
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(132.dp)
                    .padding(4.dp),
                contentAlignment = Alignment.Center,
            ) {
                val points = remember(stats.models) {
                    stats.models.mapIndexed { index, model ->
                        MochiChartPoint(model.model, model.tokens.toFloat(), ModelPalette[index % ModelPalette.size])
                    }.toImmutableList()
                }
                MochiSectorChart(
                    points = points,
                    modifier = Modifier.fillMaxSize(),
                    innerRadiusRatio = .7f,
                    valueFormatter = { UsageCalculator.formatCount(it.toLong()) },
                    behavior = MochiChartDefaults.behavior(
                        keepSelection = true,
                        animate = LocalMotion.current.baseMs > 0,
                        hapticProfile = MochiHapticProfile.Rich,
                    ),
                ) { index ->
                    val selected = index?.let { stats.models.getOrNull(it) }
                    Column(Modifier.widthIn(max = 76.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            UsageCalculator.formatCount(selected?.tokens ?: stats.totalTokens),
                            color = onSurface,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                        )
                        Text(selected?.model ?: tr("Token"), color = muted, style = MaterialTheme.typography.labelSmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                stats.models.forEachIndexed { i, m ->
                    val color = ModelPalette[i % ModelPalette.size]
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(color),
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                m.model,
                                color = onSurface,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${UsageCalculator.formatCount(m.tokens)} ${tr("Token")}",
                                color = muted,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        Text(
                            UsageCalculator.formatShare(m.share),
                            color = muted,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    if (i < stats.models.lastIndex) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp)
                                .height(1.dp)
                                .background(muted.copy(alpha = 0.12f)),
                        )
                    }
                }
            }
        }
    }
}
