package rbs.router

import java.io.IOException
import java.net.InetAddress

object LanAddress {
    /** The application intentionally supports only a router on the local private network. */
    fun resolvePrivateLanAddress(host: String): InetAddress {
        val address = InetAddress.getByName(host.trim())
        val bytes = address.address
        val isIpv6UniqueLocal = bytes.size == 16 && (bytes[0].toInt() and 0xFE) == 0xFC
        if (!address.isSiteLocalAddress && !address.isLinkLocalAddress && !isIpv6UniqueLocal) {
            throw IOException("Router address must resolve to a private LAN address")
        }
        return address
    }
}
