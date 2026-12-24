package com.codexbar.android.core.data.desktop

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.InetAddress

/** Address ranges Tailscale assigns to devices. */
object Tailscale {
    private val IPV6_PREFIX = byteArrayOf(0xfd.toByte(), 0x7a, 0x11, 0x5c, 0xa1.toByte(), 0xe0.toByte())

    /** True for 100.64.0.0/10 and fd7a:115c:a1e0::/48. */
    fun contains(address: InetAddress): Boolean {
        val bytes = address.address
        return when (bytes.size) {
            4 -> bytes[0].toInt() == 100 && (bytes[1].toInt() and 0xC0) == 64
            16 -> IPV6_PREFIX.indices.all { bytes[it] == IPV6_PREFIX[it] }
            else -> false
        }
    }

    fun isMagicDnsName(host: String): Boolean = host.trimEnd('.').lowercase().endsWith(".ts.net")
}

/** Checks what the user typed as the address of their computer. */
sealed interface DesktopAddress {
    /** [snapshotUrl] is where the usage snapshot is served. */
    data class Valid(val snapshotUrl: HttpUrl) : DesktopAddress
    data object Malformed : DesktopAddress

    /** 127.0.0.1 and 0.0.0.0 mean the phone itself. */
    data object PointsToPhone : DesktopAddress

    /** Unencrypted, and not a Tailscale address: anyone on the way could read the token. */
    data object NotEncrypted : DesktopAddress

    companion object {
        private const val SNAPSHOT_PATH = "dashboard/v1/snapshot"
        private const val DEFAULT_PORT = 8080

        fun parse(input: String): DesktopAddress {
            val text = input.trim()
            if (text.isEmpty()) return Malformed
            // "100.x.y.z" alone means CodexBar's own server: plain HTTP on its default port.
            val hasScheme = text.contains("://")
            val url = (if (hasScheme) text else "http://$text").toHttpUrlOrNull() ?: return Malformed
            if (url.username.isNotEmpty() || url.password.isNotEmpty()) return Malformed
            val hasPort = hasScheme || Regex("""^(\[[^]]*]|[^\[/:]+):\d+""").containsMatchIn(text)
            val complete = url.newBuilder()
                .apply { if (!hasPort) port(DEFAULT_PORT) }
                .query(null)
                .fragment(null)
                .apply { if (url.encodedPath == "/") encodedPath("/$SNAPSHOT_PATH") }
                .build()

            val literal = literalAddress(url.host)
            return when {
                url.host == "localhost" || literal?.isLoopbackAddress == true || literal?.isAnyLocalAddress == true ->
                    PointsToPhone
                complete.isHttps -> Valid(complete)
                literal != null && Tailscale.contains(literal) -> Valid(complete)
                // "my-mac" alone can only be resolved by MagicDNS. TailnetGuard checks where it leads.
                literal == null && ('.' !in url.host || Tailscale.isMagicDnsName(url.host)) -> Valid(complete)
                else -> NotEncrypted
            }
        }

        /** A token is sent only to the server it was entered for. */
        fun isSameServer(a: String, b: String): Boolean {
            val first = (parse(a) as? Valid)?.snapshotUrl ?: return false
            val second = (parse(b) as? Valid)?.snapshotUrl ?: return false
            return first.scheme == second.scheme && first.host == second.host && first.port == second.port
        }

        fun isInTailnet(host: String): Boolean =
            Tailscale.isMagicDnsName(host) || literalAddress(host)?.let(Tailscale::contains) == true

        /** Parses IP literals only; a host name is never looked up here. */
        private fun literalAddress(host: String): InetAddress? =
            if (isIpv4(host) || ':' in host) runCatching { InetAddress.getByName(host) }.getOrNull() else null

        private fun isIpv4(host: String): Boolean {
            val parts = host.split('.')
            return parts.size == 4 && parts.all { part -> part.length <= 3 && part.toIntOrNull() in 0..255 }
        }
    }
}
