package io.github.zimbrel.qorvel.tv.vault

import android.net.Uri
import io.github.zimbrel.qorvel.core.backup.BackupFile
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.SeenDevices
import org.jetbrains.compose.resources.StringResource

/** These [Storages], all of which fails once whoever asks may not: [isOpen]. What is given up is always taken. */
internal fun Storages.guarded(isOpen: suspend () -> Boolean): Storages = GuardedStorages(this) { check(isOpen()) { "not for this profile" } }

/** The same of what a vault is taken back from: a folder is neither read nor chosen, nor a backup opened. */
internal fun Restores.guarded(isOpen: suspend () -> Boolean): Restores = GuardedRestores(this) { check(isOpen()) { "not for this profile" } }

private class GuardedRestores(private val restores: Restores, private val check: suspend () -> Unit) : Restores by restores {
    override suspend fun choose(folder: Uri): Boolean {
        check()
        return restores.choose(folder)
    }

    override suspend fun useOwn() {
        check()
        restores.useOwn()
    }

    override suspend fun files(): List<BackupFile>? {
        check()
        return restores.files()
    }

    override suspend fun read(name: String, words: String): FoundReading {
        check()
        return restores.read(name, words).guarded(check)
    }

    override suspend fun keep(): Boolean {
        check()
        return restores.keep()
    }
}

private fun FoundReading.guarded(check: suspend () -> Unit) = when (this) {
    is FoundReading.Found -> FoundReading.Found(GuardedFound(vault, check))
    is FoundReading.Refused -> this
}

private class GuardedStorages(private val storages: Storages, private val check: suspend () -> Unit) : Storages {
    override suspend fun connect(origin: String, code: String, words: String, seen: SeenDevices?, without: Set<String>): PutOutcome {
        check()
        return storages.connect(origin, code, words, seen, without)
    }

    override suspend fun find(origin: String, words: String, isInPlace: Boolean): FoundReading {
        check()
        return storages.find(origin, words, isInPlace).guarded(check)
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
    override suspend fun restore(without: Set<String>, confirmed: Set<String>, along: Set<String>, isInPlace: Boolean): RestoreOutcome {
        check()
        return found.restore(without, confirmed, along, isInPlace)
    }
}

private class GuardedDevice(private val device: OtherDevice, private val check: suspend () -> Unit) : OtherDevice by device {
    override suspend fun join(): StringResource? {
        check()
        return device.join()
    }
}
