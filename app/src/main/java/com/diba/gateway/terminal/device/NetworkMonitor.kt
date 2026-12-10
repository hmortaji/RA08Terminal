package com.diba.gateway.terminal.device

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Whether the terminal's network reaches the internet: true when Android has a default network (Wi-Fi or Ethernet)
 * that it has checked can reach the internet. Kept up to date by Android's network callbacks.
 */
class NetworkMonitor(ctx: Context) {
    private val cm = ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val _internet = MutableStateFlow(current())
    val internet: StateFlow<Boolean> = _internet

    init {
        runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { _internet.value = reaches(caps) }
                override fun onLost(network: Network) { _internet.value = current() }
                override fun onUnavailable() { _internet.value = false }
            })
        }.onFailure { Log.w("NetworkMonitor", "callback: $it") }
    }

    private fun current(): Boolean = runCatching { cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }?.let(::reaches) ?: false }.getOrDefault(false)

    private fun reaches(caps: NetworkCapabilities) =
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}
