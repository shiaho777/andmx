package com.andmx.exec.alpine

import android.content.Context
import android.os.SystemClock
import com.andmx.agent.plugins.PluginSystem
import com.andmx.exec.files.GuestFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal enum class BootIssue(val advice: String, val retryable: Boolean = false) {
    SPACE("存储空间不足。请释放空间后重试。"),
    DISK("磁盘大小或格式异常。已保留原文件，请先备份并核对版本。"),
    BUSY("磁盘正被使用。请先停止正在运行的命令和后台任务。"),
    EXTERNAL("上次引导被外部中止，请检查内存和系统后台限制。"),
    UNSUPPORTED("当前设备或安装包不支持 ARM64 Alpine。"),
    IMAGE("引导文件校验失败。请重新安装完整软件包，保留应用数据。"),
    TIMEOUT("引导超时。可用安全模式重新测试。", true),
    EARLY("虚拟机就绪前退出。请检查最近变动的插件。", true),
    START("虚拟机启动失败。请查看启动阶段并尝试离线自检。", true);

    companion object {
        fun classify(message: String): BootIssue {
            val line = message.lineSequence().firstOrNull().orEmpty().lowercase()
            return when {
                "enospc" in line || "no space" in line -> SPACE
                "disk version" in line || "system version" in line || "disk size" in line || "disk format" in line || "disk missing" in line -> DISK
                "active alpine" in line -> BUSY
                "exit 137" in line || "exit 143" in line || "interrupted" in line -> EXTERNAL
                "arm64" in line -> UNSUPPORTED
                "boot version" in line || "boot checksum" in line -> IMAGE
                "timed out" in line -> TIMEOUT
                "before ready" in line -> EARLY
                else -> START
            }
        }
    }
}

@Serializable
internal data class PluginSwitch(val id: String, val name: String, val version: String, val enabled: Boolean)

internal object RuntimeRecovery {
    private const val LIMIT = 2
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("alpine_recovery", Context.MODE_PRIVATE)
    @Volatile var appMs = 0L
        private set

    fun initialized(ctx: Context, started: Long) {
        val p = prefs(ctx)
        if (p.getBoolean("starting", false)) failed(ctx, BootIssue.EXTERNAL)
        appMs = SystemClock.elapsedRealtime() - started
    }

    fun safe(ctx: Context) = prefs(ctx).getBoolean("safe", false)
    fun failures(ctx: Context) = prefs(ctx).getInt("failures", 0)
    fun issue(ctx: Context) = prefs(ctx).getString("issue", null)?.let { BootIssue.valueOf(it) }
    fun revision(ctx: Context) = prefs(ctx).getLong("change", 0)
    fun isolated(ctx: Context) = prefs(ctx).getStringSet("isolated", emptySet()).orEmpty()
    fun blocked(ctx: Context, id: String) = safe(ctx) || id in isolated(ctx)

    fun configure(ctx: Context, safe: Boolean, isolated: Set<String>) {
        val editor = prefs(ctx).edit().putBoolean("safe", safe).putStringSet("isolated", isolated)
            .putLong("change", revision(ctx) + 1)
        if (!safe) editor.putInt("failures", 0)
        editor.apply()
    }

    fun begin(ctx: Context) {
        prefs(ctx).edit().putBoolean("starting", true).commit()
    }

    fun failed(ctx: Context, issue: BootIssue) {
        val n = if (issue.retryable) failures(ctx) + 1 else 0
        val edit = prefs(ctx).edit().putBoolean("starting", false).putString("issue", issue.name).putInt("failures", n)
        if (n >= LIMIT) edit.putBoolean("safe", true).putLong("change", revision(ctx) + 1)
        edit.commit()
    }

    suspend fun plugins(ctx: Context): List<PluginSwitch> =
        PluginSystem(ctx, GuestFs(ctx)).discover(includeIsolated = true).plugins
            .filter { it.source != PluginSystem.PluginSource.BUILTIN }
            .map { PluginSwitch(it.dir.substringAfterLast('/'), it.manifest.name, it.manifest.version, it.enabled) }

    fun snapshot(ctx: Context): List<PluginSwitch>? = prefs(ctx).getString("good", null)?.let {
        runCatching { Json.decodeFromString<List<PluginSwitch>>(it) }.getOrNull()
    }

    fun success(ctx: Context) {
        val p = prefs(ctx)
        val edit = p.edit().putBoolean("starting", false).remove("issue").putInt("failures", 0)
        if (!safe(ctx)) {
            val excluded = isolated(ctx)
            runCatching { runBlocking(Dispatchers.IO) { plugins(ctx) } }.getOrNull()?.let { all ->
                edit.putString("good", Json.encodeToString(all.map { it.copy(enabled = it.enabled && it.id !in excluded) }))
            }
        }
        edit.apply()
    }

    suspend fun restore(ctx: Context) {
        val previous = requireNotNull(snapshot(ctx)).associateBy { it.id }
        val current = plugins(ctx)
        val system = PluginSystem(ctx, GuestFs(ctx))
        val isolate = mutableSetOf<String>()
        for (plugin in current) {
            val old = previous[plugin.id]
            if (old == null || old.name != plugin.name || old.version != plugin.version || !old.enabled) {
                isolate.add(plugin.id)
            } else if (!plugin.enabled) {
                check(current.count { it.name == plugin.name } == 1 && system.setEnabled(plugin.name, true))
            }
        }
        configure(ctx, false, isolate)
    }
}
