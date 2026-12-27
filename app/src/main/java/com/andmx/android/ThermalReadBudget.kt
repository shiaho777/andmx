package com.andmx.android

import android.content.Context
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class ThermalReadBudget(private val scope: CoroutineScope) {
    private data class State(val warm: Boolean = false, val active: Int = 0)
    private val state = MutableStateFlow(State())
    private var recovery: Job? = null

    fun temperature(status: Int) {
        if (status !in 0..6) return
        if (status >= PowerManager.THERMAL_STATUS_MODERATE) {
            recovery?.cancel()
            recovery = null
            state.update { it.copy(warm = true) }
        } else if (state.value.warm && recovery?.isActive != true) {
            recovery = scope.launch {
                delay(30_000L)
                state.update { it.copy(warm = false) }
            }
        }
    }

    suspend fun <T> read(remote: Boolean, action: suspend () -> T): T {
        if (remote) return action()
        while (true) {
            val before = state.first { !it.warm || it.active < 2 }
            if (state.compareAndSet(before, before.copy(active = before.active + 1))) break
        }
        return try {
            action()
        } finally {
            state.update { it.copy(active = it.active - 1) }
        }
    }

    companion object {
        val device by lazy { ThermalReadBudget(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)) }

        fun install(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
            val power = context.getSystemService(PowerManager::class.java) ?: return
            try {
                power.addThermalStatusListener(context.mainExecutor, device::temperature)
            } catch (failure: RuntimeException) {
                android.util.Log.w("AndMXThermal", "Thermal status unavailable", failure)
            }
        }
    }
}
