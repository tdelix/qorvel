package io.github.zimbrel.qorvel.tv.crash

import io.github.zimbrel.qorvel.core.log.CrashReport
import java.util.Collections
import java.util.IdentityHashMap

/**
 * This failure and its causes, each by its class and the lines of code it went through, as far as a report says them. Never their messages, which may
 * quote an address and with it the account.
 */
fun Throwable.codeLines(): List<String> = buildList {
    val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
    var failure: Throwable? = this@codeLines
    while (failure != null && seen.size < CrashReport.MAX_CAUSES && seen.add(failure)) {
        add((if (seen.size == 1) "" else "caused by: ") + failure.javaClass.name)
        failure.stackTrace.take(CrashReport.MAX_FRAMES).forEach { add("  at $it") }
        failure = failure.cause
    }
}
