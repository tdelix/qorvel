package io.github.zimbrel.qorvel.core.db

// The desktop and the tests have no system trace.
internal actual fun beginTraceSection(name: String) = Unit

internal actual fun endTraceSection() = Unit
