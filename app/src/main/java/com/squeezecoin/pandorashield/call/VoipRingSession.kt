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
    val closedAt: Long = 0L,
)

data class VoipAccept(
    val state: VoipRingState,
    val created: Boolean,
)

/** One live ring per package. Missed updates reuse that call; a new ring starts a new session. */
object VoipRingSession {
    const val WINDOW_MS = 120_000L
    const val MISSED_REUSE_MS = 10 * 60_000L
    private val ids = AtomicInteger(4100)
    private val sessions = ConcurrentHashMap<String, VoipRingState>()
    private val ended = ConcurrentHashMap<String, VoipRingState>()

    @Synchronized
    fun current(packageName: String, now: Long = System.currentTimeMillis()): VoipRingState? {
        val hit = sessions[packageName] ?: return null
        if (!hit.missed && now - hit.startedAt > WINDOW_MS) {
            sessions.remove(packageName)
            ended[packageName] = hit.copy(closedAt = now)
            return null
        }
        return hit
    }

    @Synchronized
    fun open(packageName: String, key: String, caller: String, missed: Boolean, now: Long = System.currentTimeMillis()): VoipRingState {
        return accept(packageName, key, caller, missed, now).state
    }

    @Synchronized
    fun accept(packageName: String, key: String, caller: String, missed: Boolean, now: Long = System.currentTimeMillis()): VoipAccept {
        if (missed) {
            val live = current(packageName, now)
            if (live != null && (live.key == key || live.missed || sameCaller(live.caller, caller, packageName))) {
                return VoipAccept(live, false)
            }
            val prior = recentEnded(packageName, now)
            if (prior != null && (prior.key == key || weak(caller, packageName) || sameCaller(prior.caller, caller, packageName))) {
                val restored = prior.copy(
                    missed = true,
                    caller = if (betterName(prior.caller, caller, packageName)) caller else prior.caller,
                    closedAt = 0L,
                )
                sessions[packageName] = restored
                return VoipAccept(restored, false)
            }
        } else {
            val live = current(packageName, now)
            if (live != null && live.key == key && !live.missed) return VoipAccept(live, false)
        }
        if (sessions[packageName] != null) close(packageName, now)
        val state = VoipRingState(packageName, key, ids.incrementAndGet(), caller, null, now, missed)
        sessions[packageName] = state
        return VoipAccept(state, true)
    }

    @Synchronized
    fun ended(packageName: String): VoipRingState? = ended[packageName]

    @Synchronized
    fun recentEnded(packageName: String, now: Long = System.currentTimeMillis()): VoipRingState? {
        val hit = ended[packageName] ?: return null
        val closed = if (hit.closedAt == 0L) hit.startedAt else hit.closedAt
        if (now - closed > MISSED_REUSE_MS) return null
        return hit
    }

    @Synchronized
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

    @Synchronized
    fun close(packageName: String, now: Long = System.currentTimeMillis()) {
        sessions.remove(packageName)?.let { ended[packageName] = it.copy(closedAt = now, missed = it.missed) }
    }

    @Synchronized
    fun clear() {
        sessions.clear()
        ended.clear()
    }

    private fun weak(caller: String, packageName: String): Boolean =
        VoipCallParser.weakCaller(caller, VoipCallParser.appName(packageName))

    private fun sameCaller(old: String, incoming: String, packageName: String): Boolean {
        if (weak(incoming, packageName) || weak(old, packageName)) return false
        return VoipNameMatch.normalize(old) == VoipNameMatch.normalize(incoming)
    }
}
