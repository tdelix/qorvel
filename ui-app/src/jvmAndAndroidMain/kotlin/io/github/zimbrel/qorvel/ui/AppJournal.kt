package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.core.log.Journal
import kotlin.time.Clock

/**
 * What the phone, the tablet and the PC write of themselves, kept in memory for a crash report alone, beside what [tell] does of it. No address
 * of a source goes in it, nor anything of an account: neither those stored nor the one being typed.
 */
class AppJournal(clock: Clock, private val tell: (String) -> Unit) {
    // The vault's values once it is open: until then the journal knows no secret, and is told none either.
    @Volatile
    private var vaultValues: () -> Collection<String> = { emptySet() }

    val lines: Journal = Journal({ vaultValues() }, clock)

    /** Of a failure: what failed and the name of its class, never what a source holds. */
    fun warn(line: String) {
        tell(line)
        lines.add("app", line)
    }

    internal fun knows(values: () -> Collection<String>) {
        vaultValues = values
    }
}
