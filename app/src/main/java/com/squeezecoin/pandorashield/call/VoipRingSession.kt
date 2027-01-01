package com.squeezecoin.pandorashield.call

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class VoipRingState(
    val packageName: String,
    val key: String,
    val alertId: Int,
    val caller: String,
    val receiptId: String?,
    val startedAt: Long,
    val missed: Boolean,
)

/** One ring session per package within 120 seconds. */
object VoipRingSession {
    const val WINDOW_MS = 120_000L
    private val ids = AtomicInteger(4100)
    private val sessions = ConcurrentHashMap<String, VoipRingState>()
    private val ended = ConcurrentHashMap<String, VoipRingState>()

    fun current(packageName: String, now: Long = System.currentTimeMillis()): VoipRingState? {
        val hit = sessions[packageName] ?: return null
        if (now - hit.startedAt > WINDOW_MS) {
            sessions.remove(packageName)
            return null
        }
        return hit
    }

    fun open(packageName: String, key: String, caller: String, missed: Boolean, now: Long = System.currentTimeMillis()): VoipRingState {
        val existing = current(packageName, now)
        if (existing != null && existing.key == key && !existing.missed) return existing
        if (existing != null) close(packageName)
        val state = VoipRingState(packageName, key, ids.incrementAndGet(), caller, null, now, missed)
        sessions[packageName] = state
        return state
    }

    fun ended(packageName: String): VoipRingState? = ended[packageName]

    fun update(state: VoipRingState, caller: String, receiptId: String?, missed: Boolean): VoipRingState {
        val next = state.copy(
            caller = if (betterName(state.caller, caller, state.packageName)) caller else state.caller,
            receiptId = receiptId ?: state.receiptId,
            missed = missed,
        )
        sessions[state.packageName] = next
        return next
    }

    fun betterName(old: String, incoming: String, packageName: String): Boolean {
        val app = VoipCallParser.appName(packageName)
        if (VoipCallParser.weakCaller(incoming, app)) return false
        return VoipCallParser.weakCaller(old, app) || old != incoming
    }

    fun close(packageName: String) {
        sessions.remove(packageName)?.let { ended[packageName] = it }
    }

    fun clear() {
        sessions.clear()
        ended.clear()
    }
}
