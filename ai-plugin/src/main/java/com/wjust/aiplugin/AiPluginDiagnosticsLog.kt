package com.wjust.aiplugin

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Lightweight in-memory ring buffer of recent AI plugin decisions for the companion dashboard. */
object AiPluginDiagnosticsLog {
    private const val MAX_ENTRIES = 40
    private val entries = ArrayDeque<String>(MAX_ENTRIES)
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    @Synchronized
    fun record(message: String) {
        val ts = fmt.format(Date())
        if (entries.size >= MAX_ENTRIES) entries.removeFirst()
        entries.addLast("[$ts] $message")
    }

    @Synchronized
    fun snapshot(): List<String> = entries.toList().asReversed()

    @Synchronized
    fun clear() {
        entries.clear()
    }
}
