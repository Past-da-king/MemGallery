package com.example.memgallery.agent.server

/**
 * Which peers the bridge talks to, decided from the numeric address of the connection alone.
 *
 * Loopback and the Tailscale range 100.64.0.0/10 are always allowed. The private ranges of a local network need the
 * operator's switch, because "any device on this wifi" is a different promise from "my own tailnet".
 */
internal object AgentPeerPolicy {

    fun allowed(address: String, allowLan: Boolean): Boolean {
        if (':' in address) return allowedV6(address.substringBefore('%').lowercase(), allowLan)
        val parts = address.split('.')
        if (parts.size != 4) return false
        val b = parts.map { p -> p.toIntOrNull()?.takeIf { it in 0..255 } ?: return false }
        if (b[0] == 127 || (b[0] == 100 && b[1] in 64..127)) return true
        return allowLan && (b[0] == 10 ||
            (b[0] == 172 && b[1] in 16..31) ||
            (b[0] == 192 && b[1] == 168) ||
            (b[0] == 169 && b[1] == 254))
    }

    private fun allowedV6(address: String, allowLan: Boolean): Boolean {
        if (address == "::1" || address == "0:0:0:0:0:0:0:1") return true
        val first = address.substringBefore(':')
        return allowLan && first.length == 4 && (first == "fe80" || first.startsWith("fd"))
    }
}
