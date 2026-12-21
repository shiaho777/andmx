package com.andmx.exec.alpine

import android.os.SystemClock
import android.util.Log

internal class AlpineStartup(private val context: android.content.Context? = null, private val clock: () -> Long = SystemClock::elapsedRealtime) {
    private val started = clock()
    private var previous = started
    var mode = "cold"
        private set
    private val phases = mutableListOf<String>()

    fun prepared(mode: String) {
        this.mode = mode
        mark("prepare")
    }

    fun reused() {
        mode = "reuse"
    }

    @Synchronized fun mark(stage: String) {
        val now = clock()
        phases += "${stage}Ms=${now - previous}"
        previous = now
    }

    @Synchronized fun report(stage: String) {
        mark(stage)
        val line = "$mode ${phases.joinToString(" ")} totalMs=${previous - started}"
        if (mode == "reuse") lastReuse = line else lastBoot = line
        context?.let {
            val category = if (stage == "failed") "failed" else mode
            val prefs = it.getSharedPreferences("alpine_timing", android.content.Context.MODE_PRIVATE)
            prefs.edit().putString(category, line).apply()
        }
        Log.i("AndMXAlpine", line)
    }

    companion object {
        val labels = mapOf("first-install" to "首次安装", "boot-update" to "引导更新", "recovery" to "中断恢复",
            "cold" to "冷启动", "reuse" to "会话复用", "failed" to "启动失败")

        fun history(context: android.content.Context): List<String> {
            val prefs = context.getSharedPreferences("alpine_timing", android.content.Context.MODE_PRIVATE)
            return labels.mapNotNull { (key, label) ->
                prefs.getString(key, null)?.let { "$label · " + it.substringAfter(' ')
                    .replace("prepareMs=", "准备 ").replace("spawnMs=", "创建进程 ").replace("readyMs=", "就绪 ")
                    .replace("firstOutputMs=", "首屏 ").replace("commandMs=", "命令返回 ")
                    .replace("dispatchMs=", "派发 ").replace("failedMs=", "失败 ").replace("totalMs=", "总计 ") + " ms" }
            }
        }

        @Volatile var lastBoot: String? = null
            private set
        @Volatile var lastReuse: String? = null
            private set
    }
}
