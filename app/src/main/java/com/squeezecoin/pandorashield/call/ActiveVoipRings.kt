package com.squeezecoin.pandorashield.call

import java.util.concurrent.ConcurrentHashMap

/**
 * A VoIP ring stays active while its CallStyle / full-screen call notification
 * is posted. Missed-call fallbacks are held until that notification is removed
 * without an answer.
 */
object ActiveVoipRings {
    private data class Live(
        val key: String,
        val caller: String,
        var answered: Boolean = false,
        var pendingMissed: VoipCallNotice? = null,
        var shape: VoipRingLifecycle.Shape? = null,
        val startedAt: Long = System.currentTimeMillis(),
    )

    private val live = ConcurrentHashMap<String, Live>()
    private val endedKeys = ConcurrentHashMap<String, String>()

    @Synchronized
    fun noteRinging(packageName: String, key: String, caller: String, shape: VoipRingLifecycle.Shape? = null) {
        if (endedKeys.containsKey(endId(packageName, key))) return
        val current = live[packageName]
        if (current != null && current.key == key) {
            live[packageName] = current.copy(
                caller = caller.ifBlank { current.caller },
                shape = shape ?: current.shape,
            )
            return
        }
        live[packageName] = Live(key, caller, shape = shape)
    }

    fun alreadyEnded(packageName: String, key: String): Boolean =
        endedKeys.containsKey(endId(packageName, key))

    fun previousShape(packageName: String): VoipRingLifecycle.Shape? = live[packageName]?.shape

    fun ringingPackage(): String? = live.keys.firstOrNull()

    fun startedAt(packageName: String): Long? = live[packageName]?.startedAt

    @Synchronized
    fun noteAnswered(packageName: String) {
        live[packageName]?.answered = true
    }

    fun isRinging(packageName: String): Boolean = live.containsKey(packageName)

    @Synchronized
    fun holdMissedIfRinging(packageName: String, notice: VoipCallNotice): Boolean {
        val current = live[packageName] ?: return false
        current.pendingMissed = notice
        return true
    }

    @Synchronized
    fun onRemoved(packageName: String, key: String): VoipCallNotice? {
        val current = live[packageName] ?: return null
        if (current.key != key && !key.startsWith(current.key) && !current.key.startsWith(key)) {
            return null
        }
        live.remove(packageName)
        endedKeys[endId(packageName, current.key)] = VoipRingLifecycle.REMOVED
        if (current.answered) return null
        return current.pendingMissed
    }

    @Synchronized
    fun end(packageName: String, reason: String): VoipCallNotice? {
        val current = live.remove(packageName) ?: return null
        endedKeys[endId(packageName, current.key)] = reason
        if (current.answered || reason == VoipRingLifecycle.ANSWERED) return null
        return current.pendingMissed
    }

    @Synchronized
    fun forgetRemoved(packageName: String, key: String) {
        endedKeys.remove(endId(packageName, key))
    }

    @Synchronized
    fun clear() {
        live.clear()
        endedKeys.clear()
    }

    private fun endId(packageName: String, key: String): String = "$packageName|$key"
}
