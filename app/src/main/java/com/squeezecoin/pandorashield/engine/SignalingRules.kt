package com.squeezecoin.pandorashield.engine

/**
 * DNS-only checks for signaling and phishing hosts. Call media never enters
 * the VPN; only the name lookup can be blocked.
 */
object SignalingRules {
    fun isSignalingHost(host: String): Boolean {
        val h = host.lowercase()
        return h.startsWith("stun.") || h.startsWith("turn.") || h.contains(".stun.") || h.contains(".turn.")
    }

    fun decide(host: String, blocked: Boolean): String? {
        if (blocked) return "block"
        if (isSignalingHost(host) && blocked) return "block"
        return null
    }
}
