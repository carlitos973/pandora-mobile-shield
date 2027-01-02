package com.squeezecoin.pandorashield.engine

import java.io.File
import java.io.RandomAccessFile

/**
 * Exact host lookup against a sorted on-disk list.
 * Memory holds a sparse line offset table, not the host strings.
 * A hit is confirmed by reading the matching line, so no hash collision can invent or drop a host.
 */
class ExactHostIndex private constructor(
    private val file: File,
    private val offsets: LongArray,
    val size: Int,
) {
    private val lock = Any()
    private val raf = RandomAccessFile(file, "r")
    fun listed(host: String): String? {
        var current = host.lowercase().trim('.')
        while (current.isNotEmpty()) {
            if (contains(current)) return current
            val dot = current.indexOf('.')
            if (dot < 0 || dot == current.lastIndex) return null
            current = current.substring(dot + 1)
        }
        return null
    }

    fun contains(host: String): Boolean {
        if (size == 0 || !file.exists()) return false
        val target = host.lowercase().trim('.')
        var low = 0
        var high = offsets.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val cmp = lineAt(offsets[mid]).compareTo(target)
            when {
                cmp < 0 -> low = mid + 1
                cmp > 0 -> high = mid - 1
                else -> return true
            }
        }
        val startLine = (low - 1).coerceAtLeast(0)
        val from = offsets[startLine]
        synchronized(lock) {
            raf.seek(from)
            var seen = 0
            while (seen <= STRIDE) {
                val line = raf.readLine() ?: break
                val value = line.trim().lowercase()
                if (value == target) return true
                if (value > target) return false
                seen++
            }
        }
        return false
    }

    private fun lineAt(offset: Long): String = synchronized(lock) {
        raf.seek(offset)
        raf.readLine()?.trim()?.lowercase().orEmpty()
    }

    companion object {
        const val STRIDE = 64

        fun writeSorted(file: File, hosts: Collection<String>) {
            val sorted = hosts.map { it.lowercase().trim() }.filter { it.isNotEmpty() }.toSortedSet()
            file.bufferedWriter().use { writer ->
                sorted.forEach { writer.appendLine(it) }
            }
        }

        fun open(file: File): ExactHostIndex? {
            if (!file.exists() || file.length() == 0L) return null
            val offsets = ArrayList<Long>()
            var lines = 0
            var previous = ""
            file.bufferedReader().use { reader ->
                var offset = 0L
                while (true) {
                    val line = reader.readLine() ?: break
                    val value = line.trim().lowercase()
                    if (value.isNotEmpty()) {
                        if (previous.isNotEmpty() && value < previous) return null
                        if (lines % STRIDE == 0) offsets += offset
                        previous = value
                        lines++
                    }
                    offset += line.toByteArray(Charsets.UTF_8).size + 1
                }
            }
            if (lines == 0) return null
            return ExactHostIndex(file, offsets.toLongArray(), lines)
        }
    }
}
