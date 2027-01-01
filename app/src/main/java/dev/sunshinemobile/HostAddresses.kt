package dev.sunshinemobile

import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketAddress

/* The addresses Moonlight can use to reach this device, including VPNs such as Tailscale and ZeroTier. */
object HostAddresses {
    class Entry(val label: String, val ip: String, val vpn: Boolean)

    private val VPN = Regex("(tun|tap|wg|ppp|zt|tailscale).*")
    private val MOBILE = Regex("(rmnet|ccmni|pdp|v4-rmnet|dummy).*") // not reachable from outside

    /* IPv4 only, home network first. */
    fun list(): List<Entry> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !MOBILE.matches(it.name) }
            .flatMap { nif -> nif.inetAddresses.toList().filterIsInstance<Inet4Address>().map { entry(nif.name, it) } }
            .sortedBy { it.vpn }
    } catch (_: Exception) { emptyList() }

    private fun entry(nif: String, a: Inet4Address): Entry {
        val vpn = VPN.matches(nif)
        val b = a.address
        val label = when {
            nif.startsWith("zt") -> "ZeroTier"
            // 100.64.0.0/10. On Android every VPN app gets a "tun" interface, so the name does not help.
            vpn && b[0].toInt() == 100 && (b[1].toInt() and 0xC0) == 64 -> "Tailscale"
            vpn -> "VPN"
            else -> "LAN"
        }
        return Entry(label, a.hostAddress ?: "", vpn)
    }

    /* For use in a URL. */
    fun urlHost(a: InetAddress): String {
        val ip = a.hostAddress.orEmpty().substringBefore('%')
        return if (a is Inet6Address) "[$ip]" else ip
    }

    /* Largest packet the network towards [client] takes in one piece. 0 = unknown. */
    fun mtuTo(client: SocketAddress): Int = try {
        val local = DatagramSocket().use { it.connect(client); it.localAddress }
        NetworkInterface.getByInetAddress(local)?.mtu ?: 0
    } catch (_: Exception) { 0 }
}
