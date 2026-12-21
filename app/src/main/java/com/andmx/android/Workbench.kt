package com.andmx.android

import android.app.ActivityManager
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class Capacity(val label: String, val sessions: Int, val files: Int, val tools: Int) {
    LIGHT("节省", 4, 8000, 2),
    NORMAL("均衡", 10, 25000, 5),
    LARGE("高性能", 16, 50000, 10),
}

internal data class WorkbenchSettings(
    val ramMiB: Long = 0,
    val lowRam: Boolean = false,
    val manual: Capacity? = null,
    val slim: Boolean = false,
    val offlineVoice: Boolean = false,
) {
    val effective get() = manual ?: when {
        lowRam || ramMiB in 1..4096 -> Capacity.LIGHT
        ramMiB in 4097..8191 -> Capacity.NORMAL
        else -> Capacity.LARGE
    }
    fun fileLimit(configured: Int) = if (configured == 50000) effective.files else configured.coerceAtLeast(1)
    val reason get() = when {
        manual != null -> "手动选择"
        lowRam -> "系统标记为低内存设备"
        ramMiB > 0 -> "设备内存 $ramMiB MiB"
        else -> "未读取到内存，使用原有上限"
    }
}

internal object Workbench {
    private val state = MutableStateFlow(WorkbenchSettings())
    val settings = state.asStateFlow()
    val current get() = settings.value

    @Composable fun read() = settings.collectAsState().value

    private fun prefs(context: Context) = context.getSharedPreferences("workbench_ui", Context.MODE_PRIVATE)

    fun init(context: Context) {
        val manager = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo()
        manager?.getMemoryInfo(info)
        val p = prefs(context)
        state.value = WorkbenchSettings(
            info.totalMem / 1048576, manager?.isLowRamDevice == true,
            Capacity.entries.find { it.name == p.getString("manual", null) },
            p.getBoolean("slim", false), p.getBoolean("offline", false),
        )
    }

    fun update(context: Context, options: WorkbenchSettings) {
        prefs(context).edit().putString("manual", options.manual?.name)
            .putBoolean("slim", options.slim).putBoolean("offline", options.offlineVoice).apply()
        state.value = options
    }
}
