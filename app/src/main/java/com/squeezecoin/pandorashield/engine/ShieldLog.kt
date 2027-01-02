package com.squeezecoin.pandorashield.engine

/**
 * Logging that works on device (android.util.Log) and in JVM unit tests.
 */
object ShieldLog {
    const val TAG = "PandoraShield"

    fun i(msg: String) = write("I", msg, null)
    fun w(msg: String, err: Throwable? = null) = write("W", msg, err)
    fun e(msg: String, err: Throwable? = null) = write("E", msg, err)

    private fun write(level: String, msg: String, err: Throwable?) {
        PandoraLog.record("$TAG $level $msg")
        try {
            if (!com.squeezecoin.pandorashield.BuildConfig.DEBUG) return
            val log = Class.forName("android.util.Log")
            when (level) {
                "E" -> log.getMethod("e", String::class.java, String::class.java, Throwable::class.java)
                    .invoke(null, TAG, msg, err)
                "W" -> log.getMethod("w", String::class.java, String::class.java, Throwable::class.java)
                    .invoke(null, TAG, msg, err)
                else -> log.getMethod("i", String::class.java, String::class.java)
                    .invoke(null, TAG, msg)
            }
        } catch (_: Throwable) {
            val line = "$TAG $level $msg" + (err?.let { " (${it.javaClass.simpleName}: ${it.message})" } ?: "")
            if (level == "I") println(line) else System.err.println(line)
        }
    }
}
