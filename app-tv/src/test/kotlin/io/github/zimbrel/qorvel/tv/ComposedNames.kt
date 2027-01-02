@file:OptIn(InternalComposeTracingApi::class)

package io.github.zimbrel.qorvel.tv

import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi

/** The functions of [packageName] composed while [act] runs, by name: one that Compose skips is not there. */
internal fun composedIn(packageName: String, act: () -> Unit): List<String> {
    val names = mutableListOf<String>()
    Composer.setTracer(
        object : CompositionTracer {
            override fun isTraceInProgress() = true
            override fun traceEventEnd() = Unit
            override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
                if (info.startsWith(packageName)) names += info.removePrefix(packageName).substringBefore(' ')
            }
        },
    )
    try {
        act()
    } finally {
        Composer.setTracer(null)
    }
    return names
}
