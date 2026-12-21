package com.andmx.ui2.usage

import com.andmx.data.AndmxDatabase
import com.andmx.data.MessageEntity
import com.andmx.data.rollout.RolloutUsageReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.roundToInt
import com.andmx.ui2.settings.tr
data class DayBucket(
    val dayStart: Long,
    val tokens: Long,
    val turns: Int,
    val byModel: Map<String, Long> = emptyMap(),
)

data class ModelUsage(
    val model: String,
    val tokens: Long,
    val share: Float,
)

data class ToolCallUsage(
    val name: String,
    val count: Int,
)

data class UsageStats(
    val totalTokens: Long = 0L,
    val cacheWrites: Long = 0L,
    val cacheReads: Long = 0L,
    val outputTokens: Long = 0L,
    val inputTokens: Long = 0L,
    val reportedTokens: Long = 0L,
    val sessions: Int = 0,
    val messages: Int = 0,
    val activeDays: Int = 0,
    val favoriteModel: String = "",
    val favoriteShare: Float = 0f,
    val currentStreak: Int = 0,
    val longestStreak: Int = 0,
    val peakHour: Int = -1,
    val peakHourTokens: Long = 0L,
    val daily: List<DayBucket> = emptyList(),
    val models: List<ModelUsage> = emptyList(),
    val rangeDays: Int = 30,
    val loaded: Boolean = false,
    /** Lifetime totals, computed over all history regardless of range. */
    val lifetimeTotalTokens: Long = 0L,
    val peakDayTokens: Long = 0L,
    val longestSessionMs: Long = 0L,
    /** UTC yyyy-MM-dd → tokens over all history, feeding the 52-week heatmap. */
    val heatmapDayTokens: Map<String, Long> = emptyMap(),
    val toolCalls: List<ToolCallUsage> = emptyList(),
)

enum class UsageRange(val label: String, val days: Int) {
    D7(tr("最近 7 天"), 7),
    D30(tr("最近 30 天"), 30),
}

object UsageCalculator {
    private fun estimateTokens(text: String): Long {
        val body = text.trim()
        if (body.isEmpty()) return 0L
        return (body.length / 3L).coerceAtLeast(1L)
    }

    private fun isUsageMessage(msg: MessageEntity): Boolean {
        if (msg.role != "user" && msg.role != "assistant") return false
        if (msg.content.isBlank()) return false
        if (msg.role == "assistant" && msg.toolName != null) return false
        return true
    }

