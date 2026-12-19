package io.github.d3tal.luxin.wish.adb

import io.github.d3tal.luxin.wish.parser.WishUrlParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-memory diagnostic log ring buffer with automatic authkey masking.
 */
object DiagnosticLogStore {

    private const val MAX_LINES = 250

    private val lock = Any()
    private val buffer = ArrayDeque<String>(MAX_LINES)
    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> = _lines.asStateFlow()

    private val timeFormat = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    }

    fun log(tag: String, message: String) {
        val ts = timeFormat.get()?.format(Date()).orEmpty()
        val safeMessage = WishUrlParser.maskSecrets(message)
        val formatted = "$ts [$tag] $safeMessage"
        synchronized(lock) {
            if (buffer.size >= MAX_LINES) {
                buffer.removeFirst()
            }
            buffer.addLast(formatted)
            _lines.value = buffer.toList()
        }
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _lines.value = emptyList()
        }
    }

    fun fullText(): String = lines.value.joinToString("\n")
}
