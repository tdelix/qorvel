package io.github.zimbrel.qorvel.core.db

/**
 * Marks [name] in the system trace while [block] runs, for the bench to time it; nothing where there is no such trace. The section
 * is begun and ended on one thread: [block] must not really suspend, as a coroutine may come back on another one.
 */
internal inline fun <T> traced(name: String, block: () -> T): T {
    beginTraceSection(name)
    try {
        return block()
    } finally {
        endTraceSection()
    }
}

internal expect fun beginTraceSection(name: String)

internal expect fun endTraceSection()
