package com.codexbar.android.core.data.desktop

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.codexbar.android.core.domain.model.UsageError.Kind
import com.codexbar.android.core.domain.model.UsageException
import okhttp3.Interceptor
import okhttp3.Response
import java.net.InetAddress

fun interface TailnetStatus {
    /** The addresses Tailscale gave this phone. Empty while it is not connected. */
    fun phoneAddresses(): Set<InetAddress>
}

val TailnetStatus.isConnected: Boolean get() = phoneAddresses().isNotEmpty()

class AndroidTailnetStatus(context: Context) : TailnetStatus {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    /**
     * Looks at every network: up to Android 9 a VPN that does not carry all traffic is not the active
     * one. Whether this app's traffic really goes through it is for [TailnetGuard] to check.
     */
    @Suppress("DEPRECATION") // The replacement only reports networks from now on.
    override fun phoneAddresses(): Set<InetAddress> = try {
        connectivity.allNetworks
            .filter { connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
            .flatMap { connectivity.getLinkProperties(it)?.linkAddresses.orEmpty() }
            .map { it.address }
            .filter(Tailscale::contains)
            .toSet()
    } catch (_: SecurityException) {
        emptySet() // A bug of some Android 11 builds.
    }
}

/**
 * Lets the token leave unencrypted only inside the tailnet, where WireGuard encrypts it.
 *
 * Checking the address alone is not enough: mobile carriers use 100.64.0.0/10 too, so outside the tunnel
 * the same address can belong to a stranger, and while Tailscale is connected an address it does not know
 * still goes out over Wi-Fi. So the connection must also start at the phone's own Tailscale address. As a
 * network interceptor this looks at the connection that was really made, before the request with the
 * token is written to it.
 */
class TailnetGuard(
    private val tailnet: TailnetStatus,
    private val isAllowedPeer: (InetAddress) -> Boolean = Tailscale::contains
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        if (!chain.request().isHttps) {
            val phone = tailnet.phoneAddresses()
            if (phone.isEmpty()) throw UsageException(Kind.TAILSCALE_OFF)
            val connection = chain.connection()
            val computer = connection?.route()?.socketAddress?.address
            if (computer == null || !isAllowedPeer(computer) || connection.socket().localAddress !in phone) {
                throw UsageException(Kind.DESKTOP_WRONG_ADDRESS)
            }
        }
        return chain.proceed(chain.request())
    }
}
