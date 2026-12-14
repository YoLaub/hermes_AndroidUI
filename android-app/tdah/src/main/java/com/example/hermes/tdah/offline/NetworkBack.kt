package com.example.hermes.tdah.offline

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network

/**
 * Calls [onAvailable] each time the phone's default network becomes available, including once at [start] if one is
 * up already, and on a switch between Wi-Fi and mobile data. Called on a system thread: hop to the main one.
 * Thin glue: what to do about it is [OutboxTriggers.onNetworkBack].
 */
class NetworkBack(context: Context, private val onAvailable: () -> Unit) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = onAvailable()
    }

    fun start() = connectivity?.registerDefaultNetworkCallback(callback)

    fun stop() {
        runCatching { connectivity?.unregisterNetworkCallback(callback) }
    }
}
