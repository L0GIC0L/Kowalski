package com.l0gic0l.kowalski.net

import java.net.Inet4Address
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

    /** This phone's own address in the local network. A hotspot of its own counts too. */
    fun here(): String? = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isPointToPoint }
            .sortedBy { n -> listOf("wlan", "swlan", "ap", "eth").indexOfFirst { n.name.startsWith(it) }.let { if (it < 0) 9 else it } }
            .flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
    }.getOrNull()
}
