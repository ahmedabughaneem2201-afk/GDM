package com.abdallahaler.admglass.downloads

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.abdallahaler.admglass.engine.NetInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Default-network watcher. Wi-Fi means the Wi-Fi or Ethernet transport, not just "unmetered". */
class NetworkMonitor(context: Context) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private val _state = MutableStateFlow(read(cm.getNetworkCapabilities(cm.activeNetwork)))
    val state: StateFlow<NetInfo> = _state

    init {
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { _state.value = read(caps) }
            override fun onLost(network: Network) { _state.value = NetInfo(false, false, true) }
        })
    }

    private fun read(caps: NetworkCapabilities?): NetInfo {
        if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return NetInfo(false, false, true)
        val wifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        val metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        return NetInfo(true, wifi, metered, caps.linkDownstreamBandwidthKbps)
    }
}
