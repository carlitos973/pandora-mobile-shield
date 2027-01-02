package com.squeezecoin.pandorashield.engine

import java.util.ArrayDeque

/** In-app ring of the last 200 Pandora log lines for bug reports. */
object PandoraLog {
    private const val LIMIT = 200
    private val lines = ArrayDeque<String>(LIMIT)

    @Synchronized
    fun i(tag: String, message: String) {
        record("$tag $message")
        try {
            if (com.squeezecoin.pandorashield.BuildConfig.DEBUG) {
                android.util.Log.i(tag, message)
            }
        } catch (_: Throwable) {
            println("$tag $message")
        }
    }

    @Synchronized
    fun record(line: String) {
        if (lines.size == LIMIT) lines.removeFirst()
        lines.addLast(line)
    }

    @Synchronized
    fun snapshot(): List<String> = lines.toList()

    @Synchronized
    fun clear() = lines.clear()
}
