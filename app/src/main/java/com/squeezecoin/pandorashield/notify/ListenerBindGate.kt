package com.squeezecoin.pandorashield.notify

/**
 * Notifications already in the shade when the listener binds are recorded
 * silently. They must not raise heads-up alerts or new call rows.
 */
object ListenerBindGate {
    fun silent(fromActiveDump: Boolean, seenKey: String?, seenPostTime: Long?, key: String?, postTime: Long): Boolean {
        if (fromActiveDump) return true
        if (seenKey.isNullOrBlank() || key.isNullOrBlank()) return false
        return seenKey == key && seenPostTime == postTime
    }

    fun raiseAlert(silent: Boolean): Boolean = !silent

    fun storeCallRow(silent: Boolean): Boolean = !silent

    fun alreadyRecorded(seenLive: Boolean, seenBind: Boolean): Boolean = seenLive || seenBind
}
