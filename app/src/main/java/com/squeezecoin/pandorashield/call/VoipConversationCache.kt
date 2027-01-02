package com.squeezecoin.pandorashield.call

import java.util.concurrent.ConcurrentHashMap

/** Last MessagingStyle conversation name seen for a VoIP package. */
object VoipConversationCache {
    private data class Hit(val name: String, val at: Long)

    private val hits = ConcurrentHashMap<String, Hit>()

    fun remember(packageName: String, name: String?) {
        val cleaned = VoipCallParser.usableCaller(name, VoipCallParser.appName(packageName)) ?: return
        hits[packageName] = Hit(cleaned, System.currentTimeMillis())
    }

    fun latest(packageName: String, now: Long = System.currentTimeMillis()): String? {
        val hit = hits[packageName] ?: return null
        if (now - hit.at > 30 * 60_000L) return null
        return hit.name
    }
}
