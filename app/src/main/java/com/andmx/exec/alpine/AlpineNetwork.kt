package com.andmx.exec.alpine

import android.net.Network
import android.util.Log
import com.andmx.android.DeviceNetwork
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.nio.file.Files
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.util.UUID
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

internal fun observeAlpineNetwork(control: File): Job = CoroutineScope(Dispatchers.IO).launch {
    DeviceNetwork.snapshots.map { it.route }.filterNotNull().distinctUntilChanged().collectLatest { route ->
        val servers = route.servers.take(3).ifEmpty { listOf("192.168.76.3") }
        try {
            writeGuestNetwork(control, servers, null)
            val mirror = route.network?.let { resolveMirror(it) }
            currentCoroutineContext().ensureActive()
            if (mirror != null) writeGuestNetwork(control, servers, mirror)
        } catch (failure: IOException) {
            currentCoroutineContext().ensureActive()
            Log.w("AndMXAlpine", "Guest network refresh failed", failure)
        }
    }
}

private suspend fun resolveMirror(network: Network): String? = suspendCancellableCoroutine { continuation ->
    Dispatchers.IO.asExecutor().execute {
        if (continuation.isActive) {
            val ip = try {
                network.getAllByName("dl-cdn.alpinelinux.org").filterIsInstance<Inet4Address>().firstOrNull()?.hostAddress
            } catch (_: java.net.UnknownHostException) {
                null
            } catch (_: SecurityException) {
                null
            }
            continuation.resume(ip)
        }
    }
}

private fun writeGuestNetwork(control: File, servers: List<String>, mirror: String?) {
    val temp = control.toPath().resolve("dns-" + UUID.randomUUID())
    try {
        val config = JSONObject().put("servers", JSONArray(servers)).put("mirror", mirror.orEmpty())
        Files.write(temp, config.toString().toByteArray(), CREATE_NEW, WRITE)
        Files.move(temp, File(control, "network.pending").toPath(),
            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temp)
    }
}
