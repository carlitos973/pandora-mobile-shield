package com.squeezecoin.pandorashield.call

import kotlinx.coroutines.asCoroutineDispatcher
import java.util.concurrent.Executors

/** VoIP decisions run one at a time so rapid notification updates cannot open parallel sessions. */
object VoipCallSerial {
    val dispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "pandora-voip").apply { isDaemon = true }
    }.asCoroutineDispatcher()
}
