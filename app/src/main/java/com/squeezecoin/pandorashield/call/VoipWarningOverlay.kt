package com.squeezecoin.pandorashield.call

import android.content.Context

/** VoIP rings use the same on-screen banner as cellular calls. */
object VoipWarningOverlay {
    fun showOrNotify(context: Context, notice: VoipCallNotice, receiptId: String?, trusted: Boolean = false) {
        if (trusted) return
        CallAlertOverlay.show(
            context.applicationContext,
            trusted = false,
            body = CallAlert.voipBody(notice.app, notice.caller),
            receiptId = receiptId,
        )
    }

    fun dismiss() {
        CallAlertOverlay.dismiss()
    }
}
