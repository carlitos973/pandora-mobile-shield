package com.squeezecoin.pandorashield.call

/** A missed-call receipt is written only after the ring has ended. */
object VoipMissedPolicy {
    fun allowMissedReceipt(ringStillActive: Boolean, ringEnded: Boolean): Boolean =
        !ringStillActive && ringEnded
}
