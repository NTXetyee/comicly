package app.comicly.downloads

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities

/**
 * Reports whether there is a network to download over. Not whether Android could "validate" it: that
 * check asks one of Google's servers, which some people block. A login portal doesn't count.
 */
class NetworkWatcher(context: Context) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)

    fun isOnline(): Boolean =
        manager.getNetworkCapabilities(manager.activeNetwork)?.usable == true

    fun watch(onChange: (online: Boolean) -> Unit) {
        manager.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
                    onChange(capabilities.usable)

                override fun onLost(network: Network) = onChange(false)
            },
        )
        // With no network at all the callback never fires.
        onChange(isOnline())
    }

    private val NetworkCapabilities.usable: Boolean
        get() = hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && !hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)
}
