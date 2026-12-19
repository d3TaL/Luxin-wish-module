package io.github.d3tal.luxin.wish.adb

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

data class NetworkStatus(
    val isWifiConnected: Boolean,
    val isVpnActive: Boolean
)

object NetworkEnvironment {

    fun inspect(context: Context): NetworkStatus {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return NetworkStatus(isWifiConnected = false, isVpnActive = false)

        var wifi = false
        var vpn = false

        @Suppress("DEPRECATION")
        val allNetworks = cm.allNetworks
        for (network in allNetworks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                wifi = true
            }
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                vpn = true
            }
        }
        return NetworkStatus(isWifiConnected = wifi, isVpnActive = vpn)
    }
}
