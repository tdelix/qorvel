package io.github.zimbrel.qorvel.core.db

import android.os.Trace

// The sections of API 24 are those of one thread; it has none that span several.
internal actual fun beginTraceSection(name: String) = Trace.beginSection(name)

internal actual fun endTraceSection() = Trace.endSection()
