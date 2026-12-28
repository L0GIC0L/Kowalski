package com.l0gic0l.kowalski.net

import java.net.Inet4Address
import java.net.InetAddress
import java.net.InterfaceAddress
import java.net.NetworkInterface

/** The address of a host as seven letters to read out, for networks where phones cannot find each other by themselves. */
object Code {
    /** No letter or digit that looks or sounds like another one. */
    private const val LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    /** The host takes the first of these that is free, so that three bits are enough to say which. */
    val PORTS = 47_830..47_837

    fun of(address: String, port: Int): String? {
        val parts = address.split('.').map { it.toIntOrNull()?.takeIf { n -> n in 0..255 } ?: return null }
        if (parts.size != 4 || port !in PORTS) return null
        val n = parts.fold(0L) { s, p -> s * 256 + p } * 8 + (port - PORTS.first)
        return (6 downTo 0).map { LETTERS[(n shr (it * 5) and 31).toInt()] }.joinToString("")
    }

    fun read(code: String): Pair<String, Int>? {
        val clean = code.uppercase().filter { it.isLetterOrDigit() }
        if (clean.length != 7) return null
        val n = clean.fold(0L) { s, c -> s * 32 + LETTERS.indexOf(c).also { if (it < 0) return null } }
        val ip = n / 8
        return (3 downTo 0).joinToString(".") { (ip shr (it * 8) and 255).toString() } to PORTS.first + (n % 8).toInt()
    }

    /** This phone's own address in the local network, or null without one. A hotspot of its own counts too. */
    fun here(): String? = own().map { it.address }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress

    /** Its addresses in local networks. That of mobile data can look like one of them, but nobody reaches the phone there. */
    fun own(): List<InterfaceAddress> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { n -> n.isUp && !n.isLoopback && !n.isPointToPoint && MOBILE.none { n.name.startsWith(it) } }
            .sortedBy { n -> listOf("wlan", "swlan", "ap", "eth").indexOfFirst { n.name.startsWith(it) }.let { if (it < 0) 9 else it } }
            .flatMap { it.interfaceAddresses.filterNotNull() }
    }.getOrDefault(emptyList())

    /** Whether [a] and [b] are the same in their first [bits]. */
    fun near(a: InetAddress, bits: Int, b: InetAddress): Boolean {
        val x = a.address
        val y = b.address
        return x.size == y.size && bits > 0 && (0 until bits.coerceAtMost(x.size * 8)).all { i -> (x[i / 8].toInt() xor y[i / 8].toInt()) shr (7 - i % 8) and 1 == 0 }
    }

    private val MOBILE = listOf("rmnet", "ccmni", "v4-", "pdp", "clat", "tun", "wg", "dummy")
}
