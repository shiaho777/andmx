package com.andmx.android

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.util.Log
import java.net.Inet4Address
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal object DeviceNetwork {
    data class Route(val network: Network?, val servers: List<String>)
    data class Snapshot(val route: Route? = null, val blocked: Boolean? = null) {
        val status: String get() = when {
            route == null -> "unknown"
            route.network == null -> "offline"
            blocked == true -> "blocked"
            else -> "connected"
        }
    }

    private val state = MutableStateFlow(Snapshot())
    val snapshots = state.asStateFlow()

    fun install(context: Context) {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                state.value = Snapshot(Route(network, emptyList()))
            }

            override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
                val servers = properties.dnsServers.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }
                state.update { if (it.route?.network == network) it.copy(route = Route(network, servers)) else it }
            }

            override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
                state.update { if (it.route?.network == network) it.copy(blocked = blocked) else it }
            }

            override fun onLost(network: Network) {
                state.update { if (it.route?.network == network) Snapshot(Route(null, emptyList())) else it }
            }
        }
        try {
            val network = manager.activeNetwork
            val addresses = network?.let(manager::getLinkProperties)?.dnsServers.orEmpty()
            state.value = Snapshot(Route(network, addresses.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }))
            manager.registerDefaultNetworkCallback(callback)
        } catch (failure: RuntimeException) {
            Log.w("AndMXNetwork", "Default network observation unavailable", failure)
        }
    }
}
