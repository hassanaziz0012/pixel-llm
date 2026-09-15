package com.example.litertserver

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class LogEntry(
    val id: Long,
    val timestamp: String,
    val level: String, // "INFO", "WARN", "ERROR", "REQ"
    val message: String,
    val latencyMs: Long? = null
)

object LogManager {
    private val counter = AtomicLong(0)
    private val maxLogs = 150
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault())

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    fun log(level: String, message: String, latencyMs: Long? = null) {
        val entry = LogEntry(
            id = counter.incrementAndGet(),
            timestamp = timeFormat.format(Date()),
            level = level,
            message = message,
            latencyMs = latencyMs
        )
        val currentList = _logs.value.toMutableList()
        currentList.add(entry)
        if (currentList.size > maxLogs) {
            currentList.removeAt(0)
        }
        _logs.value = currentList
    }

    fun info(message: String) = log("INFO", message)
    fun warn(message: String) = log("WARN", message)
    fun error(message: String) = log("ERROR", message)
    fun request(message: String, latencyMs: Long? = null) = log("REQ", message, latencyMs)

    fun clear() {
        _logs.value = emptyList()
    }
}
