package com.pockettv.launcher.util

import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Collections

object NetworkUtils {

    private val ignoredPrefixes = listOf(
        "lo", "rmnet", "ccmni", "pdp", "tun", "tap", "ppp", "dummy", "r_rmnet"
    )

    fun getLocalIpv4Address(): String? = getAllLocalIpv4Addresses().firstOrNull()

    fun getAllLocalIpv4Addresses(): List<String> {
        return runCatching {
            val rawInterfaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching emptyList()
            val interfaces = Collections.list(rawInterfaces)

            val candidates = mutableListOf<Pair<Int, String>>()

            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val name = iface.name.lowercase()
                if (ignoredPrefixes.any { name.startsWith(it) }) continue

                val priority = when {
                    name.startsWith("wlan") || name.startsWith("wifi") -> 4
                    name.startsWith("ap") || name.startsWith("swlan") -> 3
                    name.startsWith("eth") -> 2
                    else -> 1
                }

                for (addr in Collections.list(iface.inetAddresses)) {
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        val ip = addr.hostAddress ?: continue
                        if (ip.isBlank() || ip.startsWith("169.254.")) continue
                        val lanBonus = if (isPrivateLanIp(ip)) 10 else 0
                        candidates.add((priority + lanBonus) to ip)
                    }
                }
            }

            candidates
                .sortedByDescending { it.first }
                .map { it.second }
                .distinct()
        }.getOrDefault(emptyList())
    }

    private fun isPrivateLanIp(ip: String): Boolean {
        if (ip.startsWith("192.168.") || ip.startsWith("10.")) return true
        if (ip.startsWith("172.")) {
            val secondOctet = ip.split(".").getOrNull(1)?.toIntOrNull() ?: return false
            return secondOctet in 16..31
        }
        return false
    }
}