    fun dayStart(ts: Long): Long {
        val c = Calendar.getInstance().apply {
            timeInMillis = ts
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return c.timeInMillis
    }

    private fun hourOf(ts: Long): Int =
        Calendar.getInstance().apply { timeInMillis = ts }.get(Calendar.HOUR_OF_DAY)

    suspend fun compute(context: android.content.Context, range: UsageRange): UsageStats =
        withContext(Dispatchers.IO) {
            val dao = AndmxDatabase.get(context).dao()
            val conversations = runCatching {
                dao.conversationsByArchived(false) + dao.conversationsByArchived(true)
            }.getOrDefault(emptyList())
            val now = System.currentTimeMillis()
            val cutoff = dayStart(now) - (range.days - 1L) * 86_400_000L
            val dayKeys = (0 until range.days).map { cutoff + it * 86_400_000L }

            val perDayTokens = LinkedHashMap<Long, Long>().also { m -> dayKeys.forEach { m[it] = 0L } }
            val perDayTurns = LinkedHashMap<Long, Int>().also { m -> dayKeys.forEach { m[it] = 0 } }
            val perDayModel = LinkedHashMap<Long, HashMap<String, Long>>().also { m ->
                dayKeys.forEach { m[it] = HashMap() }
            }
            val perHour = LongArray(24)
            val perModel = HashMap<String, Long>()
            val toolCounts = HashMap<String, Int>()
            val lifetimeDayTokens = HashMap<String, Long>()
            var lifetimeTotalTokens = 0L
            var totalTokens = 0L
            var cacheWrites = 0L
            var cacheReads = 0L
            var outputTokens = 0L
            var inputTokens = 0L
            var reportedTokens = 0L
            var messageCount = 0
            var sessionCount = 0
            var longestSessionMs = 0L

            fun addLifetime(atMs: Long, tokens: Long) {
                lifetimeTotalTokens += tokens
                val key = UsageChartLogic.utcDayKey(atMs)
                lifetimeDayTokens[key] = (lifetimeDayTokens[key] ?: 0L) + tokens
            }

            fun addInRange(atMs: Long, tokens: Long, model: String, turn: Boolean) {
                if (atMs < cutoff) return
                totalTokens += tokens
                val d = dayStart(atMs)
                if (d in perDayTokens) {
                    perDayTokens[d] = (perDayTokens[d] ?: 0L) + tokens
                    if (turn) perDayTurns[d] = (perDayTurns[d] ?: 0) + 1
                    if (model.isNotBlank()) {
                        val mm = perDayModel.getOrPut(d) { HashMap() }
                        mm[model] = (mm[model] ?: 0L) + tokens
                    }
                }
                perHour[hourOf(atMs)] += tokens
                if (model.isNotBlank()) {
                    perModel[model] = (perModel[model] ?: 0L) + tokens
                }
            }

            conversations.forEach { conv ->
                val raw = runCatching { dao.messagesFor(conv.id) }.getOrDefault(emptyList())
                raw.filter { it.role == "tool" && it.createdAt >= cutoff }.forEach { msg ->
                    val name = msg.toolName?.takeIf { it.isNotBlank() } ?: "tool"
                    toolCounts[name] = (toolCounts[name] ?: 0) + 1
                }
                val msgs = raw.filter { isUsageMessage(it) }
                if (msgs.isEmpty()) return@forEach
                val hasUser = msgs.any { it.role == "user" }
                if (!hasUser) return@forEach
                val model = conv.model.trim()
                val inRange = msgs.filter { it.createdAt >= cutoff }
                messageCount += inRange.size
                if (inRange.any { it.content.isNotBlank() }) sessionCount++
                longestSessionMs = maxOf(
                    longestSessionMs,
                    (msgs.maxOf { it.createdAt } - msgs.minOf { it.createdAt }).coerceAtLeast(0L),
                )

                val real = runCatching {
                    RolloutUsageReader.read(java.io.File(conv.rolloutPath))
                }.getOrDefault(emptyList())
                if (real.isNotEmpty()) {
                    real.forEach { event ->
                        if (event.atMs >= cutoff) {
                            reportedTokens += event.tokens
                            inputTokens += event.usage.inputTokens
                            outputTokens += event.usage.outputTokens
                            cacheReads += event.usage.cachedInputTokens
                            cacheWrites += event.usage.cacheWriteTokens
                        }
                        addLifetime(event.atMs, event.tokens)
                        addInRange(event.atMs, event.tokens, event.model, turn = true)
                    }
                } else {
                    msgs.forEach { msg ->
                        val tok = estimateTokens(msg.content)
                        if (tok > 0L) addLifetime(msg.createdAt, tok)
                    }
                    inRange.forEach { msg ->
                        val tok = estimateTokens(msg.content)
                        if (tok > 0L) addInRange(msg.createdAt, tok, model, turn = true)
                    }
                }
            }

            val toolCalls = toolCounts.entries
                .sortedByDescending { it.value }
                .take(8)
                .map { ToolCallUsage(it.key, it.value) }
            if (messageCount == 0 && totalTokens == 0L) {
                return@withContext UsageStats(
                    loaded = true,
                    rangeDays = range.days,
                    lifetimeTotalTokens = lifetimeTotalTokens,
                    peakDayTokens = lifetimeDayTokens.values.maxOrNull() ?: 0L,
                    longestSessionMs = longestSessionMs,
                    heatmapDayTokens = lifetimeDayTokens,
                    toolCalls = toolCalls,
                )
            }

            val daily = dayKeys.map { d ->
                DayBucket(
                    dayStart = d,
                    tokens = perDayTokens[d] ?: 0L,
                    turns = perDayTurns[d] ?: 0,
                    byModel = (perDayModel[d] ?: emptyMap()).toMap(),
                )
            }

            val sortedModels = perModel.entries.sortedByDescending { it.value }
            val top = sortedModels.take(5)
            val other = sortedModels.drop(5).sumOf { it.value }
            val models = buildList {
                top.forEach {
                    add(
                        ModelUsage(
                            model = it.key,
                            tokens = it.value,
                            share = if (totalTokens > 0) it.value.toFloat() / totalTokens else 0f,
                        ),
                    )
                }
                if (other > 0L) {
                    add(
                        ModelUsage(
                            model = tr("其他模型"),
                            tokens = other,
                            share = if (totalTokens > 0) other.toFloat() / totalTokens else 0f,
                        ),
                    )
                }
            }

            val peakHour = perHour.indices.maxByOrNull { perHour[it] } ?: -1
            val activeDates = daily.filter { it.tokens > 0L || it.turns > 0 }.map { it.dayStart }
            val (cur, longest) = streaks(activeDates)

            UsageStats(
                totalTokens = totalTokens,
                cacheWrites = cacheWrites,
                cacheReads = cacheReads,
                outputTokens = outputTokens,
                inputTokens = inputTokens,
                reportedTokens = reportedTokens,
                sessions = sessionCount,
                messages = messageCount,
                activeDays = activeDates.size,
                favoriteModel = models.firstOrNull { it.model.isNotBlank() && it.model != "其他模型" }?.model.orEmpty(),
                favoriteShare = models.firstOrNull { it.model.isNotBlank() && it.model != "其他模型" }?.share ?: 0f,
                currentStreak = cur,
                longestStreak = longest,
                peakHour = peakHour,
                peakHourTokens = if (peakHour >= 0) perHour[peakHour] else 0L,
                daily = daily,
                models = models,
                rangeDays = range.days,
                loaded = true,
                lifetimeTotalTokens = lifetimeTotalTokens,
                peakDayTokens = lifetimeDayTokens.values.maxOrNull() ?: 0L,
                longestSessionMs = longestSessionMs,
                heatmapDayTokens = lifetimeDayTokens,
                toolCalls = toolCalls,
            )
        }

    private fun streaks(days: List<Long>): Pair<Int, Int> {
        if (days.isEmpty()) return 0 to 0
        val sorted = days.distinct().sorted()
        val oneDay = 86_400_000L
        var longest = 1
        var run = 1
        for (i in 1 until sorted.size) {
            if (sorted[i] - sorted[i - 1] == oneDay) run++ else run = 1
            if (run > longest) longest = run
        }
        val today = dayStart(System.currentTimeMillis())
        var current = 0
        if (sorted.last() == today || sorted.last() == today - oneDay) {
            current = 1
            for (i in sorted.size - 1 downTo 1) {
                if (sorted[i] - sorted[i - 1] == oneDay) current++ else break
            }
        }
        return current to longest
    }

    fun formatCount(n: Long, zh: Boolean = com.andmx.ui2.settings.UiLang.tag != "en"): String {
        if (n < 0) return "0"
        if (!zh) {
            if (n >= 1_000_000_000L) {
                val v = n / 1_000_000_000.0
                return if (abs(v - v.roundToInt()) < 0.05) "${v.roundToInt()}B" else trimDecimal(v) + "B"
            }
            if (n >= 1_000_000L) {
                val v = n / 1_000_000.0
                return if (abs(v - v.roundToInt()) < 0.05) "${v.roundToInt()}M" else trimDecimal(v) + "M"
            }
            if (n >= 1_000L) {
                val v = n / 1_000.0
                return if (abs(v - v.roundToInt()) < 0.05 && v < 100) "${v.roundToInt()}K" else trimDecimal(v) + "K"
            }
            return n.toString()
        }
        if (n >= 100_000_000L) {
            val v = n / 100_000_000.0
            return if (abs(v - v.roundToInt()) < 0.05) "${v.roundToInt()}亿" else trimDecimal(v) + tr("亿")
        }
        if (n >= 10_000L) {
            val v = n / 10_000.0
            return if (abs(v - v.roundToInt()) < 0.05 && v < 100) "${v.roundToInt()}万" else trimDecimal(v) + tr("万")
        }
        return n.toString()
    }

    fun formatShare(share: Float): String {
        val pct = share * 100f
        return when {
            pct >= 10f -> "${pct.roundToInt()}%"
            pct >= 1f -> "%.1f%%".format(pct)
            pct > 0f -> "%.1f%%".format(pct)
            else -> "0%"
        }
    }

    /** `M月d日` / `MMM d` axis label for a local day-start timestamp. */
    fun formatDayLabel(
        dayStartMs: Long,
        zh: Boolean = com.andmx.ui2.settings.UiLang.tag != "en",
    ): String {
        val c = Calendar.getInstance().apply { timeInMillis = dayStartMs }
        return if (zh) {
            "${c.get(Calendar.MONTH) + 1}月${c.get(Calendar.DAY_OF_MONTH)}日"
        } else {
            java.text.SimpleDateFormat("MMM d", java.util.Locale.US).format(c.time)
        }
    }

    private fun trimDecimal(v: Double): String {
        val s = "%.1f".format(v)
        return if (s.endsWith(".0")) s.dropLast(2) else s
    }
}
