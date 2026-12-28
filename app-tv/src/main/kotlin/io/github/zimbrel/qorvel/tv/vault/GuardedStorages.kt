package io.github.zimbrel.qorvel.tv.vault

import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.SeenDevices
import org.jetbrains.compose.resources.StringResource

/** These [Storages], all of which fails once whoever asks may not: [isOpen]. What is given up is always taken. */
internal fun Storages.guarded(isOpen: suspend () -> Boolean): Storages = GuardedStorages(this) { check(isOpen()) { "not for this profile" } }

private class GuardedStorages(private val storages: Storages, private val check: suspend () -> Unit) : Storages {
    override suspend fun connect(origin: String, code: String, words: String, seen: SeenDevices?, without: Set<String>): PutOutcome {
        check()
        return storages.connect(origin, code, words, seen, without)
    }

    override suspend fun find(origin: String, words: String, isInPlace: Boolean): FoundReading {
        check()
        return when (val reading = storages.find(origin, words, isInPlace)) {
            is FoundReading.Found -> FoundReading.Found(GuardedFound(reading.vault, check))
            is FoundReading.Refused -> reading
        }
    }

    override suspend fun meet(origin: String, code: String, isInPlace: Boolean): Meeting {
        check()
        return when (val meeting = storages.meet(origin, code, isInPlace)) {
            is Meeting.Met -> Meeting.Met(GuardedDevice(meeting.device, check))
            is Meeting.Refused -> meeting
        }
    }
}

private class GuardedFound(private val found: FoundVault, private val check: suspend () -> Unit) : FoundVault by found {
    override suspend fun restore(without: Set<String>, isInPlace: Boolean): RestoreOutcome {
        check()
        return found.restore(without, isInPlace)
    }
}

private class GuardedDevice(private val device: OtherDevice, private val check: suspend () -> Unit) : OtherDevice by device {
    override suspend fun join(): StringResource? {
        check()
        return device.join()
    }
}
