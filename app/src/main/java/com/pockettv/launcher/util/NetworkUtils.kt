package com.pockettv.launcher.util

import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections

object NetworkUtils {

    fun getLocalIpv4Address(): String? {
        return runCatching {
            val rawInterfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching null
            val interfaces = Collections.list(rawInterfaces)

            // Prefer Wi-Fi interfaces (wlan*, wifi*) first
            val sorted = interfaces.sortedByDescending { iface ->
                val name = iface.name.lowercase()
                when {
                    name.startsWith("wlan") || name.startsWith("wifi") -> 3
                    name.startsWith("eth") -> 2
                    else -> 1
                }
            }

            for (iface in sorted) {
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                for (addr in Collections.list(iface.inetAddresses)) {
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        val ip = addr.hostAddress
                        if (!ip.isNullOrBlank() && !ip.startsWith("169.254.")) {
                            return@runCatching ip
                        }
                    }
                }
            }
            null
        }.getOrNull()
    }
}
